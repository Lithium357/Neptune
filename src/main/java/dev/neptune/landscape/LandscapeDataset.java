package dev.neptune.landscape;

import dev.neptune.climate.ClimateRequest;
import dev.neptune.compute.ComputeBackend;
import dev.neptune.compute.ComputeResult;
import dev.neptune.erosion.ThermalErosion;
import dev.neptune.geography.FixedMath;
import dev.neptune.geography.GeoField;
import dev.neptune.geography.GeographicPlan;
import dev.neptune.geography.GridRequest;
import dev.neptune.hydrology.DrainageNetwork;
import dev.neptune.hydrology.RiverGeometry;

import java.io.IOException;
import java.util.Arrays;

/** Immutable bounded global drainage/climate lattice, independent of Minecraft chunk order. */
public final class LandscapeDataset {
    public static final int VERSION = 4;
    private final GeographicPlan plan;
    private final int spacing;
    private final int width;
    private final int height;
    private final int[][] fields;
    private final Metrics metrics;

    public record Metrics(double geographyMilliseconds, double climateMilliseconds, double drainageMilliseconds,
                          double kernelMilliseconds, double transferMilliseconds, long peakDeviceBytes,
                          long payloadBytes, long conservativeWorkingBytes, long runoff, long outletRunoff,
                          int lakeCells, int riverCells) {
    }

    public record Sample(int elevation, int waterLevel, int temperature, int precipitation,
                         int accumulation, int roughness, LandscapeBiome biome, int potentialWaterLevel) {
        public Sample erodedBy(int delta, int seaLevel, int minimumY, int maximumY) {
            return erodedBy(delta, seaLevel, minimumY, maximumY, seaLevel + 1950);
        }
        public Sample erodedBy(int delta, int seaLevel, int minimumY, int maximumY, int maximumTerrainY) {
            int refinedElevation = Math.max(minimumY + 32, Math.min(Math.min(maximumY - 16, maximumTerrainY), elevation + delta));
            int water = potentialWaterLevel;
            if (refinedElevation < seaLevel) { water = Math.max(water, seaLevel); }
            if (water <= refinedElevation) { water = Integer.MIN_VALUE; }
            int refinedTemperature = temperature - (refinedElevation - elevation) * 65 / 1000;
            var refinedBiome = LandscapeBiome.classify(refinedElevation, seaLevel, refinedTemperature, precipitation, roughness);
            if (water != Integer.MIN_VALUE && (water > seaLevel || accumulation > 0)) {
                refinedBiome = refinedTemperature < 0 ? LandscapeBiome.FROZEN_RIVER : LandscapeBiome.RIVER;
            }
            return new Sample(refinedElevation, water, refinedTemperature, precipitation, accumulation, roughness, refinedBiome, potentialWaterLevel);
        }
    }

    LandscapeDataset(GeographicPlan plan, int spacing, int width, int height, int[][] fields, Metrics metrics) {
        this.plan = plan;
        this.spacing = spacing;
        this.width = width;
        this.height = height;
        this.fields = fields;
        this.metrics = metrics;
    }

