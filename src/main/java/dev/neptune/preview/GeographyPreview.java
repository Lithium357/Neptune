package dev.neptune.preview;

import com.google.gson.GsonBuilder;
import dev.neptune.compute.ComputeSelection;
import dev.neptune.config.ComputeOptions;
import dev.neptune.geography.GeoField;
import dev.neptune.geography.GenerationSettings;
import dev.neptune.geography.GeographicPlan;
import dev.neptune.geography.OceanProfile;
import dev.neptune.storage.GeographicStore;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

public final class GeographyPreview {
    private GeographyPreview() {
    }

    public static void main(String[] arguments) throws Exception {
        Map<String, String> options = parse(arguments);
        long seed = Long.parseLong(options.getOrDefault("seed", "1313165396"));
        String profile = options.getOrDefault("cubic", "false");
        if (!profile.equals("true") && !profile.equals("false")) { throw new IllegalArgumentException("--cubic must be true or false"); }
        boolean cubic = Boolean.parseBoolean(profile);
        var defaults = cubic ? GenerationSettings.cubicDefaults(seed) : GenerationSettings.defaults(seed);
        var settings = new GenerationSettings(seed, integer(options, "width", defaults.width()),
            integer(options, "length", defaults.length()), integer(options, "minY", defaults.minY()),
            integer(options, "height", defaults.height()), integer(options, "seaLevel", defaults.seaLevel()),
            integer(options, "continents", defaults.continents()), integer(options, "plates", defaults.plates()),
            integer(options, "oceanPermille", defaults.oceanPermille()), integer(options, "tileCells", defaults.tileCells()),
            integer(options, "cacheMiB", defaults.cacheMiB()), integer(options, "workingMiB", defaults.workingMiB()),
            integer(options, "systemBudgetMiB", defaults.systemBudgetMiB()), integer(options, "workers", defaults.workers()),
            Long.parseLong(options.getOrDefault("storageMiB", Long.toString(defaults.storageBudgetMiB()))),
            new OceanProfile(integer(options, "shelfPermille", defaults.ocean().shelfPermille()),
                integer(options, "slopePermille", defaults.ocean().slopePermille()), integer(options, "abyssPermille", defaults.ocean().abyssPermille()),
                integer(options, "basinPermille", defaults.ocean().basinPermille()), integer(options, "deepPermille", defaults.ocean().deepPermille()),
                integer(options, "trenchPermille", defaults.ocean().trenchPermille()), integer(options, "maximumDepth", defaults.ocean().maximumDepth()),
                integer(options, "hotspotChains", defaults.ocean().hotspotChains()), integer(options, "islandScalePermille", defaults.ocean().islandScalePermille())), cubic);
        int pixels = integer(options, "pixels", 1024);
        if (pixels < 64 || pixels > 2048 || (long) pixels * pixels * 12 > settings.workingMiB() * 1048576L) {
            throw new IllegalArgumentException("Preview pixels must be 64..2048 and fit the working-memory budget");
        }
        int spacing = integer(options, "spacing", 256);
        int regionX = integer(options, "x", -settings.width() / 2);
        int regionZ = integer(options, "z", -settings.length() / 2);
        int regionWidth = integer(options, "regionWidth", settings.width());
        int regionLength = integer(options, "regionLength", settings.length());
        if (regionWidth < 1 || regionLength < 1 || !settings.contains(regionX, regionZ)
            || !settings.contains(Math.addExact(regionX, regionWidth - 1), Math.addExact(regionZ, regionLength - 1))) {
            throw new IllegalArgumentException("Preview region must be inside configured world bounds");
        }
        Path output = Path.of(options.getOrDefault("output", "build/geography-preview"));
        Path dataset = Path.of(options.getOrDefault("dataset", output.resolve("dataset").toString()));
        Files.createDirectories(output);
        long start = System.nanoTime();
        GeographicPlan plan = GeographicPlan.create(settings);
        double planMilliseconds = (System.nanoTime() - start) / 1e6;
        System.out.println("Global plan " + plan.fingerprint() + "; " + planMilliseconds + " ms");
        var compute = new ComputeOptions(options.getOrDefault("backend", "auto"), integer(options, "deviceIndex", 0),
            integer(options, "gpuMiB", 64) * 1048576L);
        try (var backend = ComputeSelection.open(compute, System.out::println);
             var store = new GeographicStore(dataset, plan, backend)) {
            long initialization = System.nanoTime();
            if (regionWidth == settings.width() && regionLength == settings.length()) {
                store.initialize(spacing);
            }
            double initializationMilliseconds = (System.nanoTime() - initialization) / 1e6;
            long previewStart = System.nanoTime();
            long land = 0;
            int minimum = Integer.MAX_VALUE;
            int maximum = Integer.MIN_VALUE;
            for (GeoField field : GeoField.values()) {
                BufferedImage image = new BufferedImage(pixels, pixels, BufferedImage.TYPE_INT_RGB);
                for (int py = 0; py < pixels; py++) {
                    int z = regionZ + (int) ((2L * py + 1) * regionLength / (2L * pixels));
                    for (int px = 0; px < pixels; px++) {
                        int x = regionX + (int) ((2L * px + 1) * regionWidth / (2L * pixels));
                        int value = store.sample(x, z, spacing, field);
                        if (field == GeoField.ELEVATION) {
                            if (value > settings.seaLevel()) {
                                land++;
                            }
                            minimum = Math.min(minimum, value);
                            maximum = Math.max(maximum, value);
                        }
                        image.setRGB(px, py, color(field, value, settings));
                    }
                }
                ImageIO.write(image, "png", output.resolve(field.name().toLowerCase() + ".png").toFile());
                image.flush();
            }
            crossSection(store, settings, output, spacing, regionX, regionZ + regionLength / 2, regionWidth, false, pixels);
            crossSection(store, settings, output, spacing, regionX + regionWidth / 2, regionZ, regionLength, true, pixels);
            writeViewer(output, settings, regionX, regionZ, regionWidth, regionLength);
            Map<String, Object> report = new LinkedHashMap<>();
            report.put("settings", settings);
            report.put("planFingerprint", plan.fingerprint());
            report.put("backend", backend.name());
            report.put("planMilliseconds", planMilliseconds);
            report.put("initializationMilliseconds", initializationMilliseconds);
            report.put("previewMilliseconds", (System.nanoTime() - previewStart) / 1e6);
            report.put("sampledOceanFraction", 1.0 - land / (double) (pixels * pixels));
            report.put("sampledMinimumElevation", minimum);
            report.put("sampledMaximumElevation", maximum);
            report.put("store", store.metrics());
            report.put("heapUsedAfterBytes", Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory());
            report.put("heapMaximumBytes", Runtime.getRuntime().maxMemory());
            report.put("memoryCaveat", "Managed cache/working reservations and post-run JVM heap; not whole-process peak RSS or total GPU memory");
            var json = new GsonBuilder().setPrettyPrinting().create().toJson(report);
            Files.writeString(output.resolve("benchmark.json"), json);
            System.out.println(json);
            System.out.println("Preview written to " + output.toAbsolutePath().resolve("index.html"));
        }
    }

