---
title: Mobs
description: Spawns mobs and takes them away, as a mob farm does all day.
keywords: [entity test, mob farm, entities, damage indicator, zombie, include-mod, persistent, radius, bosses]
---

```text
/hh run entities
```

Finds mods that remember a mob after it is gone: damage numbers, health bars, kill counters, mobs that never sign off.

{{ picture("mobs", "Spawned, counted, sent away. Who is still on the list?", "A player with a clipboard in the middle of a meadow full of mobs") }}

## What happens

HeapHammer spawns 40 mobs on the ground within 24 blocks of you, holds them for one second and removes them. It does this 8 times and counts how many are still in memory.

- It picks from **all land mobs of all your mods**.
- They stand still. They do not attack anybody.
- Bosses stay out: the ender dragon, the wither, and every mob that its mod marks as a boss. So do fish, slimes, magma cubes and tadpoles.

{{ shot("02-mobs", "A run in the middle of a meadow") }}

## Useful variations

| You want | Type |
|---|---|
| Only the mobs of one mod | `/hh run entities --include-mod=alexsmobs` |
| Everything except one mod | `/hh run entities --exclude-mod=alexsmobs` |
| More mobs at once | `/hh run entities --batch=100` |
| To let them stay for 10 seconds | `/hh run entities --hold=200` |
| Another place, counted in blocks | `/hh run entities --center=500,500` |
| To unload and load them in between | `/hh run entities --profile=persistent` |

The last one also unloads the chunks the mobs stand in and loads them again. That finds mods that lose track when a chunk unloads.

## What it does not find

The mobs have no will of their own here, they do not fight and they do not die. A mod that forgets something only when a mob dies or picks a fight can slip through.
