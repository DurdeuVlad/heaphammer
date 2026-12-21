# HeapHammer 1.2.4

HeapHammer 1.2.4 makes `--explicit-gc=true` actually collect garbage before each measurement, so clean runs stop showing up as leaks.

## Fixes

- **`--explicit-gc=true` did not affect the measured heap.** Each checkpoint sampled the heap first and only asked the JVM for a GC afterwards, on a background thread. On large heaps no collection ran during a whole run, so uncollected garbage looked like steady growth: chunk runs came out SUSPICIOUS at about +80 MB per cycle even with no leaking mod installed. The checkpoint now runs the full GC first and samples the heap after it. In a test with the same command, a clean run now reports +0.13 MB per cycle (PASS) and a run with a leaking test mod +13.35 MB per cycle (SUSPICIOUS).

## Compatibility

Safe upgrade on every supported target. Runs without `--explicit-gc` measure exactly as before. Runs with it now pause the server for one full GC at each checkpoint, as the flag always described; use it on test or staging servers.
