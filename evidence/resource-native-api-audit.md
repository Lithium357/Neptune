# Inherited resource API audit — Minecraft1.21.11, December17

Pinned inputs are Yarn1.21.11+build.6 and the local Minecraft1.21.11 named common JAR, inspected with Java21 `javap -p`. This extends the mining-native-api-audit.md contract; it does not establish complete world simulation or release acceptance.

The old exact-class checks excluded native subclasses even when they inherited the ordinary resource implementations. GrassBlock and PillarBlock inherit the relevant standard removal methods; AxeItem, ShovelItem and HoeItem inherit Item.postMine. In contrast, IceBlock has specialized break behavior, ExperienceDroppingBlock specializes dropped-stack callbacks to award XP, and ShearsItem specializes postMine. Those cases must not silently use a plain-block/tool approximation.

CubeResourceRules checks declaring method owners through Java reflection. It never reflectively invokes callbacks. Fabric MappingResolver resolves pinned intermediary owner/name/descriptor tuples to the current runtime namespace; no development-only named method string is used for lookup. Missing contracts throw explicitly. Results are cached per runtime class, separately for mining, placement and tools. Registry/class inspection happens on the server owner before a resource action is admitted; workers still receive recorded outcomes rather than live callbacks.

| Contract | Intermediary method | Expected implementation owner |
| --- | --- | --- |
| Item postMine | method_7879 | Item/class_1792 |
| Block onBreak, onBroken, afterBreak | method_9576, method_9585, method_9556 | Block/class_2248 |
| Dropped stacks / replaced state | method_9565, method_66388 | AbstractBlock/class_4970 |
| Placement / added state | method_9567, method_9615 | Block / AbstractBlock |
| Outline / collision shape | method_9530, method_9549 | AbstractBlock |

The exact parameter descriptors and native Class parameters are in CubeResourceRules. Resource classification also rejects air, fluids and block entities. Actual operation admission separately requires a full cube and native reach, ray, placement state/collision or breaking/tool checks. Placement needs a resident one-block neighbor halo, clipped to the finite world, before computing the native placement state. Unknown neighbors defer the input; they are not replaced with host-column air. The audit is conservative: a specialized method is rejected even if a particular subclass might safely delegate to its parent.

Only explicit source6, geographic-native-resources-v1, enables inherited defaults. Sources1–5 retain their saved policy, formats and fingerprints. Geography generation and palette/item/journal encodings are unchanged; source6 expresses a capability change rather than reinterpreting old terrain. Old builds reject its descriptor instead of silently loading the broader semantics.

This checks compatibility with the existing resource transaction path. It does not execute the full native neighbor, random/scheduled tick, redstone, vibration, use-item or container callback lifecycle. Specialized ice, XP or compound-block behavior remains required work. Development runs exercise the named namespace; a packaged production client launch of the new reflection path remains unverified until tested separately.
