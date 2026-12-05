package dev.neptune.benchmark;

import com.google.gson.GsonBuilder;
import dev.neptune.compute.ComputeSelection;
import dev.neptune.config.ComputeOptions;
import dev.neptune.geography.GeoField;
import dev.neptune.geography.GenerationSettings;
import dev.neptune.geography.GeographicPlan;
import dev.neptune.geography.GridRequest;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

/** Independent coarse topology and feature-correlation checks, rather than a duplicate terrain implementation. */
public final class GeographyQualityBenchmark {
    private GeographyQualityBenchmark() {
    }

    public static void main(String[] arguments) {
        String mode = arguments.length == 0 ? "auto" : arguments[0];
        var reports = new ArrayList<Map<String, Object>>();
        try (var backend = ComputeSelection.open(new ComputeOptions(mode, 0, ComputeOptions.DEFAULT_BUDGET), System.out::println)) {
            for (long seed : new long[]{1313165396L, 0, -1}) {
                if (mode.equals("opencl") && !backend.name().startsWith("OpenCL:")) {
                    throw new IllegalStateException("Quality gate requires an actual GPU backend when requested");
                }
                var settings = GenerationSettings.defaults(seed);
                var plan = GeographicPlan.create(settings);
                int spacing = 512;
                int side = (settings.width() + spacing - 1) / spacing;
                var request = new GridRequest(-settings.width() / 2, -settings.length() / 2, spacing, side, side);
                int[] data = backend.geography(plan, request).values();
                int count = side * side;
                int[] labels = new int[count];
                int land = 0;
                int highMountains = 0;
                int volcanicSamples = 0;
                int badMountains = 0;
                int badVolcanism = 0;
                int[] packed = plan.packed();
                int[] types = validateBoundaryMotion(packed);
                for (int index = 0; index < count; index++) {
                    int offset = index * GeoField.COUNT;
                    if (data[offset] > settings.seaLevel()) {
                        labels[index] = -1;
                        land++;
                    }
                    int x = request.originX() + index % side * spacing;
                    int z = request.originZ() + index / side * spacing;
                    if (data[offset] > settings.seaLevel() + 1000) {
                        highMountains++;
                        if (nearestBoundaryDistance(packed, x, z, true) > 20000) {
                            badMountains++;
                        }
                    }
                    if (data[offset + GeoField.VOLCANIC_INFLUENCE.ordinal()] > 500) {
                        volcanicSamples++;
                        if (data[offset + GeoField.VOLCANIC_FEATURE.ordinal()] == 0 && nearestBoundaryDistance(packed, x, z, false) > 12000) {
                            badVolcanism++;
                        }
                    }
                }
                int[] queue = new int[count];
                int id = 0;
                int major = 0;
                int majorLand = 0;
                var componentSizes = new ArrayList<Integer>();
                for (int first = 0; first < count; first++) {
                    if (labels[first] != -1) {
                        continue;
                    }
                    id++;
                    int head = 0;
                    int tail = 1;
                    queue[0] = first;
                    labels[first] = id;
                    while (head < tail) {
                        int point = queue[head++];
                        int x = point % side;
                        int z = point / side;
                        if (x > 0 && labels[point - 1] == -1) {
                            labels[point - 1] = id;
                            queue[tail++] = point - 1;
                        }
                        if (x + 1 < side && labels[point + 1] == -1) {
                            labels[point + 1] = id;
                            queue[tail++] = point + 1;
                        }
                        if (z > 0 && labels[point - side] == -1) {
                            labels[point - side] = id;
                            queue[tail++] = point - side;
                        }
                        if (z + 1 < side && labels[point + side] == -1) {
                            labels[point + side] = id;
                            queue[tail++] = point + side;
                        }
                    }
                    componentSizes.add(tail);
                    if (tail >= count / 100) {
                        major++;
                        majorLand += tail;
                    }
                }
                int largestOceanGap = 0;
                for (int z = 0; z < side; z++) {
                    int previousLand = 0;
                    int oceanRun = 0;
                    for (int x = 0; x < side; x++) {
                        int label = labels[z * side + x];
                        if (label == 0) {
                            oceanRun++;
                        } else {
                            if (previousLand != 0 && previousLand != label) {
                                largestOceanGap = Math.max(largestOceanGap, oceanRun * spacing);
                            }
                            previousLand = label;
                            oceanRun = 0;
                        }
                    }
                }
                double ocean = 1.0 - land / (double) count;
                if (ocean < 0.70 || ocean > 0.80 || major < 3 || major > 8 || majorLand < land * 0.95
                    || largestOceanGap < 20000 || highMountains == 0 || volcanicSamples == 0 || badMountains != 0 || badVolcanism != 0) {
                    throw new AssertionError("Geographic quality gate failed seed=" + seed + " ocean=" + ocean
                        + " major=" + major + " high=" + highMountains + " misplacedMountains=" + badMountains
                        + " misplacedVolcanism=" + badVolcanism);
                }
                Map<String, Object> report = new LinkedHashMap<>();
                report.put("seed", seed);
                report.put("algorithmVersion", GeographicPlan.ALGORITHM_VERSION);
                report.put("fingerprint", plan.fingerprint());
                report.put("sampleSpacing", spacing);
                report.put("sampledOceanFraction", ocean);
                report.put("majorLandmasses", major);
                report.put("majorLandFraction", majorLand / (double) land);
                report.put("landComponentPixels", componentSizes);
                report.put("largestIntercontinentalOceanGapBlocks", largestOceanGap);
                report.put("boundarySegmentsByType", types);
                report.put("highMountainSamples", highMountains);
                report.put("strongVolcanicSamples", volcanicSamples);
                report.put("misplacedMountainSamples", badMountains);
                report.put("misplacedVolcanicSamples", badVolcanism);
                reports.add(report);
                System.out.println("PASS geographic topology and tectonic relationships seed=" + seed);
            }
        }
        System.out.println(new GsonBuilder().setPrettyPrinting().create().toJson(reports));
    }