    private static void crossSection(GeographicStore store, GenerationSettings settings, Path output, int spacing,
                                     int x, int z, int length, boolean northSouth, int samples) throws IOException {
        StringBuilder csv = new StringBuilder("distance_blocks,x,z,elevation\n");
        BufferedImage image = new BufferedImage(samples, 384, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setColor(new Color(192, 217, 232));
            graphics.fillRect(0, 0, samples, 384);
            int seaY = (settings.maximumY() - settings.seaLevel()) * 350 / settings.height();
            graphics.setColor(new Color(42, 94, 147));
            graphics.fillRect(0, seaY, samples, 384 - seaY);
            for (int index = 0; index < samples; index++) {
                int distance = (int) ((long) index * (length - 1) / (samples - 1));
                int worldX = x + (northSouth ? 0 : distance);
                int worldZ = z + (northSouth ? distance : 0);
                int height = store.sample(worldX, worldZ, spacing, GeoField.ELEVATION);
                int y = (settings.maximumY() - height) * 350 / settings.height();
                graphics.setColor(new Color(color(GeoField.ELEVATION, height, settings)));
                graphics.drawLine(index, y, index, 383);
                csv.append(distance).append(',').append(worldX).append(',').append(worldZ).append(',').append(height).append('\n');
            }
            graphics.setColor(Color.WHITE);
            graphics.drawString("Sea level " + settings.seaLevel() + " | " + (length / 1000.0) + " km transect", 8, 374);
        } finally {
            graphics.dispose();
        }
        String name = northSouth ? "cross-section-north-south" : "cross-section-west-east";
        ImageIO.write(image, "png", output.resolve(name + ".png").toFile());
        Files.writeString(output.resolve(name + ".csv"), csv);
    }

