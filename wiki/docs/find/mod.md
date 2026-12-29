---
title: Which mod is it?
description: From SUSPICIOUS to the name of one mod, without testing 200 mods one at a time.
keywords: [find mod, culprit, bisect, half, binary search, which mod, diff, compare, histogram, include-mod, remove mods, heap dump, mat]
---

HeapHammer says **what** stays in memory. **Who** keeps it is a search, and these are the ways, fastest first. Work on [a copy of your server](first.md#1-make-a-copy-of-your-server).

## 1. Look for a name in the report

```text
/hh report show last
```

Read the five lines under "Histogram Growth". A line such as `+320 com.example.coolmaps.ChunkInfo` names the mod outright: the part after `com.` is almost always the author or the mod. Only Java and Minecraft names? Go on.

## 2. Ask one mod at a time

For mobs and machines you can test the things of a single mod, without taking anything out:

```text
/hh run entities --include-mod=alexsmobs
/hh run blockentities --include-mod=create
```

Use the mod's ID, as in its item names: `create` in `create:cogwheel`. Several IDs are separated by commas. `--exclude-mod=` does the opposite.

This tells you **whose mobs** leak. The mod that keeps them can still be another one, for example one that shows damage numbers over every mob.

## 3. Take out half of the mods

This always works, and it is quicker than it sounds: 200 mods take about 8 rounds.

{{ picture("halving", "Half of the mods go into chests. Does it still leak?", "A wall of twenty different blocks beside an empty half, with four full chests in front") }}

1. Note the run that said SUSPICIOUS. `/hh report list` shows the names of the last ten.
2. Stop the copy. Move half of the mods into another folder.
3. Start it with **a new world**, and run the same test twice. The second result counts.
4. Still SUSPICIOUS? The mod is in the half that is left. PASS? It is in the half you took out, so swap them.
5. Halve again until one mod remains.

If the server does not start, a mod is missing its library. Put the library back: it belongs to both halves.

**Both halves pass, but together they leak?** Then it takes two mods. Keep one half complete and halve only the other. This finds the first of the two. Then keep that one and halve the rest.

## 4. Prove it

Run the test once without the mod and once with it, then compare the two. This is the run from the front page, and it is all the proof an author needs:

```text
/hh report diff hh-20261229-035708-7212 hh-20261229-040510-5097
```

```text
--- Report Diff (hh-20261229-035708-7212 vs hh-20261229-040510-5097) ---
Environment: MISMATCH (Mod count 3 vs 4)
Initial Heap: 163.53 MB -> 149.62 MB
Final Heap:   165.64 MB -> 181.40 MB
Net Delta:    +2.11 MB vs +31.78 MB (Diff: +29.67 MB)
Retained Slope: +0.00 MB/cyc vs +3.73 MB/cyc (Diff: +3.73 MB/cyc)
R²: 0.073 vs 0.997 (Diff: +0.924)
Classification: PASS -> SUSPICIOUS (CHANGED)
```

"MISMATCH" is right here: one mod more is exactly the change you wanted to test.

## 5. Or look inside

If you know Java tools, write the memory into a file while the leak is there:

```text
/hh diagnostics heapdump
```

The file lands in `heaphammer/reports/heapdumps/`. Open it with [Eclipse Memory Analyzer](https://eclipse.dev/mat/), search for the class from the verdict, such as `LevelChunk`, and choose "Path to GC Roots, exclude weak references". The list ends at the field that holds on, with the name of its mod.

!!! warning "Keep that file to yourself"
    A heap dump holds everything the server had in memory. That can include chat, addresses of players and passwords from config files.

Found it? [Tell the author of the mod](author.md).
