---
title: The Diagnostics Pack
description: A small Fabric modpack with HeapHammer and spark, ready to run.
keywords: [diagnostics pack, modpack, spark, profiler, fabric, lithium, ferritecore, krypton, curseforge]
---

The [HeapHammer Diagnostics Pack](https://www.curseforge.com/minecraft/modpacks/heaphammer-diagnostics-pack) is a clean place to test one suspect at a time. It holds HeapHammer, the profiler spark and Fabric API, and three mods that many servers have anyway: Lithium, FerriteCore and Krypton.

It exists for Fabric on 26.3, 26.1.2, 1.21.1, 1.20.1, 1.18.2 and 1.16.5. For Forge and NeoForge, put HeapHammer into an empty server yourself.

## Test one suspect

1. Install the pack and start it. In single player you need a world with cheats.
2. `/hh run chunks`, two times. It should say PASS.
3. Note the name of the second run from `/hh report list`.
4. Add the suspect and its libraries to the `mods` folder and restart.
5. `/hh rerun` with that name, two times.
6. `/hh report diff` with that name and `last`.

## With spark beside it

```text
/spark profiler start
/hh run chunks
/spark profiler stop
```

HeapHammer tells you whether memory stays behind, spark what the server was busy with in the same minute.
