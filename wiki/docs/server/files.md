---
title: Reports and other files
description: What HeapHammer writes, where it is and what you can delete.
keywords: [file, folder, report, json, heapdump, hprof, jfr, delete, disk space, plans, share, log]
---

Everything is in the folder of the server:

| Path | What it is |
|---|---|
| `config/heaphammer.json` | [The limits](limits.md) |
| `heaphammer/reports/` | One file per run, 30 to 300 KB |
| `heaphammer/reports/heapdumps/` | Memory files from `/hh diagnostics heapdump`. **Each is as big as the memory in use** |
| `heaphammer/reports/jfr/` | Recordings from `/hh diagnostics jfr dump` |
| `heaphammer/plans/` | The steps of each run, for `/hh replay` |
| `heaphammer/active_run_journal.json` | Only there during a run, or after a crash. Leave it alone: it is the list of what to remove |

You can delete reports, plans, dumps and recordings whenever no test is running. Without its file a run can no longer be shown, compared or repeated.

## Keep a run

Copy its file from `heaphammer/reports/` to a safe place. Put it back into the folder, on any server, and `/hh report show` and `/hh report diff` read it. So you can compare your live server with your test server.

## Before you share one

A report holds your list of mods, the versions of Java and the loader, and **the seed of your world**. A heap dump holds everything the server had in memory. See [Tell the author of the mod](../find/author.md#before-you-attach-files).