    private static int[] validateBoundaryMotion(int[] plan) {
        int start = GeographicPlan.HEADER + plan[6] * 5;
        int edges = start + plan[7] * 5;
        int[] types = new int[7];
        for (int edge = 0; edge < plan[8]; edge++) {
            int offset = edges + edge * 6;
            double x = (plan[offset] + (double) plan[offset + 2]) / 2;
            double z = (plan[offset + 1] + (double) plan[offset + 3]) / 2;
            int first = -1;
            int second = -1;
            double near = Double.POSITIVE_INFINITY;
            double next = Double.POSITIVE_INFINITY;
            for (int plate = 0; plate < plan[7]; plate++) {
                int index = start + plate * 5;
                double distance = (x - plan[index]) * (x - plan[index]) + (z - plan[index + 1]) * (z - plan[index + 1]);
                if (distance < near) {
                    second = first;
                    next = near;
                    first = index;
                    near = distance;
                } else if (distance < next) {
                    second = index;
                    next = distance;
                }
            }
            long dx = (long) plan[second] - plan[first];
            long dz = (long) plan[second + 1] - plan[first + 1];
            long length = Math.max(1, (long) Math.sqrt(dx * dx + dz * dz));
            long relativeNormal = ((plan[second + 2] - plan[first + 2]) * dx
                + (plan[second + 3] - plan[first + 3]) * dz) / length;
            int continents = plan[first + 4] + plan[second + 4];
            int type = plan[offset + 4];
            boolean correct = switch (type) {
                case 1 -> relativeNormal < -128 && continents == 2;
                case 2 -> relativeNormal < -128 && continents == 1;
                case 3 -> relativeNormal < -128 && continents == 0;
                case 4 -> relativeNormal > 128 && continents == 2;
                case 5 -> relativeNormal > 128 && continents < 2;
                case 6 -> relativeNormal >= -128 && relativeNormal <= 128;
                default -> false;
            };
            if (!correct) {
                throw new AssertionError("Boundary does not match relative plate motion: edge=" + edge + " type=" + type);
            }
            types[type]++;
        }
        return types;
    }

    private static double nearestBoundaryDistance(int[] plan, int x, int z, boolean mountain) {
        int start = GeographicPlan.HEADER + plan[6] * 5 + plan[7] * 5;
        double closest = Double.POSITIVE_INFINITY;
        for (int edge = 0; edge < plan[8]; edge++) {
            int offset = start + edge * 6;
            int type = plan[offset + 4];
            if (mountain ? type != 1 && type != 2 : type != 2 && type != 3 && type != 5) {
                continue;
            }
            double dx = plan[offset + 2] - (double) plan[offset];
            double dz = plan[offset + 3] - (double) plan[offset + 1];
            double fraction = Math.max(0, Math.min(1, ((x - plan[offset]) * dx + (z - plan[offset + 1]) * dz) / (dx * dx + dz * dz)));
            closest = Math.min(closest, Math.hypot(x - plan[offset] - dx * fraction, z - plan[offset + 1] - dz * fraction));
        }
        return closest;
    }
}
