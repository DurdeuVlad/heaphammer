# Changelog

All notable changes to HeapHammer will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

---

## [Unreleased]

### Fixed
- **`--explicit-gc=true` did not affect the measured heap.** The GC was requested on a background thread after the checkpoint had already sampled the heap, so on large heaps (17 GB dev client) no collection ran during whole runs and every chunk run came out SUSPICIOUS at about +80 MB per cycle, even with no leaking mod. The checkpoint now runs the full GC first and samples after it.

---

## [1.3.1] - 2026-12-25

HeapHammer runs on Minecraft 26.1.2 and 26.3, on Fabric and NeoForge.

### Added
- **Minecraft 26.1.2 and 26.3**, Fabric and NeoForge, with the same commands and the same tests as on 1.21.1. They need Java 25, like Minecraft itself.

### Fixed
- **LuckPerms permissions did nothing on Fabric.** Only operators could use `/hh`; players with a `heaphammer.*` permission were refused. A permission that is set also decides for operators now, so an operator can be denied `/hh`.
- **Players who may use `/hh` through a permission but are not operators never saw the verdict.** It now goes to the chat of everyone who may use the command.
- **The world storage figures in a report always showed zero saved mobs**, because the scan looked in a folder that Minecraft does not use.
- **A run could start in a dimension that had already gone to sleep**, so its first mobs and block entities stood still. The dimension is now woken when the run starts.
- **A clean server could be reported as SUSPICIOUS by the login test**, because Minecraft keeps the players of one earlier moment in a spare list until it needs the list again. Objects that stay the same number and only change places are no longer called a leak.


## [1.3.0] - 2026-12-22

Runs with the default flags can now be trusted, on a clean server and beside a large modpack.

