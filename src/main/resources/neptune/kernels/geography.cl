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

int geo_precise_fade(long value) {
    return (int)(value * value * (196608 - 2 * value) / 4294967296L);
}

int geo_precise_lerp(int first, int second, int fraction) {
    return first + (int)(((long)second - first) * fraction / 65536);
}

int geo_precise_noise(int x, int z, int scale, uint salt, uint low, uint high) {
    int gx = geo_floor(x, scale);
    int gz = geo_floor(z, scale);
    int fx = geo_precise_fade(((long)x - (long)gx * scale) * 65536 / scale);
    int fz = geo_precise_fade(((long)z - (long)gz * scale) * 65536 / scale);
    int north = geo_precise_lerp((int)(geo_hash(gx, gz, salt, low, high) >> 16) - 32768,
        (int)(geo_hash(gx + 1, gz, salt, low, high) >> 16) - 32768, fx);
    int south = geo_precise_lerp((int)(geo_hash(gx, gz + 1, salt, low, high) >> 16) - 32768,
        (int)(geo_hash(gx + 1, gz + 1, salt, low, high) >> 16) - 32768, fx);
    return geo_precise_lerp(north, south, fz);
}

int geo_noise(int x, int z, int scale, uint salt, uint low, uint high) {
    return geo_precise_noise(x, z, scale, salt, low, high);
}

int geo_depth(int severity, __global const int *plan, int cubic) {
    int previous_score = 0;
    int previous_depth = 0;
    for (int band = 0; band < 6; band++) {
        int limit = plan[11 + band];
        int depth = band == 0 ? 50 : band == 1 ? 200 : band == 2 ? (cubic ? 1000 : 400)
            : band == 3 ? (cubic ? 4000 : 800) : band == 4 ? (cubic ? 6000 : 1400) : plan[17];
        if (severity <= limit) {
            return previous_depth + (int)(((long)severity - previous_score) * (depth - previous_depth) / max(1, limit - previous_score));
        }
        previous_score = limit;
        previous_depth = depth;
    }
    return plan[17];
}

int morph_shear_x(int z, uint low, uint high) {
    return geo_precise_noise(z, 0, 65536, 211u, low, high) / 2 + geo_precise_noise(z, 0, 16384, 223u, low, high) / 6
        + geo_precise_noise(z, 0, 8192, 251u, low, high) / 8;
}
int morph_shear_z(int x, uint low, uint high) {
    return geo_precise_noise(x, 0, 65536, 227u, low, high) / 2 + geo_precise_noise(x, 0, 24576, 239u, low, high) / 7
        + geo_precise_noise(x, 0, 8192, 253u, low, high) / 8;
}

int morph_segment_distance(__global const int *plan, int from, int to, int x, int z) {
    long dx = (long)plan[to] - plan[from], dz = (long)plan[to + 1] - plan[from + 1];
    long squared = dx * dx + dz * dz;
    if (squared == 0) { return 2147483647; }
    long dot = clamp(((long)x - plan[from]) * dx + ((long)z - plan[from + 1]) * dz, (long)0, squared);
    long fraction = squared <= 140737488355327L ? dot * 65536 / squared : dot / max((long)1, squared / 65536);
    fraction = min((long)65536, fraction);
    long rx = plan[from + 2] + ((long)plan[to + 2] - plan[from + 2]) * fraction / 65536;
    long rz = plan[from + 3] + ((long)plan[to + 3] - plan[from + 3]) * fraction / 65536;
    long nx = clamp(((long)x - plan[from] - dx * fraction / 65536) * 65536 / rx, (long)-1000000000, (long)1000000000);
    long nz = clamp(((long)z - plan[from + 1] - dz * fraction / 65536) * 65536 / rz, (long)-1000000000, (long)1000000000);
    return (int)geo_sqrt(nx * nx + nz * nz);
}

