# HeapHammer 1.2.2

HeapHammer 1.2.2 fixes a startup crash on Fabric 1.16.5 and seven workload bugs found while testing 1.2.1 in game.

## Fixes

- **Fabric 1.16.5 crashed on startup** with `NoClassDefFoundError: org/slf4j/LoggerFactory` (every version since 1.0.0). Minecraft 1.16.5 ships no slf4j, so the jar now bundles slf4j-api 1.7.36 and Log4j's binding; HeapHammer logs go to the normal server log. A new CI job boots the release jar on a plain Fabric 1.16.5 server and runs `/hh version`, `/hh doctor` and `/hh status`.
- **Runs stuck in CLEANING_UP**: entity, block entity and chunk executors re-armed the hold after every remove, so an iteration took `batch x hold` ticks. The hold now runs once per iteration.
- **Entities and block entities always at y=64**, floating over superflat worlds and buried elsewhere. On Fabric and NeoForge they are now placed on the surface (`MOTION_BLOCKING_NO_LEAVES` heightmap). Forge targets keep y=64.
- **`--center` and `--radius` were ignored** by `entities`, `blockentities` and `players`. Both are honored now, in block coordinates.
- **The entity pool sampled the whole registry** (arrows, items, boats, lightning, primed TNT, the ender dragon). On Fabric and NeoForge it now holds only summonable mobs with a spawn egg, minus water-only mobs. On every target the planner never picks the ender dragon, wither, slimes, magma cubes or tadpoles. This removes a source of false SUSPICIOUS verdicts.
- **`/hh stop` left block entities behind and `/hh cleanup` removed 0** (Fabric, NeoForge): gravity blocks fell and unsupported blocks popped off. Placement skips them, never overwrites terrain, and removal only clears blocks HeapHammer placed.
- **`/hh help` was incomplete** (Fabric 1.16.5+, NeoForge). It now lists every command.
- **Verdicts flipped between identical runs**: PASS now needs a flat slope, and a growth verdict needs at least 4 cleanup checkpoints (otherwise INCONCLUSIVE).
- **Rationale printed `+-436.50 MB`** for negative deltas.

## Compatibility

Safe upgrade on every supported target: Fabric 1.16.5/1.18.2/1.20.1/1.21.1, Forge 1.7.10/1.12.2/1.16.5/1.18.2/1.20.1, NeoForge 1.21.1. Plans saved by older versions keep their explicit y.
