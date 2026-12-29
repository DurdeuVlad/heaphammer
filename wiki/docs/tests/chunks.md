---
title: Chunks
description: Loads chunks and lets them go, as if somebody flew over the land with an elytra.
keywords: [chunk test, elytra, map mod, claims, radius, center, strategy, spiral, ring, world gen, dimension, nether]
---

```text
/hh run chunks
```

Finds mods that remember a chunk after it is gone: maps, land claims, anything that listens to chunks being loaded.

{{ picture("chunks", "Pieces of land that come and go. If one stays, somebody is holding it.", "Pieces of land with trees and a river float apart in the sky") }}

## What happens

1. HeapHammer loads 40 chunks, at least 48 chunks away from you. Near a player or the world spawn chunks never unload, and a leak would stay hidden.
2. It holds them for one second and lets them go.
3. It waits until the game has unloaded them, cleans up and counts.
4. It does this 8 times. The first 2 rounds are warm-up and do not count.

New land is generated if nobody has been there. On your real world that makes the save file a little bigger, one more reason for [a copy](../find/first.md#1-make-a-copy-of-your-server).

## Useful variations

| You want | Type |
|---|---|
| To test the Nether | `/hh run chunks --dimension=minecraft:the_nether` |
| To see a small leak better | `/hh run chunks --batch=80` |
| To test one place, counted in chunks | `/hh run chunks --center=200,200` |
| To test a dimension of a mod | `/hh run chunks --dimension=modname:dimension` |
| The same few chunks over and over | `/hh run chunks --strategy=hotspot_churn` |

`--strategy` is the order in which chunks are picked: `spiral` (the normal one), `ring`, `random_walk`, `hotspot_churn` or `grid_sweep`. Check the spelling: a wrong name is not reported.

All flags: [All flags](../server/flags.md)
