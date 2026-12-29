---
title: For mod authors
description: Somebody reported a leak in your mod. How to see it, find it and prove that it is gone.
keywords: [developer, mod author, fix, leak, weak reference, unload event, listener, static map, replay, test, ci, java]
---

## See it

Install your mod and HeapHammer on an empty server and paste the command from the report, the line "Canonical Replay". The seed is part of it, so you get the same places and the same mobs.

To test only your own mobs and machines:

```text
/hh run entities --include-mod=yourmod
/hh run blockentities --include-mod=yourmod
```

## The usual causes

| It says | Look for |
|---|---|
| `LevelChunk` stays | A map or set with chunks in it that is filled when a chunk loads and never emptied when it unloads |
| Mobs stay | A collection of entities, or of objects that hold one. Emptied on death, but not when the mob is removed or its chunk unloads |
| `ServerPlayer` stays | Something kept per player and not removed on logout. Or it still holds the old body after a respawn |
| Your machine stays | A list of machines, a network or a listener it never leaves when it is removed |

Two rules prevent most of it:

- **Keep the ID, not the thing.** A UUID, a chunk position or a block position holds nothing in memory.
- **Whatever adds must have a partner that removes,** for the unloading case too, not only for death or breaking.

Not sure who holds it? [A heap dump shows the chain](../find/mod.md#5-or-look-inside).

## Prove that it is gone

Run the same command with the old and the new version and compare the two with `/hh report diff`. That is also a good line for your changelog.

## Test it on every change

HeapHammer needs no player and works from the console. A script can start a server, send `hh run chunks`, and read the verdict from the log or from the file in `heaphammer/reports/`:

```text
[HeapHammer] chunks test completed after 28s. PASS: Retained heap stable across cycles (slope = 0.00 MB/cycle, net delta = 2.11 MB).
```

In the file, look at `detection.classification`.
