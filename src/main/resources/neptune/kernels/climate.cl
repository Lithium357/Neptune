__kernel void climate_rows(__global const int *elevation, __global int *output,
    int width, int origin_x, int origin_z, int spacing, int world_length, int sea_level, int seed_low, int seed_high) {
    int row = (int)get_global_id(0);
    int z = origin_z + row * spacing;
    int latitude = (int)min((long)1000, (long)abs((long)z) * 2000 / world_length);
    int west_weight = 100 + clamp((latitude - 250) * 4, 0, 800) - clamp((latitude - 650) * 4, 0, 800);
    for (int direction = 0; direction < 2; direction++) {
    int moisture = 1800;
    int previous = sea_level;
    for (int step = 0; step < width; step++) {
        int column = direction == 0 ? step : width - 1 - step;
        int index = row * width + column;
        int x = origin_x + column * spacing;
        int height = elevation[index];
        int temperature = clamp(300 - latitude * 500 / 1000 - max(0, height - sea_level) * 65 / 1000
            + geo_noise(x, z, 8192, 137, (uint)seed_low, (uint)seed_high) / 8192, -600, 450);
        if (height <= sea_level) {
            moisture = min(2400, moisture + spacing / 8 + 1);
        }
        int uplift = max(0, height - max(previous, sea_level));
        int tropical = max(0, 333 - latitude) * 2;
        int rain = clamp(100 + moisture / 3 + uplift * 4 + tropical
            + geo_noise(x, z, 16384, 149, (uint)seed_low, (uint)seed_high) / 256, 30, 5000);
        if (height > sea_level) {
            moisture = max(60, moisture - (int)((long)rain * spacing / 8192) - uplift / 2 + spacing / 128);
        }
        output[index * 2] = temperature;
        if (direction == 0) {
            output[index * 2 + 1] = rain * west_weight;
        } else {
            output[index * 2 + 1] = (output[index * 2 + 1] + rain * (1000 - west_weight)) / 1000;
        }
        previous = height;
    }
    }
}
