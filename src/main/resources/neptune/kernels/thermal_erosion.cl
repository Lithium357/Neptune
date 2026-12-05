int2 thermal_outflow(__global const int *grid, int cell, int width, int height, int spacing, int sea_level) {
    int elevation = grid[cell * 2];
    if (elevation <= sea_level || elevation < grid[cell * 2 + 1]) {
        return (int2)(cell, 0);
    }
    int lowest = cell;
    int protected_level = sea_level;
    int x = cell % width;
    int z = cell / width;
    for (int dz = -1; dz <= 1; dz++) {
        for (int dx = -1; dx <= 1; dx++) {
            int nx = x + dx;
            int nz = z + dz;
            if (nx >= 0 && nz >= 0 && nx < width && nz < height) {
                int next = nz * width + nx;
                protected_level = max(protected_level, grid[next * 2 + 1]);
                if (grid[next * 2] < grid[lowest * 2]) {
                    lowest = next;
                }
            }
        }
    }
    int difference = elevation - grid[lowest * 2] - max(1, spacing * 7 / 10);
    int amount = difference > 0 ? max(0, min(min(16, difference / 8), elevation - protected_level)) : 0;
    return (int2)(lowest, amount);
}

__kernel void thermal_pass(__global const int *input, __global int *output,
    int width, int height, int spacing, int sea_level) {
    int cell = (int)get_global_id(0);
    int x = cell % width;
    int z = cell / width;
    int2 own = thermal_outflow(input, cell, width, height, spacing, sea_level);
    int change = -own.y;
    for (int dz = -1; dz <= 1; dz++) {
        for (int dx = -1; dx <= 1; dx++) {
            int nx = x + dx;
            int nz = z + dz;
            if (nx >= 0 && nz >= 0 && nx < width && nz < height && (dx != 0 || dz != 0)) {
                int2 incoming = thermal_outflow(input, nz * width + nx, width, height, spacing, sea_level);
                if (incoming.x == cell) {
                    change += incoming.y;
                }
            }
        }
    }
    output[cell * 2] = input[cell * 2] + change;
    output[cell * 2 + 1] = input[cell * 2 + 1];
}
