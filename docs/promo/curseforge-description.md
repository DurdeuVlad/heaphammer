![HeapHammer](https://media.forgecdn.net/attachments/2491/473/heaphammer-banner-26-png.png)

**Find the mod that leaks memory before your players do.** HeapHammer is a server-side test that compresses a day of player traffic into a run of a minute or two, then tells you in one word whether memory came back: **PASS** or **SUSPICIOUS**. Players install nothing.

## Why server owners and pack makers use it

*   **Catch leaks before release, not after the crash.** Leaks in a big pack usually show up after 24 to 48 hours of real play, as `OutOfMemoryError: Java heap space`. HeapHammer reproduces that load on demand, so you can test every pack update before it ships.
*   **One clear verdict, backed by numbers.** Each run measures retained memory after every cycle and fits a line through it. You get the slope in MB per cycle, the R² fit and a verdict: PASS, PASS (plateau) or SUSPICIOUS.
*   **Pin the leak on one mod.** Run before and after adding a mod, then `/hh report diff` compares the two runs and the environment they ran in. A clean run against a leaking run shows exactly which change caused it.
*   **Real Minecraft mechanics, no mod-specific setup.** It loads chunks with real chunk tickets, spawns and removes entities, and places and breaks block entities. That exercises whatever is installed, including leaks that only appear when two mods run together.
*   **Safe on a live world.** It only touches its own test chunks and entities, never player builds or spawn. Work is capped per tick (15 ms by default), a memory circuit breaker stops a run when free heap gets low, and `/hh stop` aborts and releases everything.
*   **Repeatable.** Every run is seeded. `/hh replay` repeats the exact same operations, so a leak you found once can be shown again to a mod author.

## What it catches

*   Minimap and land-claim mods that keep chunk data after the chunk unloads.
*   Damage-indicator and entity-tracking mods that never forget a dead mob.
*   Mods that keep every player who logged out or respawned.
*   Tech mods whose machines stay registered after they are broken.
*   Leaks that only happen with two specific mods together, the hardest ones to find by testing mods one at a time.

## Quick start

Drop the jar in the server's `mods` folder and restart. Then, from the console or in game as an operator:

```
/hh doctor
/hh run chunks
```

The verdict appears in the console and in the chat of every operator after a minute or two. If your server has just started, run the test twice: Minecraft still fills its caches during the first one.

Hunting a leak after a pack update? Run the same test on the old and the new pack, then `/hh report diff <runA> <runB>`.

## Proof

On a real dedicated server, the plain `/hh run chunks` gives a clean server +0.03 MB per cycle and a PASS. With a test mod that keeps every unloaded chunk, the same command gives +5.65 MB per cycle and SUSPICIOUS, and names what stayed: 851 of 851 chunks. A mod that keeps every dead mob adds only 0.53 MB per cycle, which heap numbers alone would miss. HeapHammer counts the mobs and reports 320 of 320.

It also works beside the mods you already run. We tested it in packs of 92 to 98 popular mods on 26.1.2 and 26.3 (Fabric and NeoForge), 198 mods (NeoForge 1.21.1, with a real player online), 113 mods (Forge 1.20.1), 24 mods (Forge 1.12.2) and 11 mods (Forge 1.7.10). In five of those packs the login test found a real leak in an installed mod that kept a player object in memory for every login or respawn.

## Commands

| Command | What it does |
| --- | --- |
| <code>/hh doctor</code> | Server readiness, loaded chunks, leftover test tickets |
| <code>/hh run chunks / entities / blockentities / players</code> | Run a stress workload |
| <code>/hh status</code> / <code>/hh stop</code> / <code>/hh cleanup</code> | Watch, abort, clean up |
| <code>/hh report list / show last</code> | Slope, R², verdict and rationale |
| <code>/hh report diff RUN_A RUN_B</code> | Compare two runs and their environments |
| <code>/hh replay RUN_ID</code> | Repeat the exact same operations |
| <code>/hh diagnostics histogram / heapdump</code> | Top classes by size, or an .hprof for MAT or JProfiler |
| <code>/hh config show / reload</code> | See and change every safety limit |

Every command tab-completes. Commands need operator level 2 by default; LuckPerms and Fabric Permissions API nodes work per command group.

## Limits you control

Oversized runs are refused before they start, and the message names the config key to raise. Defaults: radius 32 chunks, 50 iterations, batch 128, at most 35 ms of work per tick, circuit breaker at 64 MB free heap.

## Supported versions

| Minecraft | Fabric | NeoForge | Forge | Java |
| --- | --- | --- | --- | --- |
| 26.3 | Yes | Yes | | 25 |
| 26.1.2 | Yes | Yes | | 25 |
| 1.21.1 | Yes | Yes | | 21 |
| 1.20.1 | Yes | | Yes | 17 |
| 1.18.2 | Yes | | Yes | 17 |
| 1.16.5 | Yes | | Yes | 8 or newer (Forge: 8) |
| 1.12.2 | | | Yes | 8 |
| 1.7.10 | | | Yes | 8 |

Every jar runs all four tests on a real dedicated server before we release it. On 1.16.5, 1.12.2 or 1.7.10, please use 1.3.0 or newer: several older files did not work on a real server.

Server-side only. License: LGPL-3.0, free to include in any modpack.

Not sure which mod leaks? Try the [HeapHammer Diagnostics Pack](https://www.curseforge.com/minecraft/modpacks/heaphammer-diagnostics-pack): HeapHammer and Spark, ready to run on a Fabric server.

Source: [GitHub](https://github.com/DurdeuVlad/heaphammer) · Issues: [GitHub issues](https://github.com/DurdeuVlad/heaphammer/issues)

***

Found a bug, or have an idea for this mod? Tell us in the [Dwurdy Workshop Discord](https://discord.gg/JEEffxDDMW), where we maintain it. Developers, testers, 3D modellers and 2D artists are welcome, and any help is appreciated.

We also maintain: [Create: Contour](https://www.curseforge.com/minecraft/mc-mods/create-contour), [Dawnmine](https://www.curseforge.com/minecraft/mc-mods/dawnmine), [Dungeon World](https://www.curseforge.com/minecraft/mc-mods/dungeon-world), [Dwurdy Sharks](https://www.curseforge.com/minecraft/mc-mods/dwurdy-sharks), [Gatehouse](https://www.curseforge.com/minecraft/mc-mods/gatehouse), [ItemGraph](https://www.curseforge.com/minecraft/mc-mods/itemgraph), [Lifepath](https://www.curseforge.com/minecraft/mc-mods/lifepath), [Straja](https://www.curseforge.com/minecraft/mc-mods/straja), [StoryNPCs](https://www.curseforge.com/minecraft/mc-mods/storynpcs).
