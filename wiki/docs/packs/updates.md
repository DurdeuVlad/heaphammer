---
title: Test every update
description: A routine for modpack makers that takes a few minutes and keeps leaks out of the release.
keywords: [modpack, update, release, regression, baseline, rerun, routine, checklist, curseforge pack]
---

A leak in your pack shows up three days after the release, on somebody else's server. This finds most of them before.

## Once

1. Set up a server with your pack and a new world.
2. Run all four tests twice, and keep the second results:

    ```text
    /hh run chunks
    /hh run entities
    /hh run blockentities
    /hh run players
    ```

3. `/hh report list` shows their names. Write them down: this is your baseline.

One of them is SUSPICIOUS already? Good that you looked. [Find that mod](../find/mod.md) first.

## Before every release

1. Update the pack on that server. Keep the folder `heaphammer`.
2. Repeat each test with the name of your baseline:

    ```text
    /hh rerun hh-20261229-035708-7212
    ```

    Has the server just started? Do it twice.

3. Compare:

    ```text
    /hh report diff hh-20261229-035708-7212 last
    ```

The last line should say `PASS -> PASS`. If it says `PASS -> SUSPICIOUS (CHANGED)`, the leak came with this update, and you only have to look at the mods you changed.

`Environment: MISMATCH` is normal here, because the number of mods changed.

## Put it into your pack?

You may: the license is LGPL-3.0. But a finished pack does not need it. HeapHammer is a tool for your workbench, and the owners who want it can add the file themselves.