    public static LandscapeDataset generate(GeographicPlan plan, int spacing, ComputeBackend backend) throws IOException {
        int[] dimensions = dimensions(plan, spacing);
        int width = dimensions[0];
        int height = dimensions[1];
        int count = width * height;
        int[][] fields = new int[LandscapeField.COUNT][count];
        int[] elevation = fields[LandscapeField.BASE_ELEVATION.ordinal()];
        double geographyMs = 0;
        double climateMs = 0;
        double kernelMs = 0;
        double transferMs = 0;
        long peakDevice = 0;
        int rowsPerBatch = Math.max(1, Math.min(32, 65536 / width));
        for (int row = 0; row < height; row += rowsPerBatch) {
            int rows = Math.min(rowsPerBatch, height - row);
            ComputeResult result = backend.geography(plan, new GridRequest(-plan.settings().width() / 2,
                -plan.settings().length() / 2 + row * spacing, spacing, width, rows));
            geographyMs += result.hostMilliseconds();
            kernelMs += result.kernelMilliseconds();
            transferMs += result.uploadMilliseconds() + result.downloadMilliseconds();
            peakDevice = Math.max(peakDevice, result.deviceBytes());
            for (int cell = 0; cell < rows * width; cell++) {
                elevation[row * width + cell] = result.values()[cell * GeoField.COUNT];
            }
        }
        for (int row = 0; row < height; row += rowsPerBatch) {
            int rows = Math.min(rowsPerBatch, height - row);
            var request = new ClimateRequest(Arrays.copyOfRange(elevation, row * width, (row + rows) * width), width,
                -plan.settings().width() / 2, -plan.settings().length() / 2 + row * spacing,
                spacing, plan.settings().length(), plan.settings().seaLevel(), plan.settings().seed());
            var result = backend.climate(request);
            climateMs += result.hostMilliseconds();
            kernelMs += result.kernelMilliseconds();
            transferMs += result.uploadMilliseconds() + result.downloadMilliseconds();
            peakDevice = Math.max(peakDevice, result.deviceBytes());
            for (int cell = 0; cell < rows * width; cell++) {
                fields[LandscapeField.TEMPERATURE.ordinal()][row * width + cell] = result.values()[cell * 2];
                fields[LandscapeField.PRECIPITATION.ordinal()][row * width + cell] = result.values()[cell * 2 + 1];
            }
        }
        long start = System.nanoTime();
        int seaLevel = plan.settings().seaLevel();
        int[] thermal = ThermalErosion.apply(elevation, width, height, spacing, 8, seaLevel);
        var drainage = DrainageNetwork.calculate(width, height, thermal, fields[LandscapeField.PRECIPITATION.ordinal()], seaLevel);
        long outlets = 0;
        int lakeCells = 0;
        int riverCells = 0;
        for (int step = 0; step < count; step++) {
            int cell = drainage.orderedCell(step);
            int parent = drainage.receiver(cell);
            int spill = drainage.spillHeight(cell);
            int accumulation = Math.toIntExact(drainage.accumulation(cell));
            fields[LandscapeField.THERMAL_DELTA.ordinal()][cell] = thermal[cell] - elevation[cell];
            fields[LandscapeField.RECEIVER.ordinal()][cell] = parent;
            fields[LandscapeField.SPILL_HEIGHT.ordinal()][cell] = spill;
            fields[LandscapeField.ACCUMULATION.ordinal()][cell] = accumulation;
            boolean lake = thermal[cell] > seaLevel && spill - thermal[cell] >= 2;
            int incision = Math.min(96, (int) FixedMath.squareRoot(accumulation) / 3);
            int water = lake ? spill : Math.max(seaLevel, spill - incision);
            if (parent >= 0) {
                water = Math.max(water, fields[LandscapeField.CHANNEL_WATER.ordinal()][parent]);
            } else {
                outlets += drainage.accumulation(cell);
            }
            fields[LandscapeField.CHANNEL_WATER.ordinal()][cell] = water;
            if (lake) { lakeCells++; }
            if (accumulation >= 128 && thermal[cell] > seaLevel) { riverCells++; }
            int roughness = localRelief(thermal, width, height, cell);
            fields[LandscapeField.ROUGHNESS.ordinal()][cell] = roughness;
            fields[LandscapeField.BIOME.ordinal()][cell] = LandscapeBiome.classify(thermal[cell], seaLevel,
                fields[LandscapeField.TEMPERATURE.ordinal()][cell], fields[LandscapeField.PRECIPITATION.ordinal()][cell], roughness).ordinal();
        }
        if (outlets != drainage.runoff()) {
            throw new IllegalStateException("Drainage lost runoff");
        }
        var metrics = new Metrics(geographyMs, climateMs, (System.nanoTime() - start) / 1e6, kernelMs, transferMs,
            peakDevice, (long) count * LandscapeField.COUNT * 4, workingEstimate(count), drainage.runoff(), outlets, lakeCells, riverCells);
        return new LandscapeDataset(plan, spacing, width, height, fields, metrics);
    }

    static int[] dimensions(GeographicPlan plan, int spacing) {
        if (spacing < 64 || spacing > 4096 || (spacing & (spacing - 1)) != 0) {
            throw new IllegalArgumentException("Landscape spacing must be a power of two in 64..4096");
        }
        int width = (plan.settings().width() + spacing - 1) / spacing + 1;
        int height = (plan.settings().length() + spacing - 1) / spacing + 1;
        long count = (long) width * height;
        if (width > 8192 || height > 8192 || count > 4194304
            || workingEstimate(count) > plan.settings().workingMiB() * 1048576L) {
            throw new IllegalArgumentException("Global landscape exceeds working budget; configure a coarser lattice or larger budget");
        }
        return new int[]{width, height};
    }

    private static long workingEstimate(long count) { return count * 128 + 16777216; }

