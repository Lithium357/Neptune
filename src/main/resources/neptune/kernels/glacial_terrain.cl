long glacier_coordinate(int a, int b, int c, int fraction) {
    long remaining = 65536L - fraction;
    return (remaining * remaining * a + 2L * remaining * fraction * b + (long)fraction * fraction * c) / 4294967296L;
}

int2 glacier_project(int x, int z, __global const int *curve, int radius) {
    if (x < min(curve[0], min(curve[2], curve[4])) - radius || x > max(curve[0], max(curve[2], curve[4])) + radius
        || z < min(curve[1], min(curve[3], curve[5])) - radius || z > max(curve[1], max(curve[3], curve[5])) + radius) { return (int2)(-1, 0); }
    long best = 0x7fffffffffffffffL;
    int fraction = 0, px = curve[0], pz = curve[1];
    for (int step = 1; step <= 8; step++) {
        int nx = (int)glacier_coordinate(curve[0], curve[2], curve[4], step * 8192);
        int nz = (int)glacier_coordinate(curve[1], curve[3], curve[5], step * 8192);
        long vx = (long)nx - px, vz = (long)nz - pz;
        long length = vx * vx + vz * vz;
        long f = length == 0 ? 0 : clamp((((long)x - px) * vx + ((long)z - pz) * vz) * 65536 / length, 0L, 65536L);
        long dx = (long)x - px - vx * f / 65536, dz = (long)z - pz - vz * f / 65536;
        long squared = dx * dx + dz * dz;
        if (squared < best) { best = squared; fraction = (step - 1) * 8192 + (int)(f / 8); }
        px = nx; pz = nz;
    }
    return best > (long)radius * radius ? (int2)(-1, 0) : (int2)((int)geo_sqrt(best), fraction);
}

__kernel void glacial_terrain(__global const int *input, __global int *output,
    int origin_x, int origin_z, int spacing, int width, int count, int curves, int minimum_y, int maximum_y) {
    int cell = (int)get_global_id(0), out = cell * 8;
    int x = origin_x + cell % width * spacing, z = origin_z + cell / width * spacing;
    int ground = input[cell], bed = ground, surface = (int)0x80000000;
    for (int field = 0; field < 8; field++) { output[out + field] = field == 6 ? -1 : 0; }
    int background = count + cell * 4;
    if (input[background + 1] > 0) {
        bed = max(minimum_y + 32, ground - input[background]);
        surface = min(maximum_y - 16, bed + input[background + 1]);
        output[out + 6] = input[background + 3]; output[out + 7] = input[background + 2];
    }
    for (int curve_index = 0; curve_index < curves; curve_index++) {
        __global const int *curve = input + count * 5 + curve_index * 24;
        int2 projection = glacier_project(x, z, curve, curve[23]);
        if (projection.x < 0) { continue; }
        int d = projection.x, t = projection.y;
        int local_width = (int)glacier_coordinate(curve[12], curve[13], curve[14], t);
        if (local_width <= 0 || d > local_width * 2) { continue; }
        int center_bed = (int)glacier_coordinate(curve[6], curve[7], curve[8], t);
        long cross = (long)d * d;
        int valley = center_bed + (int)(max(0, ground - center_bed) * cross / ((long)local_width * local_width * 4));
        bed = min(bed, max(max(minimum_y + 32, ground - 256), valley));
        if (d > local_width) { continue; }
        int center_head = (int)glacier_coordinate(curve[9], curve[10], curve[11], t);
        int head = center_head - (int)(max(0, center_head - center_bed) * cross / ((long)local_width * local_width));
        head = min(maximum_y - 16, head);
        if (head <= valley || head <= surface) { continue; }
        surface = head;
        int dx = (int)(((long)curve[2] - curve[0]) * (65536 - t) + ((long)curve[4] - curve[2]) * t);
        int dz = (int)(((long)curve[3] - curve[1]) * (65536 - t) + ((long)curve[5] - curve[3]) * t);
        long length = geo_sqrt((long)dx * dx + (long)dz * dz);
        output[out + 3] = length == 0 ? 0 : (int)((long)dx * 1024 / length);
        output[out + 4] = length == 0 ? 0 : (int)((long)dz * 1024 / length);
        output[out + 2] = (int)glacier_coordinate(curve[15], curve[16], curve[17], t);
        output[out + 5] = (int)glacier_coordinate(curve[18], curve[19], curve[20], t);
        output[out + 6] = curve[21]; output[out + 7] = curve[22];
    }
    output[out] = bed;
    output[out + 1] = surface > bed ? min(surface, bed + 384) : (int)0x80000000;
    if (output[out + 1] == (int)0x80000000) {
        for (int field = 2; field < 8; field++) { output[out + field] = field == 6 ? -1 : 0; }
    }
}
