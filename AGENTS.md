# Neptune development instructions

Read SPECIFICATION.md in its entirety. It contains the user's authoritative V1.0 requirements, supplied December 4, 2026. The user has authorized completing the full V1 product, through milestones 1–9 after the existing M0 checkpoint. Preserve the full scope and milestone sequence, and compile/test/document a reviewable checkpoint at each milestone. Do not present a foundation, preview, flat preset, or partial terrain implementation as the completed product.

Target exactly Minecraft 1.21.10, Fabric, JDK 21, Gradle/Loom, mod ID `neptune`. Pin dependencies and retain the wrapper checksum. Do not change target versions to avoid a difficult API or test. No cloud resources, purchases, paid services, API charges, or hardware upgrades are authorized.

The latest user amendment sets sea level to Y +48. The primary dimension remains min Y -2032, height 4064, maximum block Y +2031, upper exclusive boundary +2032, centered on zero; sea level does not move those bounds. Default horizontal dimensions remain 250000 by 250000. This amendment overrides earlier goal text saying sea level 0. Smaller profiles are debugging tools, not replacements. Preserve vanilla Nether and End. Generate chunks on demand; never allocate world-scale block-resolution arrays or pre-generate the entire world.

Normal new worlds now use the geographic generator. The first terrain development JAR is under releases/; the separate Technical Foundation preset remains diagnostic. The user prioritized getting an actual usable world after prolonged standalone work. Keep testing changes inside Minecraft and move toward the full playable product. M5 surface features and full M6 acceptance are still open; early integration does not complete or remove those requirements. Preserve all M7–M9 scope. World settings format 2 pins chunk algorithm version 1; explicitly version future incompatible generation changes and do not silently reinterpret saved datasets. Investigate the recorded same-seed vegetation-count variation before claiming whole-chunk exploration-order determinism.

GPU compute is core scope. Retain a CPU reference, configurable device selection and budgets, capability diagnostics, profiling, and graceful failure handling. Avoid synchronous GPU readbacks on Minecraft main threads. Bounded worker pools may compute independent data; Minecraft APIs stay on their owning threads. Persist settings/dataset versions and document CPU/GPU numerical behavior.

No new ores, tools/armor tiers, technology progression, pressure/oxygen systems, climbing equipment, cairn blocks, destructive volcanic events, mandatory optimization mods, or paid infrastructure. V1 has exactly four new full aquatic mobs and a restrained block roster. Follow the full specification for later content.

Use explicit braces and descriptive names. Keep independent compute/configuration logic separate from game integration, and client classes under `src/client`. Avoid speculative empty modules. Do not leave placeholders masquerading as completed features. The flat Technical Foundation preset is explicitly diagnostic, not final Neptune geography.

Before calling M0 complete: build with Java 21, execute automated tests, launch Minecraft with Neptune, prove the full vertical range, close/reopen a real world and verify extreme-height blocks, record actual OpenCL capability/correctness results, and exercise unsupported-device fallback. Track broader maximum-height subsystem checks and report all unverified behavior.

Maintain ROADMAP.md, ARCHITECTURE.md, BENCHMARKS.md, and KNOWN_ISSUES.md. Each milestone needs measured evidence and a reviewable Git checkpoint. Do not use destructive Git operations. Do not commit game jars, dependency caches, test worlds, credentials, or generated build directories. Put intended distributable artifacts under `releases/`.

Use `./gradlew build`, `./gradlew computeBenchmark`, and `./gradlew runClientGameTest`; see README.md for Windows equivalents. The client integration test uses singleplayer, without accepting a dedicated-server EULA. Do not accept legal agreements on the user's behalf.

On this Codex Windows host, sandboxed Java ZIP writes fail with ReadOnlyFileSystemException despite workspace write access. The isolated outside-sandbox probe and successful builds establish the difference. Use automatically reviewed tool escalation for local Gradle builds when needed; do not bypass access controls.
