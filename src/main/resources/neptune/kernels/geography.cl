uint geo_hash(int x, int z, uint salt, uint low, uint high) {
    uint value = (uint)x * 0x9e3779b9u ^ (uint)z * 0x85ebca6bu ^ low ^ high * 0xc2b2ae35u ^ salt;
    value ^= value >> 16;
    value *= 0x7feb352du;
    value ^= value >> 15;
    value *= 0x846ca68bu;
    return value ^ (value >> 16);
}

long geo_sqrt(long value) {
    long remainder = value;
    long result = 0;
    long bit = 1L << 62;
    while (bit > remainder) {
        bit >>= 2;
    }
    while (bit != 0) {
        if (remainder >= result + bit) {
            remainder -= result + bit;
            result = (result >> 1) + bit;
        } else {
            result >>= 1;
        }
        bit >>= 2;
    }
    return result;
}

int geo_floor(int value, int divisor) {
    int quotient = value / divisor;
    return value % divisor < 0 ? quotient - 1 : quotient;
}

int geo_lerp(int first, int second, int fraction) {
    return first + (int)(((long)second - first) * fraction / 1024);
}

int geo_fade(long value) {
    return (int)(value * value * (3072 - 2 * value) / 1048576);
}

int geo_noise(int x, int z, int scale, uint salt, uint low, uint high) {
    int grid_x = geo_floor(x, scale);
    int grid_z = geo_floor(z, scale);
    int fraction_x = geo_fade(((long)x - (long)grid_x * scale) * 1024 / scale);
    int fraction_z = geo_fade(((long)z - (long)grid_z * scale) * 1024 / scale);
    int north = geo_lerp((int)(geo_hash(grid_x, grid_z, salt, low, high) >> 16) - 32768,
        (int)(geo_hash(grid_x + 1, grid_z, salt, low, high) >> 16) - 32768, fraction_x);
    int south = geo_lerp((int)(geo_hash(grid_x, grid_z + 1, salt, low, high) >> 16) - 32768,
        (int)(geo_hash(grid_x + 1, grid_z + 1, salt, low, high) >> 16) - 32768, fraction_x);
    return geo_lerp(north, south, fraction_z);
}

__kernel void geographic_grid(__global const int *plan, __global int *output,
                              int origin_x, int origin_z, int spacing, int width) {
    size_t index = get_global_id(0);
    int x = origin_x + (int)(index % width) * spacing;
    int z = origin_z + (int)(index / width) * spacing;
    int score = 2147483647;
    int nearest_lobe = -1;
    for (int lobe = 0; lobe < plan[6]; lobe++) {
        int offset = 9 + lobe * 5;
        long nx = ((long)x - plan[offset]) * 1024 / plan[offset + 2];
        long nz = ((long)z - plan[offset + 1]) * 1024 / plan[offset + 3];
        int distance = (int)geo_sqrt(nx * nx + nz * nz);
        if (distance < score) {
            score = distance;
            nearest_lobe = offset;
        }
    }
    score -= geo_noise(x, z, 4096, 17u, (uint)plan[0], (uint)plan[1]) / 256;
    int margin = plan[5] - score;
    int first = -1;
    long first_distance = 0x7fffffffffffffffL;
    int plate_start = 9 + plan[6] * 5;
    int warped_x = x + geo_noise(x, z, 32768, 71u, (uint)plan[0], (uint)plan[1]) / 16;
    int warped_z = z + geo_noise(x, z, 32768, 89u, (uint)plan[0], (uint)plan[1]) / 16;
    for (int plate = 0; plate < plan[7]; plate++) {
        int offset = plate_start + plate * 5;
        long dx = (long)warped_x - plan[offset];
        long dz = (long)warped_z - plan[offset + 1];
        long distance = dx * dx + dz * dz;
        if (distance < first_distance) {
            first = offset;
            first_distance = distance;
        }
    }
    int boundary_distance = 2147483647;
    int boundary = 0;
    int mountain = 0;
    int volcanic = 0;
    int trench = 0;
    int ridge = 0;
    int rift = 0;
    int edge_start = plate_start + plan[7] * 5;
    for (int edge = 0; edge < plan[8]; edge++) {
        int offset = edge_start + edge * 6;
        long dx = (long)plan[offset + 2] - plan[offset];
        long dz = (long)plan[offset + 3] - plan[offset + 1];
        long length = plan[offset + 5];
        long along = (((long)warped_x - plan[offset]) * dx + ((long)warped_z - plan[offset + 1]) * dz) / length;
        along = max(0L, min(length, along));
        long nearest_x = plan[offset] + dx * along / length;
        long nearest_z = plan[offset + 1] + dz * along / length;
        long distance_x = warped_x - nearest_x;
        long distance_z = warped_z - nearest_z;
        int distance = (int)geo_sqrt(distance_x * distance_x + distance_z * distance_z);
        int type = plan[offset + 4];
        if (distance < boundary_distance) {
            boundary_distance = distance;
            boundary = type;
        }
        int influence = max(0, 1000 - (int)min(1000L, (long)distance * 1000 / 16000));
        if (type == 1 || type == 2) {
            mountain = max(mountain, influence);
        }
        if (type == 2 || type == 3 || type == 5) {
            volcanic = max(volcanic, influence);
        }
        if (type == 2 || type == 3) {
            trench = max(trench, influence);
        }
        if (type == 5) {
            ridge = max(ridge, influence);
        }
        if (type == 4 || type == 6) {
            rift = max(rift, influence);
        }
    }
    if (margin <= 0) {
        mountain = 0;
    }
    int height;
    if (margin > 0) {
        height = plan[2] + max(1, 20 + min(400, margin / 3)
            + geo_noise(x, z, 2048, 29u, (uint)plan[0], (uint)plan[1]) / 1024
            + (int)((long)mountain * mountain * 1600 / 1000000) - rift / 5);
    } else {
        int depth = 200 + min(600, -margin / 2) + geo_noise(x, z, 8192, 53u, (uint)plan[0], (uint)plan[1]) / 400;
        if (margin > -100) {
            depth = 10 + (-margin * depth / 100);
        }
        depth += trench * 900 / 1000;
        depth = max(1, depth - ridge / 5);
        height = plan[2] - max(1, depth);
    }
    output[index * 7] = max(plan[3] + 32, min(plan[4] - 64, height));
    output[index * 7 + 1] = margin > 0 ? plan[nearest_lobe + 4] : -1;
    output[index * 7 + 2] = (first - plate_start) / 5;
    output[index * 7 + 3] = boundary_distance >= 16000 ? 0 : boundary;
    output[index * 7 + 4] = boundary_distance;
    output[index * 7 + 5] = mountain;
    output[index * 7 + 6] = volcanic;
}