    private static int localRelief(int[] values, int width, int height, int cell) {
        int minimum = values[cell];
        int maximum = minimum;
        int x = cell % width;
        int z = cell / width;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int nx = Math.max(0, Math.min(width - 1, x + dx));
                int nz = Math.max(0, Math.min(height - 1, z + dz));
                minimum = Math.min(minimum, values[nz * width + nx]);
                maximum = Math.max(maximum, values[nz * width + nx]);
            }
        }
        return maximum - minimum;
    }

    public Sample sample(int x, int z) {
        if (!plan.settings().contains(x, z)) {
            throw new IllegalArgumentException("Outside finite landscape");
        }
        int[] geographic = new int[GeoField.COUNT];
        plan.sample(x, z, geographic, 0);
        return sample(x, z, geographic);
    }

    public Sample sample(int x, int z, int[] geographic) {
        int sea = plan.settings().seaLevel();
        int elevation = geographic[0] + interpolate(x, z, LandscapeField.THERMAL_DELTA);
        int temperature = interpolate(x, z, LandscapeField.TEMPERATURE);
        int rain = interpolate(x, z, LandscapeField.PRECIPITATION);
        int water = geographic[GeoField.WATER_LEVEL.ordinal()];
        int roughness = interpolate(x, z, LandscapeField.ROUGHNESS);
        int gridX = Math.floorDiv(x + plan.settings().width() / 2, spacing);
        int gridZ = Math.floorDiv(z + plan.settings().length() / 2, spacing);
        int lakeSurface = lakeSurface(gridX, gridZ, sea);
        if (lakeSurface != Integer.MIN_VALUE) {
            water = Math.max(water, lakeSurface);
        }
        int accumulation = 0;
        int terrainBeforeChannels = elevation;
        int riverX = x + FixedMath.noise(x, z, 1024, 181, plan.settings().seed()) / 512;
        int riverZ = z + FixedMath.noise(x, z, 1024, 191, plan.settings().seed()) / 512;
        int searchRadius = (spacing * 3 / 2 + Math.max(spacing, 128) + 64 + spacing - 1) / spacing;
        for (int dz = -searchRadius; dz <= searchRadius; dz++) {
            for (int dx = -searchRadius; dx <= searchRadius; dx++) {
                int gx = gridX + dx;
                int gz = gridZ + dz;
                if (gx < 0 || gz < 0 || gx >= width || gz >= height) {
                    continue;
                }
                int from = gz * width + gx;
                int to = value(LandscapeField.RECEIVER, from);
                int flow = value(LandscapeField.ACCUMULATION, from);
                if (to < 0 || flow < 128 || value(LandscapeField.BASE_ELEVATION, from) <= sea) {
                    continue;
                }
                boolean fromLake = value(LandscapeField.SPILL_HEIGHT, from) - value(LandscapeField.BASE_ELEVATION, from)
                    - value(LandscapeField.THERMAL_DELTA, from) >= 2;
                boolean toLake = value(LandscapeField.SPILL_HEIGHT, to) - value(LandscapeField.BASE_ELEVATION, to)
                    - value(LandscapeField.THERMAL_DELTA, to) >= 2;
                if (fromLake && toLake) {
                    continue;
                }
                int ax = -plan.settings().width() / 2 + gx * spacing;
                int az = -plan.settings().length() / 2 + gz * spacing;
                int bx = -plan.settings().width() / 2 + to % width * spacing;
                int bz = -plan.settings().length() / 2 + to / width * spacing;
                int next = value(LandscapeField.RECEIVER, to);
                int cx = next < 0 ? bx : -plan.settings().width() / 2 + next % width * spacing;
                int cz = next < 0 ? bz : -plan.settings().length() / 2 + next / width * spacing;
                int firstWater = value(LandscapeField.CHANNEL_WATER, from);
                int lastWater = value(LandscapeField.CHANNEL_WATER, to);
                int nextWater = next < 0 ? lastWater : value(LandscapeField.CHANNEL_WATER, next);
                int downstreamFlow = value(LandscapeField.ACCUMULATION, to);
                boolean headwater = fromLake || !hasRiverDonor(from);
                int maximumWidth = Math.max(3, Math.min(64, (int) FixedMath.squareRoot(downstreamFlow) / 8));
                int maximumValley = Math.min(Math.max(spacing, maximumWidth * 2), maximumWidth * 6);
                for (int part = 0; part < (headwater ? 2 : 1); part++) {
                    int startX = part == 0 ? (ax + bx) / 2 : ax;
                    int startZ = part == 0 ? (az + bz) / 2 : az;
                    int endX = part == 0 ? (bx + cx) / 2 : (ax + bx) / 2;
                    int endZ = part == 0 ? (bz + cz) / 2 : (az + bz) / 2;
                    int controlX = part == 0 ? bx : (startX + endX) / 2;
                    int controlZ = part == 0 ? bz : (startZ + endZ) / 2;
                    var projection = RiverGeometry.project(riverX, riverZ, startX, startZ, controlX, controlZ, endX, endZ, maximumValley);
                    if (projection == null) { continue; }
                    int fraction = projection.fraction();
                    int distance = projection.distance();
                    int localFlow = part == 0 ? flow + (int) ((downstreamFlow - (long) flow) * fraction / 65536) : flow;
                    int channelWidth = Math.max(3, Math.min(64, (int) FixedMath.squareRoot(localFlow) / 8));
                    int valleyWidth = Math.min(Math.max(spacing, channelWidth * 2), channelWidth * 6);
                    if (distance > valleyWidth) { continue; }
                    int startWater = part == 0 ? (firstWater + lastWater) / 2 : firstWater;
                    int endWater = part == 0 ? (lastWater + nextWater) / 2 : (firstWater + lastWater) / 2;
                    int controlWater = part == 0 ? lastWater : (startWater + endWater) / 2;
                    int channelWater = RiverGeometry.coordinate(startWater, controlWater, endWater, fraction);
                    int bed = channelWater - Math.max(2, channelWidth / 8);
                    int bankDistance = Math.max(0, distance - channelWidth);
                    int bankWidth = Math.max(1, valleyWidth - channelWidth);
                    int valley = bed + (int) ((long) Math.max(0, terrainBeforeChannels - bed) * bankDistance * bankDistance / ((long) bankWidth * bankWidth));
                    elevation = Math.min(elevation, valley);
                    if (distance <= channelWidth) {
                        elevation = Math.min(elevation, bed);
                        water = Math.max(water, channelWater);
                        accumulation = Math.max(accumulation, localFlow);
                    }
                }
            }
        }
        if (elevation < sea) { water = Math.max(water, sea); }
        int potentialWater = water;
        if (water <= elevation) { water = Integer.MIN_VALUE; }
        var biome = LandscapeBiome.classify(elevation, sea, temperature, rain, roughness);
        if (water != Integer.MIN_VALUE && (water > sea || accumulation > 0)) {
            biome = temperature < 0 ? LandscapeBiome.FROZEN_RIVER : LandscapeBiome.RIVER;
        }
        return new Sample(elevation, water, temperature, rain, accumulation, roughness, biome, potentialWater);
    }

    public int nearestCell(int x, int z) {
        int gx = Math.max(0, Math.min(width - 1, Math.floorDiv(x + plan.settings().width() / 2 + spacing / 2, spacing)));
        int gz = Math.max(0, Math.min(height - 1, Math.floorDiv(z + plan.settings().length() / 2 + spacing / 2, spacing)));
        return gz * width + gx;
    }

    private boolean hasRiverDonor(int cell) {
        int x = cell % width;
        int z = cell / width;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int nx = x + dx;
                int nz = z + dz;
                if (nx < 0 || nz < 0 || nx >= width || nz >= height) { continue; }
                int neighbor = nz * width + nx;
                if (value(LandscapeField.RECEIVER, neighbor) == cell && value(LandscapeField.ACCUMULATION, neighbor) >= 128
                    && value(LandscapeField.BASE_ELEVATION, neighbor) > plan.settings().seaLevel()) { return true; }
            }
        }
        return false;
    }

    private int lakeSurface(int gx, int gz, int seaLevel) {
        int surface = Integer.MAX_VALUE;
        for (int dz = 0; dz <= 1; dz++) {
            for (int dx = 0; dx <= 1; dx++) {
                int x = gx + dx;
                int z = gz + dz;
                if (x < 0 || z < 0 || x >= width || z >= height) { continue; }
                int cell = z * width + x;
                int elevation = value(LandscapeField.BASE_ELEVATION, cell) + value(LandscapeField.THERMAL_DELTA, cell);
                int spill = value(LandscapeField.SPILL_HEIGHT, cell);
                if (elevation > seaLevel && spill - elevation >= 2) {
                    surface = Math.min(surface, spill);
                }
            }
        }
        return surface == Integer.MAX_VALUE ? Integer.MIN_VALUE : surface;
    }

    public int interpolate(int x, int z, LandscapeField field) {
        int relativeX = x + plan.settings().width() / 2;
        int relativeZ = z + plan.settings().length() / 2;
        int gx = Math.max(0, Math.min(width - 2, Math.floorDiv(relativeX, spacing)));
        int gz = Math.max(0, Math.min(height - 2, Math.floorDiv(relativeZ, spacing)));
        int fx = Math.max(0, Math.min(spacing, relativeX - gx * spacing));
        int fz = Math.max(0, Math.min(spacing, relativeZ - gz * spacing));
        int[] values = fields[field.ordinal()];
        return FixedMath.bilinear(values[gz * width + gx], values[gz * width + gx + 1],
            values[(gz + 1) * width + gx], values[(gz + 1) * width + gx + 1], fx, fz, spacing);
    }

    public GeographicPlan plan() { return plan; }
    public int width() { return width; }
    public int height() { return height; }
    public int spacing() { return spacing; }
    public Metrics metrics() { return metrics; }
    public int value(LandscapeField field, int cell) { return fields[field.ordinal()][cell]; }
    int[][] fields() { return fields; }
}
