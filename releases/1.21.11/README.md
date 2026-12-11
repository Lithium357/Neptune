# Neptune 0.4.1 development — Minecraft 1.21.11

Use exactly Minecraft Java Edition1.21.11, Fabric Loader0.20.1 and Java21. Put neptune-0.4.1-development-all-in-one.jar in that profile's mods folder, keeping only one Neptune JAR installed. Fabric API0.141.7+1.21.11 and required LWJGL/OpenCL libraries, including Windows/Linux natives, are bundled. Loader, Java and graphics drivers remain system/launcher prerequisites. Unsupported OpenCL falls back to CPU.

Create a **new Normal world**. This build uses chunk algorithm9 and explicitly rejects earlier Neptune generation formats, including0.4.0/chunk8. Retain the matching earlier build/profile to reopen older development worlds; no automatic conversion is provided. The Technical Foundation preset remains a flat diagnostic.

This checkpoint repairs disconnected jungle vines, overlapping two-block plants and kelp columns, and falsely dark native vegetation lighting queries. Complete plant proposals and their hidden alternatives persist with chunks. Native structures below the seabed, finite temple/canopy protection, terrain precision/local relief and late client block/light publication retain the0.4.0 repairs.

Interrupted generation also passes:24 disk-loaded chunks retain7952 exact proposals before resuming, and the completed world matches reverse generation. Coastal/structure/client-update/save checks and packaged entrypoint startup to the unaccepted EULA gate pass.

Validation results and remaining gates are recorded in ../../BENCHMARKS.md and ../../KNOWN_ISSUES.md. The full four-habitat comparison checks37453824 actual block states across opposite exploration orders, plus exact retained proposals and actual plant support;92 unit tests pass. Candidate payload codec/gzip size totals98819bytes over36 sampled chunks. These are named-seed fixture results, not whole-world guarantees.

The engine remains the intermediate4064-block column profile, Y-2032..2031, sea+48. Final independent cubes, approved9km/11km geography, expanded mobs/content and fullV1 release acceptance remain unfinished. Broad terrain aesthetics, long exploration, other seeds/biomes and ordinary-distance TPS/FPS need further validation. Forced region generation produces catch-up warnings. Linux natives are bundled; Linux gameplay is unverified.

The earlier0.4.0 JAR remains available for its own chunk8 worlds. SHA256.txt identifies both immutable artifacts.
