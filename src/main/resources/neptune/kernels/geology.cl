__kernel void geology_volume(__global const int *columns, __global int *output,
    int origin_x, int origin_z, int spacing, int width, int count, int vertical_origin, int vertical_spacing,
    int relative, int minimum_y, int maximum_y, int sea_level, int seed_low, int seed_high) {
    int index = (int)get_global_id(0);
    int column = index % count;
    int offset = column * 12;
    int level = index / count;
    int x = origin_x + column % width * spacing;
    int z = origin_z + column / width * spacing;
    int surface = columns[offset];
    int y = relative ? surface - vertical_origin - level * vertical_spacing : vertical_origin + level * vertical_spacing;
    int depth = surface - y;
    if (y < minimum_y || y > maximum_y || depth < 0) { output[index] = GEOLOGY_AIR; return; }
    int province = columns[offset + 5];
    int mountain = columns[offset + 6];
    int volcanic = columns[offset + 7];
    int feature = columns[offset + 8];
    int basement = columns[offset + 9];
    int structural_offset = columns[offset + 10];
    int thickness = columns[offset + 11];
    int stratum = geo_floor(y - structural_offset, thickness);
    int five = stratum - geo_floor(stratum, 5) * 5;
    int volcanic_floor = feature > 0 ? sea_level - 800
        + geo_precise_noise(x, z, 4096, 353, (uint)seed_low, (uint)seed_high) / 256 : surface - 96 - volcanic / 2;
    if ((volcanic >= 650 || feature > 0) && y >= volcanic_floor) {
        int shore_distance = surface > sea_level ? surface - sea_level : sea_level - surface;
        if (feature > 0 && shore_distance <= 24 && depth < 5) { output[index] = GEOLOGY_BLACK_VOLCANIC_SAND; return; }
        if (feature > 0 && surface > sea_level + 128 && depth < 3
            && geo_precise_noise(x, z, 1024, 293, (uint)seed_low, (uint)seed_high) > 16000) { output[index] = GEOLOGY_VOLCANIC_ASH; return; }
        if (feature > 0 && y > sea_level && depth < 80) { output[index] = GEOLOGY_SCORIA; return; }
        output[index] = five == 0 && depth < 256 ? GEOLOGY_TUFF : GEOLOGY_BASALT; return;
    }
    if (province == 0 && depth < 12 && surface > sea_level + 4 && columns[offset + 3] > 0 && columns[offset + 4] > 600
        && columns[offset + 2] > 0 && columns[offset + 2] < 4096 && columns[offset + 1] != (int)0x80000000
        && geo_precise_noise(x, z, 512, 307, (uint)seed_low, (uint)seed_high) > 18000) { output[index] = GEOLOGY_TRAVERTINE; return; }
    int grade = min(1000, mountain + max(0, basement - y) / 2);
    if (y < basement) {
        int intrusion = geo_precise_noise(x + y * 3, z - y * 2, 8192, 283, (uint)seed_low, (uint)seed_high);
        if (y < sea_level - 800 + structural_offset / 2 && intrusion < 18000) { output[index] = GEOLOGY_DEEPSLATE; return; }
        if (mountain >= 550) { output[index] = stratum - geo_floor(stratum, 3) * 3 == 0 ? GEOLOGY_SCHIST : GEOLOGY_GNEISS; return; }
        output[index] = intrusion > 10000 ? GEOLOGY_GRANITE : intrusion < -12000 ? GEOLOGY_DIORITE : GEOLOGY_ANDESITE; return;
    }
    int layer = stratum - geo_floor(stratum, 4) * 4;
    int material;
    if (province == 0) { material = layer < 2 ? GEOLOGY_LIMESTONE : layer == 2 ? GEOLOGY_SHALE : GEOLOGY_CALCITE; }
    else if (province == 1) { material = layer < 2 ? GEOLOGY_SHALE : layer == 2 ? GEOLOGY_SANDSTONE : GEOLOGY_LIMESTONE; }
    else if (province == 2) { material = layer < 2 ? GEOLOGY_SANDSTONE : layer == 2 ? GEOLOGY_LIMESTONE : GEOLOGY_STONE; }
    else { material = layer == 0 ? GEOLOGY_ANDESITE : layer == 3 ? GEOLOGY_GRANITE : GEOLOGY_STONE; }
    if (grade >= 550) {
        if (material == GEOLOGY_LIMESTONE || material == GEOLOGY_CALCITE) { material = GEOLOGY_MARBLE; }
        else if (material == GEOLOGY_SHALE) { material = grade >= 850 ? GEOLOGY_SCHIST : GEOLOGY_SLATE; }
        else if (material == GEOLOGY_SANDSTONE) { material = GEOLOGY_QUARTZITE; }
        else if (material == GEOLOGY_STONE || material == GEOLOGY_ANDESITE || material == GEOLOGY_GRANITE || material == GEOLOGY_DIORITE) {
            material = grade >= 850 ? GEOLOGY_GNEISS : GEOLOGY_SCHIST;
        }
    }
    output[index] = material;
}