__kernel void geographic_grid(__global const int *plan, __global int *output,
                              int origin_x, int origin_z, int spacing, int width, int cubic) {
    size_t index = get_global_id(0);
    int x = origin_x + (int)(index % width) * spacing;
    int z = origin_z + (int)(index / width) * spacing;
    int score = 2147483647;
    int nearest_lobe = -1;
    int shape_x = cubic ? x + morph_shear_x(z, (uint)plan[0] ^ 0x494e454eu, (uint)plan[1] ^ 0x434f4e54u) / 2 : x;
    int shape_z = cubic ? z + morph_shear_z(shape_x, (uint)plan[0] ^ 0x494e454eu, (uint)plan[1] ^ 0x434f4e54u) / 2 : z;
    int hole = (-2147483647 - 1);
    for (int lobe = 0; lobe < plan[6]; lobe++) {
        int offset = GEO_HEADER + lobe * 5;
        if (cubic && (plan[offset + 2] == 0 || plan[offset + 3] == 0)) { continue; }
        long nx = clamp(((long)shape_x - plan[offset]) * 65536 / plan[offset + 2], (long)-1000000000, (long)1000000000);
        long nz = clamp(((long)shape_z - plan[offset + 1]) * 65536 / plan[offset + 3], (long)-1000000000, (long)1000000000);
        int distance = (int)geo_sqrt(nx * nx + nz * nz);
        if (cubic && plan[offset + 4] < 0) { hole = max(hole, 196608 - distance); }
        else {
            if (cubic) {
                int local_lobe = lobe % 14;
                int previous = (local_lobe >= 2 && local_lobe <= 7) || (local_lobe >= 9 && local_lobe <= 11) ? offset - 5 : local_lobe == 8 ? offset - 40 : -1;
                if (previous >= 0) { distance = min(distance, morph_segment_distance(plan, previous, offset, shape_x, shape_z)); }
            }
            if (distance < score) { score = distance; nearest_lobe = offset; }
        }
    }
    if (cubic) { score = max(score, hole); }
    if (cubic) {
        score -= geo_precise_noise(x, z, 49152, 257u, (uint)plan[0], (uint)plan[1]) / 2
            + geo_precise_noise(x, z, 16384, 263u, (uint)plan[0], (uint)plan[1]) / 3
            + geo_precise_noise(x, z, 4096, 17u, (uint)plan[0], (uint)plan[1]) / 6;
    } else { score -= geo_precise_noise(x, z, 4096, 17u, (uint)plan[0], (uint)plan[1]) / 4; }
    int fine_margin = plan[5] * 64 - score;
    int margin = fine_margin / 64;
    int first = -1;
    long first_distance = 0x7fffffffffffffffL;
    int plate_start = GEO_HEADER + plan[6] * 5;
    int warped_x = x + geo_precise_noise(x, z, 16384, 71u, (uint)plan[0], (uint)plan[1]) / 20
        + geo_precise_noise(x, z, 65536, 229u, (uint)plan[0], (uint)plan[1]) / 40;
    int warped_z = z + geo_precise_noise(x, z, 16384, 89u, (uint)plan[0], (uint)plan[1]) / 20
        + geo_precise_noise(x, z, 65536, 233u, (uint)plan[0], (uint)plan[1]) / 40;
    if (cubic) { warped_x = x + morph_shear_x(z, (uint)plan[0], (uint)plan[1]); warped_z = z + morph_shear_z(warped_x, (uint)plan[0], (uint)plan[1]); }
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
    int fault_offset = 0;
    int cliff = 0;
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
            int belt = cubic ? max(0, 1000 - (int)min(1000L, (long)distance * 1000 / 32000)) : influence;
            mountain = max(mountain, belt);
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
        if (type == 6) {
            long cross_distance = (((long)warped_x - plan[offset]) * dz - ((long)warped_z - plan[offset + 1]) * dx) / length;
            int side = (int)max(-1000L, min(1000L, cross_distance * 1000 / 32));
            int end_fade = (int)min(1000L, min(along, length - along) * 1000 / 2000);
            fault_offset += (int)((long)side * influence * end_fade * 128 / 1000000000);
            cliff |= abs(cross_distance) < 80 && influence > 800 && end_fade > 500;
        }
    }
    int coast = max(0, -margin);
    int narrow_trench = (int)((long)trench * trench * trench * trench / 1000000000);
    int offshore = (int)max(0L, min(1000L, ((long)coast - 60) * 1000 / 180));
    int severity = (int)max(1L, min(1000000000L, (long)coast * 64 + 4096
        + geo_noise(x, z, 16384, 53u, (uint)plan[0], (uint)plan[1]) / 64
        + (long)narrow_trench * offshore * 2048 / 1000 - (long)ridge * (cubic ? 8 : 32) + (long)fault_offset * 128));
    if (fine_margin <= 0) {
        mountain = 0;
    }
    int detail_x = x + geo_noise(x, z, 256, 1013, (uint)plan[0], (uint)plan[1]) / 512;
    int detail_z = z + geo_noise(x, z, 256, 1019, (uint)plan[0], (uint)plan[1]) / 512;
    long detail = ((long)geo_noise(detail_x, detail_z, 64, 991, (uint)plan[0], (uint)plan[1]) * 8
        + (long)geo_noise(detail_x, detail_z, 192, 997, (uint)plan[0], (uint)plan[1]) * 5
        + (long)geo_noise(detail_x, detail_z, 512, 1009, (uint)plan[0], (uint)plan[1]) * 3) * 2;
    int height;
    int region = 0;
    long coast_width = cubic ? 16384L : 3200L;
    if (fine_margin > 0) {
        long upland = (cubic ? 40 : 20) * 65536L + min((cubic ? 1100 : 400) * 65536L, (long)fine_margin * 1024 / 3)
            + (long)geo_noise(x, z, 2048, 29, (uint)plan[0], (uint)plan[1]) * (cubic ? 96 : 64)
            + (long)mountain * mountain * ((cubic ? 7800 : 1600) * 65536L) / 1000000 - (long)rift * 65536 / (cubic ? 2 : 5);
        int fold_x = x + geo_noise(x, z, 8192, 157, (uint)plan[0], (uint)plan[1]) / 64;
        int ridges = 32768 - abs(geo_noise(fold_x, z, cubic ? 4096 : 1024, 163, (uint)plan[0], (uint)plan[1]));
        long relief = (long)ridges * (cubic ? 2400 : 640) - (cubic ? 600 : 240) * 65536L + (long)geo_noise(x, z, 8192, 167, (uint)plan[0], (uint)plan[1]) * (cubic ? 512 : 256)
            + (long)geo_noise(x, z, 128, 173, (uint)plan[0], (uint)plan[1]) * 32;
        upland += relief * mountain * mountain / 1000000;
        long land_height = max(65536L, upland * min(coast_width, (long)fine_margin) / coast_width) + detail;
        if (cubic) { land_height = max(65536L, land_height); }
        height = plan[2] + (int)(land_height / 65536 - (land_height % 65536 < 0 ? 1 : 0));
    } else {
        int depth = geo_depth(severity, plan, cubic);
        long ocean_height = -max(65536L, (long)depth * min(coast_width, -(long)fine_margin) * 65536 / coast_width) + detail;
        if (cubic) { ocean_height = min(-65536L, ocean_height); }
        height = plan[2] + (int)(ocean_height / 65536 - (ocean_height % 65536 < 0 ? 1 : 0));
        depth = max(0, plan[2] - height);
        region = depth <= 50 ? 1 : depth <= 200 ? 2 : depth <= (cubic ? 1000 : 400) ? 3 : depth <= (cubic ? 4000 : 800) ? 4 : 5;
        if (ridge > 700 && depth > 50) {
            region = 6;
        }
        if (cliff) {
            region = 9;
        }
    }
    int canyon = 0;
    int canyon_start = edge_start + plan[8] * 6 + plan[9] * 9;
    if (fine_margin <= 0) {
        int cut = 0;
        for (int channel = 0; channel < plan[10]; channel++) {
            int offset = canyon_start + channel * 8;
            long dx = (long)plan[offset + 2] - plan[offset];
            long dz = (long)plan[offset + 3] - plan[offset + 1];
            long length = plan[offset + 4];
            long along = (((long)x - plan[offset]) * dx + ((long)z - plan[offset + 1]) * dz) / length;
            along = max(0L, min(length, along));
            long rx = (long)x - plan[offset] - dx * along / length;
            long rz = (long)z - plan[offset + 1] - dz * along / length;
            int distance = (int)geo_sqrt(rx * rx + rz * rz);
            int influence = max(0, 1000 - (int)min(1000L, (long)distance * 1000 / plan[offset + 5]));
            int incision = plan[offset + 6] + (int)(((long)plan[offset + 7] - plan[offset + 6]) * along / length);
            int local_cut = (int)((long)incision * influence * influence / 1000000);
            if (local_cut > cut) {
                cut = local_cut;
                canyon = influence;
            }
        }
        height -= cut;
        if (cut > 30) {
            region = 8;
        }
    }
    int volcanic_feature = 0;
    int local_water_level = (-2147483647 - 1);
    int volcano_start = edge_start + plan[8] * 6;
    for (int volcano = 0; volcano < plan[9]; volcano++) {
        int offset = volcano_start + volcano * 9;
        long dx = (long)x - plan[offset];
        long dz = (long)z - plan[offset + 1];
        int distance = (int)geo_sqrt(dx * dx + dz * dz);
        int radius = plan[offset + 2];
        if (distance >= radius) {
            continue;
        }
        int fraction = (int)(((long)radius - distance) * 1000 / radius);
        int weight = fraction * fraction / 1000;
        int peak = plan[2] + plan[offset + 3];
        int candidate = cubic ? (int)max((long)height, peak - ((long)plan[17] + plan[offset + 3]) * distance / radius)
            : height + (int)(((long)peak - height) * weight / 1000);
        int caldera_radius = plan[offset + 5];
        if (caldera_radius > 0 && distance < caldera_radius) {
            int depression = max(plan[offset + 6], (peak - height) / 3);
            candidate -= (int)((long)depression * (caldera_radius - distance) / caldera_radius);
            local_water_level = max(local_water_level, plan[offset + 8]);
        }
        if (candidate > height) {
            height = candidate;
            volcanic = max(volcanic, fraction);
            if (weight > 100 || cubic && height >= plan[2]) {
                volcanic_feature = caldera_radius > 0 && distance < caldera_radius ? 4 : plan[offset + 4];
                region = height < plan[2] ? 7 : 0;
            }
        }
    }
    height = max(max(plan[3] + 32, plan[2] - plan[17]), min(min(plan[4] - 16, plan[2] + (cubic ? 9000 : 1950)), height));
    int depth = max(0, plan[2] - height);
    if (depth == 0) {
        region = 0;
    }
    output[index * GEO_FIELDS] = height;
    output[index * GEO_FIELDS + 1] = fine_margin > 0 ? plan[nearest_lobe + 4] : -1;
    output[index * GEO_FIELDS + 2] = (first - plate_start) / 5;
    output[index * GEO_FIELDS + 3] = boundary_distance >= (cubic ? 32000 : 16000) ? 0 : boundary;
    output[index * GEO_FIELDS + 4] = boundary_distance;
    output[index * GEO_FIELDS + 5] = mountain;
    output[index * GEO_FIELDS + 6] = volcanic;
    output[index * GEO_FIELDS + 7] = depth;
    output[index * GEO_FIELDS + 8] = region;
    output[index * GEO_FIELDS + 9] = volcanic_feature;
    output[index * GEO_FIELDS + 10] = margin;
    output[index * GEO_FIELDS + 11] = trench;
    output[index * GEO_FIELDS + 12] = ridge;
    output[index * GEO_FIELDS + 13] = canyon;
    output[index * GEO_FIELDS + 14] = height < local_water_level ? local_water_level : height < plan[2] ? plan[2] : (-2147483647 - 1);
}
