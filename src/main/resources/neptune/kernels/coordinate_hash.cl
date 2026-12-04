__kernel void coordinate_hash(__global const uint *coordinates,
                              __global uint *output, const uint seed) {
    size_t index = get_global_id(0);
    uint value = coordinates[index] ^ seed;
    value ^= value >> 16;
    value *= 0x7feb352du;
    value ^= value >> 15;
    value *= 0x846ca68bu;
    value ^= value >> 16;
    output[index] = value;
}
