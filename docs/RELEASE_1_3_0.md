# HeapHammer 1.3.0

Type `/hh run chunks` and believe the answer. With the default flags, HeapHammer 1.3.0 passes a clean server and catches a leak, also beside a large modpack, and it names what is leaking.

| Test on a NeoForge 1.21.1 dedicated server, default flags | 1.3.0 says |
| --- | --- |
| Clean server, `/hh run chunks` | PASS, +0.03 MB per cycle |
| A mod that keeps every unloaded chunk, `/hh run chunks` | SUSPICIOUS, +5.65 MB per cycle, 851 of 851 chunks still in memory |
| A mod that keeps every dead mob, `/hh run entities` | SUSPICIOUS, +0.53 MB per cycle, 320 of 320 mobs still in memory |

## Fixed
- **Leaks that were reported as PASS.** Chunk tests ran next to the world spawn or the player, where chunks never unload, and released their tickets before the chunks had finished loading. The mob test used 9 mobs per cycle, too few to notice a mod that keeps all of them.
- **Clean servers reported as SUSPICIOUS.** Garbage was measured when the JVM ignores collection requests (`-XX:+DisableExplicitGC`, part of Aikar's flags), and memory that the server frees late was read as growth.
- **Login test on NeoForge failed beside KubeJS and other mods that send data at login**, and each refused login left about 3 MB behind without a word. Logins now work, refused ones are cleaned up and reported with their reason.
- **Login test kept every respawned test player online and in memory.**
- **Fabric: the login test and persistent mob profile did nothing in the released jar**, because they looked up Minecraft methods by names that only exist in development.
- **Mobs and block entities stood still in console runs** without players online: Minecraft stops ticking a dimension 15 seconds after the last player leaves it. A run now keeps its dimension ticking.
- **Test mobs stayed in the world after a server crash in the middle of a run**, and `/hh cleanup` failed with "An unexpected error occurred" whenever it found leftover mobs. Leftovers are now removed as soon as their chunk loads.
- A run whose every operation was refused, or a mistyped `--include-mod`, no longer gets a PASS. Malformed `--center` values are rejected.
- Bosses from other mods are left out of the mob pool through the common boss tags.
- Starting a second run no longer disturbs the one in progress.

## Added
- **Verdicts name what leaks.** Every run counts the chunks, mobs, block entities and players that should be gone, and the verdict lists the ones that pile up (`320 of 320 Zombie`).
- `--dimension=<id>` for every workload.
- Warnings in the report for refused operations and for chunks that could not unload.
- `production-boot.yml` runs every workload on a real Fabric server with the release jar.

## Changed
- Defaults: 8 cycles with 2 warm-up cycles, batch 40, `--explicit-gc=true`, `--diagnostics=retention,histogram`. The server pauses for a full collection at each checkpoint. Use `--explicit-gc=false --diagnostics=none` for the old behaviour.
- `/hh run chunks` starts at least 48 chunks away from you unless you set `--center`.

## Compatibility

Safe upgrade: saved reports, configuration and permissions keep working. Default runs now take 30 to 60 seconds and pause the server for a full garbage collection at each of their 10 checkpoints, so use a staging server or a quiet hour.
