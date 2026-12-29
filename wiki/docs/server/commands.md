---
title: All commands
description: Everything you can type after /hh.
keywords: [command, list, hh, doctor, status, stop, cleanup, report, replay, rerun, plan, diagnostics, jfr, heapdump, checkpoint, fixture]
---

In the server console you leave out the `/`. Where it says "run", put the name of a run such as `hh-20261229-035708-7212`, or `last` for the newest.

## Test

| Command | What it does |
|---|---|
| `/hh run chunks` | [Load and unload chunks](../tests/chunks.md) |
| `/hh run entities` | [Spawn and remove mobs](../tests/entities.md) |
| `/hh run blockentities` | [Place and remove machines and chests](../tests/blockentities.md) |
| `/hh run players` | [Log test players in and out](../tests/players.md) |
| `/hh status` | How far the run is |
| `/hh stop` | End it now and remove everything. `/hh abort` and `/hh cancel` do the same |
| `/hh cleanup` | Look for leftovers of a test in all dimensions |

Every test takes [flags](flags.md).

## Results

| Command | What it does |
|---|---|
| `/hh report show last` | [The whole report](../find/verdict.md#the-whole-report) |
| `/hh report list` | The last ten runs |
| `/hh report diff <run> <run>` | [Compare two runs](../find/mod.md#4-prove-it). `/hh compare` is the same |

## Do it again

| Command | What it does |
|---|---|
| `/hh rerun <run>` | The same test with the same flags. **Use this after you changed your mods** |
| `/hh replay <run>` | The very same steps, one by one |
| `/hh plan chunks` | Work a test out and save it, without running it |

The difference: `rerun` works the steps out again, so mobs of a new mod take part. `replay` repeats the old list.

## Look inside

| Command | What it does |
|---|---|
| `/hh diagnostics histogram` | The ten kinds of objects that use most memory now |
| `/hh diagnostics heapdump` | Write the whole memory into a file. The server stops while it writes. [Keep it private](../find/mod.md#5-or-look-inside) |
| `/hh diagnostics jfr start` | Start a recording with Java's Flight Recorder |
| `/hh diagnostics jfr dump` | Write that recording into a file |
| `/hh diagnostics jfr stop` | End the recording. Dump first, or it is lost |
| `/hh checkpoint` | Measure the memory once |
| `/hh checkpoint --diagnostics` | The same, with the five largest kinds of objects |

## About your server

| Command | What it does |
|---|---|
| `/hh doctor` | Loaded chunks, and whether a test left something loaded |
| `/hh metrics` | Memory in use and loaded chunks |
| `/hh capabilities` | What this version of HeapHammer can do |
| `/hh inspect mods` | How many mods are installed, and a short code for the whole list |
| `/hh config show` | [The limits](limits.md) that count now |
| `/hh config reload` | Read the file with the limits again |
| `/hh version`, `/hh help` | What they say |
| `/hh scenario list`, `/hh scenario describe chunks` | A short text about each test |

## See a leak on purpose

```text
/hh fixture LEAK 10
/hh run chunks
/hh fixture reset
```

HeapHammer then loses 10 MB per cycle itself. The verdict must be SUSPICIOUS. Good for trying it out, and for being sure that the test works on your server. **Do not forget the last line.**
