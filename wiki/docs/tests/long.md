---
title: Long runs
description: Repeat a test for hours, for leaks too small to show in half a minute.
keywords: [soak, duration, interval, overnight, long test, hours, slow leak, iterations]
---

## First: more, not longer

A leak grows with the work. Before you let something run all night, do more in the same time:

```text
/hh run chunks --batch=100 --iterations=20
```

## Then: all night

`--duration` says how long, `--interval` how often a new round starts:

```text
/hh run chunks --iterations=2 --duration=8h --interval=5m
```

This runs two cycles every five minutes for eight hours, and gives one verdict at the end. Times take `s`, `m`, `h` or `d`.

- **Leave `--iterations=2` in.** With 1 the run ends INCONCLUSIVE, because the first cycle never counts. With the usual 8 each round takes much longer.
- `/hh status` shows that it is running. `/hh stop` ends it at once.
- The verdict comes to the console and to every operator who is online. If you were not there: `/hh report show last`.

## What to look for

Over a long run the straight line matters more than the size. An `R²` close to 1.00 with a slope that is not zero means that something grows all the time, however slowly.

HeapHammer calls growth SUSPICIOUS above 5 MB per cycle, or when it counts things that should be gone. Between 0.5 and 5 MB on a straight line it says INCONCLUSIVE and asks for a larger batch. Do that before you worry.