    private static int color(GeoField field, int value, GenerationSettings settings) {
        return switch (field) {
            case ELEVATION -> {
                int height = value - settings.seaLevel();
                if (height <= 0) {
                    double fraction = Math.min(1, -height / (settings.cubic() ? (double) settings.ocean().maximumDepth() : 2000.0));
                    yield blend(0x4eacc6, 0x07172e, fraction);
                }
                if (height < 350) {
                    yield blend(0x8cba76, 0x3f7954, height / 350.0);
                }
                int high = settings.cubic() ? 6000 : 1400;
                if (height < high) {
                    yield blend(0x3f7954, 0x9c8572, (height - 350) / (double) (high - 350));
                }
                yield blend(0x9c8572, 0xf4f2ec, Math.min(1, (height - high) / (settings.cubic() ? 3000.0 : 500.0)));
            }
            case CONTINENT -> value < 0 ? 0x102c46 : palette(value);
            case PLATE -> palette(value);
            case BOUNDARY -> new int[]{0x192a34, 0xebad62, 0xe05746, 0xc94f86, 0x9e6bc4, 0x56bdc0, 0xd3c877}[value];
            case BOUNDARY_DISTANCE -> blend(0xf8f0da, 0x172b40, Math.min(1, value / 32000.0));
            case MOUNTAIN_INFLUENCE -> blend(0x172b40, 0xf5c16c, value / 1000.0);
            case VOLCANIC_INFLUENCE -> blend(0x172b40, 0xf16d48, value / 1000.0);
            case OCEAN_DEPTH -> value == 0 ? 0xd9d2bd : blend(0x69c2d1, 0x070f28, Math.min(1, value / (settings.cubic() ? (double) settings.ocean().maximumDepth() : 2000.0)));
            case OCEAN_REGION -> new int[]{0xd9d2bd, 0x8bd2d6, 0x4a9ac2, 0x2b5d93, 0x172e65,
                0x070f28, 0xd8ab6a, 0xb57355, 0x80a3b0, 0xa785ac}[value];
            case VOLCANIC_FEATURE -> new int[]{0x152e41, 0xe29a50, 0xe15a50, 0x9f8acb, 0xf0d7a0}[value];
            case CONTINENTALNESS -> value > 0 ? blend(0x9ebc7a, 0x355e4b, Math.min(1, value / 1000.0))
                : blend(0x79bbd1, 0x0b1a39, Math.min(1, -value / 2000.0));
            case TRENCH_INFLUENCE -> blend(0x172b40, 0xb165b8, value / 1000.0);
            case RIDGE_INFLUENCE -> blend(0x172b40, 0x5bc5c1, value / 1000.0);
            case CANYON_INFLUENCE -> blend(0x172b40, 0xd8bb80, value / 1000.0);
            case WATER_LEVEL -> value == Integer.MIN_VALUE ? 0xd9d2bd : blend(0x66bacd, 0x254475,
                Math.min(1, Math.max(0, value - settings.seaLevel()) / 1000.0));
        };
    }

    private static int palette(int value) {
        return Color.HSBtoRGB((float) ((value * 0.61803398875) % 1), 0.45f, 0.85f);
    }

    private static int blend(int first, int second, double fraction) {
        int red = (int) (((first >> 16) & 255) * (1 - fraction) + ((second >> 16) & 255) * fraction);
        int green = (int) (((first >> 8) & 255) * (1 - fraction) + ((second >> 8) & 255) * fraction);
        int blue = (int) ((first & 255) * (1 - fraction) + (second & 255) * fraction);
        return red << 16 | green << 8 | blue;
    }

