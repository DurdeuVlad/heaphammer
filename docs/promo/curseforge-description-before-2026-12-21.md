# HeapHammer

A server-side tool that tests a Minecraft server for memory leaks. Players install nothing.

## The problem

Memory leaks in a large modpack usually only show up after the server has run for a day or two under real player load: someone flying with an Elytra, a mob farm running nonstop, machines cycling. By the time it crashes, you no longer know which mod caused it.

## What it does

HeapHammer runs that kind of load on demand and fits it into about two minutes. It loads chunks, spawns and removes entities, and places and breaks block entities through the same code paths a real player would use. Then it checks whether memory came back down or kept climbing. The result is one of:

*   **PASS**: memory recovered.
*   **PASS (plateau)**: memory settled after an initial cache warm-up.
*   **SUSPICIOUS**: memory keeps growing cycle after cycle. That is a leak.

It needs no mod-specific setup. It exercises the vanilla server, so it works with whatever is installed.

## What it catches

*   Minimap and land-claim mods that keep chunk data after the chunk unloads.
*   Entity-tracking or damage-indicator mods that don't clean up after mobs despawn.
*   Tech mods whose machines don't unregister when broken.
*   Leaks that only appear when two specific mods run together, which are the hardest to find.

## Safe on a live server

It only touches its own test chunks and entities, never player builds or the world spawn. Work is limited to 15 ms per tick, so it should not cause lag or trip your watchdog. `/hh stop` or `/hh cleanup` stops a test and clears everything immediately.

## Quick start

Put the jar in the server's `mods` folder, then run these from the console or in game as an operator:

```
/hh doctor
/hh run chunks --iterations=5 --batch=10 --radius=8 --strategy=spiral
/hh report show last
```

If you are hunting a leak after adding a mod, run it before and after, then compare with `/hh report diff` to see which run changed the numbers.

All commands need operator level 2 or higher. Fabric Permissions API and LuckPerms also work.

## Commands

| Command | What it does |
| --- | --- |
| <code>hh doctor</code> | Server readiness, chunk and ticket health |
| <code>hh run chunks / entities / blockentities</code> | Run a stress workload |
| <code>hh status</code> / <code>hh stop</code> / <code>hh cleanup</code> | Monitor and halt |
| <code>hh report show &lt;id or last&gt;</code> | Retention slope, R², verdict |
| <code>hh report diff &lt;runA&gt; &lt;runB&gt;</code> | Compare two runs to find a regression |
| <code>hh replay &lt;run-id&gt;</code> | Replay the exact operation sequence |
| <code>hh diagnostics histogram / heapdump</code> | JVM class histogram or .hprof dump |

## Test results

86 automated tests pass. On a real dedicated server, a clean install measured 0.75 MB of retained memory per cycle (no false alarm), and a build with a deliberately seeded leak measured 10.56 MB per cycle. It also caught a leak that only appeared with two specific mods loaded together, which is easy to miss when testing mods one at a time.

## Supported versions

*   Forge: 1.7.10, 1.12.2
*   Fabric: 1.16.5, 1.18.2, 1.19.2, 1.20.1, 1.21.1, 1.21.4
*   NeoForge: 1.21.1

License: LGPL-3.0.

***

Found a bug, or have an idea for this mod? Tell us in the [Dwurdy Workshop Discord](https://discord.gg/JEEffxDDMW), where we maintain it. Developers, testers, 3D modellers and 2D artists are welcome, and any help is appreciated.

We also maintain: [Create: Contour](https://www.curseforge.com/minecraft/mc-mods/create-contour), [Dawnmine](https://www.curseforge.com/minecraft/mc-mods/dawnmine), [Dungeon World](https://www.curseforge.com/minecraft/mc-mods/dungeon-world), [Dwurdy Sharks](https://www.curseforge.com/minecraft/mc-mods/dwurdy-sharks), [Gatehouse](https://www.curseforge.com/minecraft/mc-mods/gatehousemc), [ItemGraph](https://www.curseforge.com/minecraft/mc-mods/itemgraph), [Lifepath](https://www.curseforge.com/minecraft/mc-mods/lifepath), [Straja](https://www.curseforge.com/minecraft/mc-mods/straja).