### Fixed
- **Leaks that were reported as PASS.** Chunk tests ran next to the world spawn or the player, where chunks never unload, and released their tickets before the chunks had finished loading. The mob test used 9 mobs per cycle, too few to notice a mod that keeps all of them.
- **Clean servers reported as SUSPICIOUS.** Garbage was measured when the JVM ignores collection requests (`-XX:+DisableExplicitGC`, part of Aikar's flags), and memory that the server frees late was read as growth.
- **Login test on NeoForge failed beside KubeJS and other mods that send data at login**, and each refused login left about 3 MB behind without a word. Logins now work, refused ones are cleaned up and reported with their reason.
- **The login test disconnected every real player who was online.** Test players had names of 20 characters where Minecraft allows 16, so the player list could not be sent.
- **Login test kept every respawned test player online and in memory.**
- **Fabric: the login test and persistent mob profile did nothing in the released jar**, because they looked up Minecraft methods by names that only exist in development.
- **Mobs and block entities stood still in console runs** without players online: Minecraft stops ticking a dimension 15 seconds after the last player leaves it. A run now keeps its dimension ticking.
- **Test mobs stayed in the world after a server crash in the middle of a run**, and `/hh cleanup` failed with "An unexpected error occurred" whenever it found leftover mobs. Leftovers are now removed as soon as their chunk loads.
- A run whose every operation was refused, or a mistyped `--include-mod`, no longer gets a PASS. Malformed `--center` values are rejected.
- **Chunk and login tests measured while released chunks were still queued for unloading**, which looked like growth on a busy or freshly started server. A cycle is now measured once the chunks are gone.
- Test blocks under trees were refused because leaves were in the way.
- **Forge 1.16.5 never started**: the jar was Java 17 bytecode and Forge 1.16.5 runs on Java 8. Both 1.16.5 jars are Java 8 bytecode now.
- **`/hh run entities` crashed Fabric 1.16.5 servers** with `NoSuchMethodError`: it called a method that only the client has.
- **Forge 1.12.2 and 1.7.10 only started when another mod brought slf4j**, and their mob, block and login tests changed nothing in the world. They start alone and do real work now. Logging uses log4j, which every Minecraft version ships.
- **LuckPerms on Forge refused every test login**, and on NeoForge did not know the test players, because the login step in which it loads a player was skipped.
- When another mod refuses a test login, the log shows its stack trace once.
- One jump in memory on a freshly started server is INCONCLUSIVE, not SUSPICIOUS.
- Bosses from other mods are left out of the mob pool through the common boss tags.
- Starting a second run no longer disturbs the one in progress.

### Added
- **The verdict comes to you.** When a run ends, its result and warnings appear in the console and in the chat of every operator. Until now only a file name was logged.
- **Verdicts name what leaks.** Every run counts the chunks, mobs, block entities and players that should be gone, and the verdict lists the ones that pile up (`320 of 320 Zombie`).
- `--dimension=<id>` for every workload.
- Warnings in the report for refused operations and for chunks that could not unload.
- `production-boot.yml` runs every workload on a real server with the release jar; `forge-boot.yml` does the same for Forge on 1.16.5, 1.12.2 and 1.7.10.

### Changed
- Defaults: 8 cycles with 2 warm-up cycles, batch 40, `--explicit-gc=true`, `--diagnostics=retention,histogram`. The server pauses for a full collection at each checkpoint. Use `--explicit-gc=false --diagnostics=none` for the old behaviour.
- `/hh run chunks` starts at least 48 chunks away from you unless you set `--center`.

---

## [1.2.4] - 2026-12-21

### Fixed
- **`--explicit-gc=true` did not affect the measured heap.** The GC was requested on a background thread after the checkpoint had already sampled the heap, so on large heaps (17 GB dev client) no collection ran during whole runs and every chunk run came out SUSPICIOUS at about +80 MB per cycle, even with no leaking mod. The checkpoint now runs the full GC first and samples after it.

---

## [1.2.3] - 2026-12-21

### Fixed
- **Fabric 1.16.5, 1.18.2 and 1.20.1 crashed at startup on Java 17** (`Error parsing or using Mixin config heaphammer.mixins.json`) in 1.2.2 and earlier: both mixin configs requested `JAVA_21` while the jars target Java 17 (`java_version=17`). They now request `JAVA_17`, and `production-boot.yml` on those branches boots the release jar on Java 17 and 21 (#177, #178, #179). Found by the Diagnostics Pack CI.

---

## [1.2.2] - 2026-12-21

### Fixed
- **Fabric 1.16.5 crashed on startup** with `NoClassDefFoundError: org/slf4j/LoggerFactory` since 1.0.0: Minecraft 1.16.5 ships no slf4j. The 1.16.5 jar now bundles slf4j-api 1.7.36 and log4j-slf4j-impl 2.8.1 (jar-in-jar), and `ver/1.16.5` gained a production boot CI job (#169).

Seven bugs found while capturing the CurseForge gallery on a Fabric 1.21.1 client with HeapHammer 1.2.1:
- **Runs stuck in CLEANING_UP**: the entity, block entity and chunk executors re-armed the hold after every REMOVE/RELEASE, so one iteration took `batch x hold` ticks instead of `hold`. The hold now runs once per iteration.
- **Entities and block entities always at y=64**: they floated above superflat worlds and were buried in terrain elsewhere. Plans now carry a surface sentinel that the executor resolves to the `MOTION_BLOCKING_NO_LEAVES` heightmap at run time (`PlatformAdapter#getSurfaceY`). Plans saved by older versions keep their explicit y.
- **`--center` and `--radius` ignored** by `entities`, `blockentities` and `players`: the commands overwrote them with the player position. Both flags are now honored in block coordinates; without `--radius`, entities default to 24 blocks as before.
- **Entity pool sampled the whole registry** (arrows, items, boats, lightning, primed TNT, the ender dragon). It now holds only summonable mobs with a spawn egg, and the planner never picks `minecraft:ender_dragon` or `minecraft:wither`. This removes a source of false SUSPICIOUS verdicts on clean servers.
- **`/hh stop` left block entities behind and `/hh cleanup` removed 0**: gravity blocks (suspicious sand/gravel) fell away from their tracked position and unsupported blocks popped off. Placement now skips `Fallable` blocks and blocks that cannot survive at the position, never overwrites a non-replaceable block, and removal only clears a position that still holds the block HeapHammer placed.
- **`/hh help` was incomplete**: it now lists every registered command, including `report diff`, `diagnostics histogram`, `config show` and `blockentities`. A unit test fails if a new top-level command is missing from help.
- **Rationale printed `+-436.50 MB`** for negative deltas. Signs are now formatted once (`%+.2f`).

Found while re-checking those fixes in game:
- **Slimes, magma cubes and tadpoles left entities behind**: other pool mobs killed slimes during the hold and the split children were never tracked, and tadpoles dry out on land. These types are no longer sampled. Water-only mobs (spawn placement `IN_WATER`: fish, squid, dolphins, guardians) are left out too, since they suffocated on land and their drops were untracked.
- **Verdicts flipped between identical runs**: a run with a +96 MB/cycle slope was reported as a stable PASS because its final heap was below the baseline, and three cleanup checkpoints were enough for SUSPICIOUS. PASS now requires a flat slope, and a growth verdict needs at least 4 cleanup checkpoints (otherwise INCONCLUSIVE with a hint to run more iterations).

---

## [1.1.1] - 2026-09-30

### Distribution & Platform Presentation
- **Scoping to Canonical LTS Targets**: Active production distribution across CurseForge, Modrinth, and GitHub is now strictly scoped to the 6 major Minecraft LTS lines (`1.21.1`, `1.20.1`, `1.18.2`, `1.16.5`, `1.12.2`, `1.7.10`), eliminating multi-version clutter and notification fatigue.
- **Deterministic 2-Phase Deployment**: Overhauled `.github/workflows/release.yml` with a two-phase publishing architecture. Phase 1 uploads secondary LTS targets and loaders in parallel; Phase 2 uploads modern `1.21.1 Fabric` sequentially with a settling buffer, ensuring the CurseForge main overview "Download" button serves the modern standard.
- **Bracketed High-Visibility Display Names**: Standardized platform display names as `[<Loader> <MC>] HeapHammer <ModVer>` (e.g. `[Fabric 1.21.1] HeapHammer 1.1.1`), preventing critical loader/version information from truncating in launcher cards and mobile views.
- **One Active Release Per Version Policy**: Established standard in `docs/PUBLICATION.md` that each supported Minecraft version maintains strictly one active mod release on CurseForge and Modrinth, archiving past versions.

### Fixes & Build Hygiene
- **Platform Adapter Version Fallbacks**: Synchronized fallback version strings and fingerprint captures to `1.1.1` across `FabricPlatformAdapter`, `ForgePlatformAdapter`, and `NeoForgePlatformAdapter`.
- **Stale Binary Purging**: Updated `tools/publish-release.ps1` to automatically purge stale binaries from `dist/production/` before staging.

---

## [1.1.0] - 2026-09-28

### Added
- **Player-Session Diagnostic Fixture**: Added synthetic leak testing fixture for test-player login/logout, respawn, teleport, and dimension-change actions (`testmod-leak-playersession`).
- **Persistent-Entity Diagnostic Fixture**: Added synthetic entity persistence and retention testmod (`testmod-leak-persistententity`).
- **Advanced Diagnostic Diagnostics**: Added off-thread diagnostic census options (`--diagnostics=histogram,retention,world-store,event-metrics`).
- **Run Comparison Surface**: Added `/hh compare <run-a> <run-b>` to evaluate retention deltas, R², histogram growth, and event counters across runs.

---

## [1.0.2] - 2026-09-27

### Fixed
- **Forge Chunk Ticket Lifecycle**: Fixed unforce ticket handling on emergency abort during settling phase.
- **Protocol Key Resolution**: Fixed historical protocol attribute keys on legacy Forge loaders.

---

## [1.0.1] - 2026-09-26

### Fixed
- **Nested Loader Packaging**: Standardized independent Gradle wrappers for nested loader projects.
- **OLS Regression Stability**: Handled edge-case flatlines in ordinary least squares slope calculation.

---

## [1.0.0] - 2026-09-25

### Added
- Initial public release of HeapHammer: deterministic server workload and retained-memory regression framework for modded Minecraft across 14 supported Minecraft versions.
- Hexagonal architecture (Ports & Adapters) isolating pure-Java domain from Minecraft internals.
- Dedicated chunk ticket manager and tick-budgeted workload scheduler.
- Ordinary Least Squares (OLS) regression slope and plateau detection engine.
