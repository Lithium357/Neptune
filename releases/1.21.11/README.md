# Neptune 0.4.0 development — Minecraft 1.21.11

Use exactly Minecraft Java Edition 1.21.11, Fabric Loader 0.20.1 and Java 21. Put the single neptune-0.4.0-development-all-in-one.jar into that profile's mods folder, with only one Neptune JAR installed. Fabric API 0.141.7+1.21.11 and the required LWJGL/OpenCL libraries, including Windows/Linux natives, are nested inside it. Loader/Java and the graphics driver are launcher/system prerequisites. OpenCL failures fall back to CPU.

Create a **new Normal world**. The Technical Foundation preset is a diagnostic flat world. This checkpoint uses new generation settings and rejects earlier Neptune worlds; keep an existing1.21.10 world with its matching older profile/build. No automatic world conversion is provided.

This remains the intermediate 4064-block column engine, Y-2032..2031, sea+48. The approved final independent-cube engine,9 km/11 km geography and revised mob/content roster are unfinished. This is a tested development checkpoint, not completed V1.

Native trial chambers, ancient cities, mineshafts and strongholds are aligned beneath the lowest rock bed across their complete footprint. Impossible layouts are rejected. Surface temples have finite protection instead of suppressing vegetation through the entire world column. Late native vegetation writes publish block/light updates to already tracking clients. Terrain calculations retain fractional precision until the final height sum and include bounded continuous local relief.

Verified on Windows/Radeon gfx1101: build and 74 unit tests; ten actual1.21.11 dimension-codec boundary cases; full-height placement/networking/fluid/entity/save/reload; natural snow/glacier features and persistence; 17 real trial spawners below the seabed and disk reload; 16,384 coastal ground columns; 294,912 client/server states; late block/light updates; strict 2,515,575-value geographic CPU/GPU parity; three-seed ocean/landscape gates; unsupported-GPU fallback; packaged entrypoint startup to the unaccepted EULA gate. See ../../BENCHMARKS.md and ../../KNOWN_ISSUES.md for exact scope and failed diagnostics.

Wider habitat/order/plant-support tests and long exploration remain open. Forced region generation produces catch-up warnings; no steady 20 TPS/60 FPS guarantee is established. Broad terrain aesthetics, conservative surface-structure envelopes and all revised later milestones remain under development. Linux natives are included, but Linux gameplay is unverified. SHA256.txt records the exact artifact hash.