    private static void writeViewer(Path directory, GenerationSettings settings, int x, int z, int width, int length) throws IOException {
        StringBuilder options = new StringBuilder();
        for (GeoField field : GeoField.values()) {
            options.append("<option value=\"").append(field.name().toLowerCase()).append("\">")
                .append(field.name().replace('_', ' ')).append("</option>");
        }
        String html = """
            <!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width">
            <title>Neptune Geographic Atlas</title><style>
            *{box-sizing:border-box}body{margin:0;background:#0e1e2b;color:#e5e6dd;font:15px system-ui}
            header{padding:24px 32px;border-bottom:1px solid #33444e;display:flex;align-items:center;gap:28px}
            h1{margin:0;font:30px Georgia}small{color:#a6bac1}select,button{background:#233d4b;color:white;padding:10px;border:1px solid #56717d;border-radius:5px}
            main{padding:24px;display:grid;grid-template-columns:minmax(400px,1fr) 300px;gap:24px}.map{height:76vh;overflow:hidden;position:relative;background:#081622;touch-action:none;border:1px solid #40505b}
            #map{position:absolute;width:100%%;height:100%%;object-fit:contain;transform-origin:50%% 50%%;user-select:none;pointer-events:none}
            aside{line-height:1.7}aside img{width:100%%;border:1px solid #40505b}code{color:#e5bc7a}a{color:#8bd0da}
            @media(max-width:800px){main{grid-template-columns:1fr}.map{height:65vh}header{flex-wrap:wrap}}
            </style><header><div><h1>Neptune / Geographic Atlas</h1><small>Seed %d · %s km × %s km · algorithm %d</small></div>
            <select id="layer">%s</select><button id="reset">Reset view</button></header>
            <main><div class="map" id="viewport"><img id="map" src="elevation.png" draggable="false" alt="Generated geographic dataset"></div>
            <aside><h2>Global geography</h2><p>Wheel to zoom. Drag to pan. Maps are sampled from the same persisted, tiled data intended for chunk generation.</p>
            <p>Region: X %d to %d<br>Z %d to %d<br>Sea datum: %d</p>
            <p>This checkpoint shows continental, tectonic, bathymetric and volcanic-island fields. Regional hydrology, refined erosion, glaciers, biomes and Minecraft terrain integration are subsequent work.</p>
            <h3>Tectonic boundary key</h3><p>1 continental convergence<br>2 oceanic–continental convergence<br>3 oceanic convergence<br>4 continental rift<br>5 oceanic divergence<br>6 transform</p>
            <h3>Ocean region key</h3><p>1 shelf · 2 slope · 3 abyssal plain · 4 basin · 5 trench · 6 ridge · 7 seamount · 8 canyon · 9 fault cliff</p>
            <h3>Volcanic feature key</h3><p>1 hotspot chain · 2 subduction arc · 3 ridge volcano · 4 caldera. Water-level maps include enclosed caldera lakes.</p>
            <h3>Central cross-sections</h3><img src="cross-section-west-east.png" alt="West–east elevation transect">
            <img src="cross-section-north-south.png" alt="North–south elevation transect"><p><a href="benchmark.json">Measured results</a></p></aside></main>
            <script>let zoom=1,dx=0,dy=0,drag=false,lastX=0,lastY=0;const map=document.getElementById('map'),v=document.getElementById('viewport');
            const update=()=>map.style.transform=`translate(${dx}px,${dy}px) scale(${zoom})`;
            document.getElementById('layer').onchange=e=>map.src=e.target.value+'.png';document.getElementById('reset').onclick=()=>{zoom=1;dx=dy=0;update()};
            v.onwheel=e=>{e.preventDefault();zoom=Math.max(1,Math.min(16,zoom*Math.exp(-e.deltaY*.001)));update()};
            v.onpointerdown=e=>{drag=true;lastX=e.clientX;lastY=e.clientY;v.setPointerCapture(e.pointerId)};
            v.onpointermove=e=>{if(drag){dx+=e.clientX-lastX;dy+=e.clientY-lastY;lastX=e.clientX;lastY=e.clientY;update()}};v.onpointerup=()=>drag=false;
            </script></html>
            """.formatted(settings.seed(), width / 1000.0, length / 1000.0, settings.cubic() ? GeographicPlan.CUBIC_ALGORITHM_VERSION : GeographicPlan.ALGORITHM_VERSION,
                options, x, x + width, z, z + length, settings.seaLevel());
        Files.writeString(directory.resolve("index.html"), html);
    }

    private static Map<String, String> parse(String[] arguments) {
        Map<String, String> result = new LinkedHashMap<>();
        SetOfOptions.validate(arguments);
        for (int index = 0; index < arguments.length; index += 2) {
            result.put(arguments[index].substring(2), arguments[index + 1]);
        }
        return result;
    }

    private static int integer(Map<String, String> options, String name, int fallback) {
        return Integer.parseInt(options.getOrDefault(name, Integer.toString(fallback)));
    }

    private static final class SetOfOptions {
        private static void validate(String[] arguments) {
            var allowed = java.util.Set.of("seed", "cubic", "width", "length", "minY", "height", "seaLevel", "continents", "plates",
                "oceanPermille", "tileCells", "cacheMiB", "workingMiB", "systemBudgetMiB", "workers", "storageMiB",
                "pixels", "spacing", "x", "z", "regionWidth", "regionLength", "output", "dataset", "backend", "deviceIndex", "gpuMiB",
                "shelfPermille", "slopePermille", "abyssPermille", "basinPermille", "deepPermille", "trenchPermille", "maximumDepth", "hotspotChains", "islandScalePermille");
            if (arguments.length % 2 != 0) {
                throw new IllegalArgumentException("Preview options require --name value pairs");
            }
            for (int index = 0; index < arguments.length; index += 2) {
                if (!arguments[index].startsWith("--") || !allowed.contains(arguments[index].substring(2))) {
                    throw new IllegalArgumentException("Unknown preview option " + arguments[index]);
                }
            }
        }
    }
}
