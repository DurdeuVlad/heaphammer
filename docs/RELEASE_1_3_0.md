# HeapHammer 1.3.0

Type `/hh run chunks` and believe the answer. With the default flags, HeapHammer 1.3.0 passes a clean server and catches a leak, also beside a large modpack, and it names what is leaking.

| Test on a NeoForge 1.21.1 dedicated server, default flags | 1.3.0 says |
| --- | --- |
| Clean server, `/hh run chunks` | PASS, +0.03 MB per cycle |
| A mod that keeps every unloaded chunk, `/hh run chunks` | SUSPICIOUS, +5.65 MB per cycle, 851 of 851 chunks still in memory |
| A mod that keeps every dead mob, `/hh run entities` | SUSPICIOUS, +0.53 MB per cycle, 320 of 320 mobs still in memory |

## Older Minecraft versions, please update

Up to 1.2.4 several of the older jars did not work on a real server. Now all ten jars start on a dedicated server with no other mod installed and do real work.

| Version | Up to 1.2.4 | 1.3.0 |
| --- | --- | --- |
| Forge 1.16.5 | Did not start: the jar was built for Java 17, Forge 1.16.5 runs on Java 8 | Runs on Java 8, every test works |
| Fabric 1.16.5 | Needed Java 17, and `/hh run entities` crashed the server | Runs on Java 8 and newer, every test works |
| Forge 1.12.2 and 1.7.10 | Only started when another mod brought slf4j, and the mob, block and login tests changed nothing in the world | Starts alone, and spawns real mobs, places real blocks and logs in real test players |
| Forge and Fabric 1.18.2 and 1.20.1 | The login test and other parts looked up names that do not exist in released jars | Every test works |

## Fixed
- **The login test disconnected every real player who was online.** Test players had names of 20 characters where Minecraft allows 16, so the player list could not be sent.
- **Leaks that were reported as PASS.** Chunk tests ran next to the world spawn or the player, where chunks never unload, and released their tickets before the chunks had finished loading. The mob test used 9 mobs per cycle, too few to notice a mod that keeps all of them.
- **Clean servers reported as SUSPICIOUS.** Garbage was measured when the JVM ignores collection requests (`-XX:+DisableExplicitGC`, part of Aikar's flags), and memory that the server frees late was read as growth.
- **Login test on NeoForge failed beside KubeJS and other mods that send data at login**, and each refused login left about 3 MB behind without a word. Logins now work, refused ones are cleaned up and reported with their reason.
- **LuckPerms on Forge refused every test login**, and on NeoForge did not know the test players, because HeapHammer skipped the step in which it loads a player. Test logins now go through that step like real ones.
- When another mod refuses a test login, the log shows which one.
- **Clean, freshly started servers reported as SUSPICIOUS** because Minecraft filled a cache once. One jump is no longer called a leak: the verdict is INCONCLUSIVE and asks you to run the test again.
- **Chunk and login tests measured while released chunks were still queued for unloading**, which looked like growth on a busy server. A cycle is now measured once the chunks are gone.
- Test blocks under trees were refused because leaves were in the way.
- **Login test kept every respawned test player online and in memory.**
- **Fabric: the login test and persistent mob profile did nothing in the released jar**, because they looked up Minecraft methods by names that only exist in development.
- **Mobs and block entities stood still in console runs** without players online: Minecraft stops ticking a dimension 15 seconds after the last player leaves it. A run now keeps its dimension ticking.
- **Test mobs stayed in the world after a server crash in the middle of a run**, and `/hh cleanup` failed with "An unexpected error occurred" whenever it found leftover mobs. Leftovers are now removed as soon as their chunk loads.
- A run whose every operation was refused, or a mistyped `--include-mod`, no longer gets a PASS. Malformed `--center` values are rejected.
- Bosses from other mods are left out of the mob pool through the common boss tags.
- Starting a second run no longer disturbs the one in progress.

## Added
- **The verdict comes to you.** When a run ends, its result and warnings appear in the console and in the chat of every operator. Until now only a file name was logged.
- **Verdicts name what leaks.** Every run counts the chunks, mobs, block entities and players that should be gone, and the verdict lists the ones that pile up (`320 of 320 Zombie`).
- `--dimension=<id>` for every workload.
- Warnings in the report for refused operations and for chunks that could not unload.
- `production-boot.yml` runs every workload on a real server with the release jar, on every supported version.

## Changed
- Defaults: 8 cycles with 2 warm-up cycles, batch 40, `--explicit-gc=true`, `--diagnostics=retention,histogram`. The server pauses for a full collection at each checkpoint. Use `--explicit-gc=false --diagnostics=none` for the old behaviour.
- `/hh run chunks` starts at least 48 chunks away from you unless you set `--center`.

## Compatibility

Safe upgrade: saved reports, configuration and permissions keep working. Default runs now take 30 to 60 seconds and pause the server for a full garbage collection at each of their 10 checkpoints, so use a staging server or a quiet hour.

## Tested with

Every jar ran all tests on a real dedicated server. Beside other mods: 198 mods on NeoForge 1.21.1 with a real player online, 113 mods on Forge 1.20.1, 24 mods on Forge 1.12.2 and 11 mods on Forge 1.7.10. On the 1.12.2 and 1.7.10 packs the login test found a real leak in one of the installed mods: it kept every player who respawned. Without that mod the leak is gone.
