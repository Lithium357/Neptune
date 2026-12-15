package dev.neptune.benchmark;

import dev.neptune.geography.*;
import java.util.*;

/** Raster measurements, deliberately independent of the continental construction primitives. */
final class MorphologyMetrics {
    private MorphologyMetrics() { }

    static Map<String, Object> measure(GeographicPlan plan, GridRequest grid, int[] values) {
        int width = grid.width(), height = grid.height(), count = width * height;
        boolean[] visited = new boolean[count]; int[] queue = new int[count];
        var land = new ArrayList<Map<String, Object>>(); var inlandWater = new ArrayList<Integer>();
        for (int origin = 0; origin < count; origin++) {
            if (visited[origin]) { continue; }
            boolean isLand = values[origin * GeoField.COUNT] >= plan.settings().seaLevel(), border = false;
            int read = 0, size = 1, perimeter = 0; queue[0] = origin; visited[origin] = true;
            double sx = 0, sz = 0, sxx = 0, szz = 0, sxz = 0; var memberships = new HashSet<Integer>();
            while (read < size) {
                int cell = queue[read++], x = cell % width, z = cell / width;
                sx += x; sz += z; sxx += x * (double) x; szz += z * (double) z; sxz += x * (double) z;
                int membership = values[cell * GeoField.COUNT + GeoField.CONTINENT.ordinal()];
                if (membership >= 0) { memberships.add(membership); }
                if (x == 0 || z == 0 || x == width - 1 || z == height - 1) { border = true; }
                for (int direction = 0; direction < 4; direction++) {
                    int nx = x + (direction == 0 ? -1 : direction == 1 ? 1 : 0);
                    int nz = z + (direction == 2 ? -1 : direction == 3 ? 1 : 0);
                    if (nx < 0 || nz < 0 || nx >= width || nz >= height) { perimeter++; continue; }
                    int next = nz * width + nx;
                    if ((values[next * GeoField.COUNT] >= plan.settings().seaLevel()) != isLand) { perimeter++; continue; }
                    if (!visited[next]) { visited[next] = true; queue[size++] = next; }
                }
            }
            if (isLand && size >= 64) {
                double xx = sxx / size - sx * sx / size / size, zz = szz / size - sz * sz / size / size;
                double xz = sxz / size - sx * sz / size / size, root = StrictMath.sqrt((xx - zz) * (xx - zz) + 4 * xz * xz);
                var component = new LinkedHashMap<String, Object>(); component.put("cells", size);
                component.put("areaSquareKilometres", size * (double) grid.spacing() * grid.spacing() / 1e6);
                component.put("momentAxisRatio", StrictMath.sqrt((xx + zz + root) / Math.max(.000001, xx + zz - root)));
                component.put("rasterPerimeterSquaredOverArea", perimeter * (double) perimeter / size);
                component.put("continentalMemberships", new TreeSet<>(memberships)); component.put("touchesWorldBorder", border); land.add(component);
            } else if (!isLand && !border && size >= 4) { inlandWater.add(size); }
        }
        land.sort(Comparator.comparingInt((Map<String, Object> item) -> ((Number) item.get("cells")).intValue()).reversed());
        inlandWater.sort(Comparator.reverseOrder());
        var result = new LinkedHashMap<String, Object>(); result.put("majorLandComponents", land); result.put("enclosedWaterComponentCells", inlandWater);
        result.put("gridSpacingBlocks", grid.spacing()); result.put("landConnectivity", "four-neighbour; major >=64 cells; enclosed water >=4 cells; sampled elevation >=sea; no feature-placement inference");
        return result;
    }
}
