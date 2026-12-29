---
title: Machines and chests
description: Places blocks that hold something, lets them run, and takes them away again.
keywords: [block entity, blockentities, tile entity, machine, chest, furnace, hopper, conduit, tech mod, create, mekanism]
---

```text
/hh run blockentities
```

Finds machines that stay registered somewhere after they are broken. In the code of the game, every block that holds something or does something on its own is a *block entity*: chests, furnaces, hoppers, signs, and nearly every machine of a tech mod.

{{ picture("machines", "Chests, furnaces, hoppers: placed in rows, then all taken away.", "A player with a hammer in front of rows of chests, furnaces, hoppers and barrels") }}

## What happens

HeapHammer places 40 of them in a grid on the ground where you stand, 8 wide and 5 deep, with a gap between. It holds them for one second and removes them, 8 times. From the server console the grid is at the coordinates 0, 0.

**It places blocks only where there is air or something like grass, and never over a build.** When a block cannot stand there, it is skipped, and the report says how many: `5 of 320 operations were refused: minecraft:brushable_block`.

{{ shot("04-machines", "Test blocks on a meadow, a moment before they go") }}

## Useful variations

| You want | Type |
|---|---|
| Only the machines of one mod | `/hh run blockentities --include-mod=create` |
| To let them run for 10 seconds | `/hh run blockentities --hold=200` |
| Another place, counted in blocks | `/hh run blockentities --center=500,500` |

## What it does not find

The machines stand alone. They have no power, no pipes and nothing inside. A leak that needs a running factory does not show here.
