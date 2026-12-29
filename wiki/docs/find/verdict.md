---
title: Read the verdict
description: PASS, SUSPICIOUS, INCONCLUSIVE and CLEANUP_FAILED, what each one means and what to do next.
keywords: [pass, plateau, suspicious, inconclusive, cleanup failed, slope, r squared, net delta, report, mb per cycle, levelchunk]
---

## The four verdicts

The small lines show the memory after each cycle. They are drawn as examples.

{{ stamp("PASS", 0, 1, 1, 1, 1, 1, 1, 1) }}

Memory comes back after every cycle. A clean server grows by less than 0.2 MB per cycle.

If it says **PASS (PLATEAU)**, memory grew at first and then stopped. That was a cache filling up, not a leak.

{{ stamp("SUSPICIOUS", 0, 8, 17, 25, 33, 42, 50, 58) }}

Something is leaking. HeapHammer says so for one of two reasons:

- **It counted.** Chunks, mobs, machines or players that should be gone are still there, and there are more after every cycle. The text names them, for example `851 of 851 LevelChunk`. This finds leaks that are far too small to see in the memory.
- **It measured.** Memory grew by more than 5 MB in every cycle, on a straight line.

Next: [Which mod is it?](mod.md)

{{ stamp("INCONCLUSIVE", 0, 2, 3, 5, 6, 7, 9, 10) }}

This run cannot tell. The text says why:

| It says | Do this |
|---|---|
| Slow but steady growth | Run the same test with `--batch=80`. A leak grows with the batch, a warm-up does not |
| Mostly in one jump | The server filled a cache once. Run the same command again |
| The server released ... MB during iteration ... | Memory dropped near the end. Run the same command again |
| Heap variance observed | Run it again. If it says the same, add `--iterations=20` |
| Only ... cleanup checkpoints, or Insufficient checkpoints | Too few cycles. Leave out `--iterations`, or use 5 or more |
| Not one operation of the workload succeeded | Nothing was tested. Either you stopped the run, or the warnings in the report say who refused |

It is also always INCONCLUSIVE if you switch the cleaning off with `--explicit-gc=false`.

{{ stamp("CLEANUP_FAILED", 0, 1, 1, 1, 30, 30, 30) }}

HeapHammer could not remove its own test things, so the numbers mean nothing. Type `/hh cleanup` and run the test again. If it happens again, [tell us](https://github.com/DurdeuVlad/heaphammer/issues) and add your list of mods.

## The whole report

```text
/hh report show last
```

This is the report of the leaking run on the front page:

```text
=== HeapHammer Report: hh-20261229-040510-5097 ===
Status: COMPLETED | Verdict: SUSPICIOUS
Duration: 28s | Checkpoints: 10
Slope: 3.73 MB/cycle (R² = 1.00)
Net Delta: 31.78 MB
Histogram Growth: +31.77 MB
  +7836 [J (+3.46 MB)
  +81697 java.util.concurrent.locks.ReentrantLock$NonfairSync (+2.49 MB)
  +81696 java.util.concurrent.Semaphore$NonfairSync (+2.49 MB)
  +81696 net.minecraft.util.ThreadingDetector (+2.49 MB)
  +81696 net.minecraft.world.level.chunk.PalettedContainer (+2.49 MB)
Retention Census: 0 classes at baseline -> 1 classes at final
Rationale: SUSPICIOUS: 108.9 objects per cycle stay in memory after they should be gone (R² = 1.00): 851 of 851 LevelChunk. Heap trend: +3.73 MB/cycle.
Canonical Replay: /hh run chunks --seed=42 --center=54,0 --radius=6 ...
```

| Line | What it means |
|---|---|
| Slope | How much memory stays behind per cycle |
| R² | How straight the line is. 1.00 is a perfect line, near 0 is noise. A leak is close to 1 |
| Net Delta | The difference between the start and the end |
| Histogram Growth | The five kinds of objects that grew most |
| Retention Census | In how many kinds of test objects HeapHammer counted. On its own it is not a bad sign |
| Rationale | The verdict in words. **Read this line first** |
| Canonical Replay | The full command that repeats this run |

`[B`, `[J` and `[Ljava.lang.Object;` are Java's names for plain lists of bytes, numbers and objects. They are in every report. **Look for a name that belongs to a mod.**

About 2 to 3 MB of net delta is normal in a clean run. Much of that comes in the first cycle.
