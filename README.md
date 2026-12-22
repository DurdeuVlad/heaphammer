<p align="center">
  <img src="assets/heaphammer_banner.png" alt="HeapHammer Banner" width="100%">
</p>

<div align="center">

<img src="assets/heaphammer_logo.png" alt="HeapHammer Logo" width="120">

# HeapHammer

**Deterministic Minecraft server stress testing and retained-memory regression detection.**

[![Release](https://img.shields.io/badge/release-v1.3.0-orange.svg?style=flat-square)](https://github.com/DurdeuVlad/heaphammer/releases)
[![CurseForge](https://img.shields.io/badge/CurseForge-HeapHammer-F16436?style=flat-square&logo=curseforge&logoColor=white)](https://www.curseforge.com/minecraft/mc-mods/heaphammer)
[![CurseForge Downloads](https://img.shields.io/curseforge/dt/1687734?style=flat-square&logo=curseforge&logoColor=white&color=F16436&label=downloads)](https://www.curseforge.com/minecraft/mc-mods/heaphammer)
[![CI](https://github.com/DurdeuVlad/heaphammer/actions/workflows/ci.yml/badge.svg)](https://github.com/DurdeuVlad/heaphammer/actions/workflows/ci.yml)
[![Minecraft](https://img.shields.io/badge/minecraft-1.7.10_--_1.21.4-brightgreen.svg?style=flat-square)](docs/MULTI_VERSION_ARCHITECTURE.md)
[![Loaders](https://img.shields.io/badge/loaders-Fabric_%7C_Forge-blue.svg?style=flat-square)](docs/MULTI_VERSION_ARCHITECTURE.md)
[![License](https://img.shields.io/badge/license-LGPL--3.0-blueviolet.svg?style=flat-square)](LICENSE)
[![Side](https://img.shields.io/badge/side-server--only-informational.svg?style=flat-square)](#quickstart)

<p align="center">
  <a href="#why-heaphammer"><b>Why HeapHammer?</b></a> •
  <a href="#simulated-workloads"><b>Workloads</b></a> •
  <a href="#does-it-work-with-any-mod"><b>Mod Support</b></a> •
  <a href="#how-it-works"><b>How It Works</b></a> •
  <a href="#built-for-staging-safe-on-production"><b>Safety</b></a> •
  <a href="#quickstart"><b>Quickstart</b></a> •
  <a href="#empirical-proof"><b>Proof</b></a> •
  <a href="#commands"><b>Commands</b></a> •
  <a href="docs/README.md"><b>Docs</b></a>
</p>

</div>

---

## Why HeapHammer?

In modpacks with 100+ mods, memory leaks rarely show up on idle servers. They take **24 to 48 hours of chaotic player traffic**—players exploring terrain on Elytras, automated mob farms running, machines cycling—before the JVM runs out of heap and crashes:

```text
[Server thread/ERROR] java.lang.OutOfMemoryError: Java heap space
```

Traditional profilers (like Spark or JFR) show what is occupying memory **right now**, but they cannot tell you **which workload caused it** or **whether the memory will ever be reclaimed**.

**HeapHammer is designed to compress long-running player-like workloads into a short, repeatable test.**
It injects native Minecraft chunk tickets, entity spawns, and block entity cycles under a strict tick budget, forces cleanup, and uses statistical regression to prove whether memory resets or keeps climbing.

> [!NOTE]
> **Profilers (Spark, JFR)**: *"What object types are in the heap right now?"* (Instantaneous state)  
> **HeapHammer**: *"What exact workload breaks this server, which mod retains the references, and can I replay it?"* (Behavioral regression detector)

---

## Simulated Workloads

Rather than running generic stress loops, HeapHammer exercises real Minecraft mechanics that trigger real-world mod collisions:

### 1. 🗺️ Elytra Flight & World Churn (`/hh run chunks`)
- **The Reality**: A player flies at 40 blocks/second on an Elytra, loading 300+ chunks in a minute.
- **What HeapHammer Does**: Acquires native `TicketType<ChunkPos>` tickets across configurable geometric patterns (`SPIRAL`, `RING`, `RANDOM_WALK`, `GRID_SWEEP`), holds them to let world-gen and tile entities initialize, and cleanly releases them.
- **What It Catches**: Minimap mods (Dynmap, JourneyMap), land claim mods (FTB Chunks), and chunk-tracking listeners that retain references to `LevelChunk` or `ServerLevel` after chunks unload.

### 2. 👾 Mob Farm Swarms & Despawn Waves (`/hh run entities`)
- **The Reality**: Mob farms spawn dozens of mobs every minute; players sweep them with looting swords or let them despawn.
- **What HeapHammer Does**: Spawns deterministic batches of entities, exercises their navigation and AI goal selectors for a configured lifetime, and executes clean removal (`Entity.discard()`).
- **What It Catches**: Damage indicators, combat loggers, and entity tracking mods that hook `ServerEntityEvents.ENTITY_LOAD` but fail to clean up dead entity UUIDs or live `Entity` instances.

### 3. ⚙️ Industrial Automation & Block Entity Churn (`/hh run blockentities`)
- **The Reality**: Tech mods place conduits, storage drawers, quarries, and processing machines that are constantly placed, rotated, and broken.
- **What HeapHammer Does**: Places test grids of block entities, triggers tick updates and inventory access, then removes the blocks.
- **What It Catches**: Machines whose tile entities fail to unregister from the world tick queue on `BlockEntity.setRemoved()`, leaving container inventories and redstone listeners pinned in memory.

### 4. 🔌 Cross-Mod Collision Isolation (`/hh adapters`)
- **The Reality**: Mod A works fine alone. Mod B works fine alone. Installed together, Mod A registers a listener onto Mod B's custom event bus on every dimension change and never unsubscribes.
- **What HeapHammer Does**: Executes dedicated workload adapters registered via entrypoints and compares differential retention slopes (`/hh report diff`).

---

## Does It Work With Any Mod?

HeapHammer is designed to exercise native Minecraft server behavior without requiring a mod-specific adapter for the common workload paths. Coverage still depends on the Minecraft version, loader, server configuration, and the behavior a mod exposes to those workloads.

Because HeapHammer stresses the **native Minecraft server engine** and queries the **JVM runtime directly**, a workload can exercise interactions across the running server environment; coverage and detection still depend on the mod, loader, version, and scenario selected:

| Mod Category | Examples | Automatic Behavior | What HeapHammer Catches |
|---|---|---|---|
| 🗺️ **World-Gen & Biomes** | Terralith, BYG, Biomes O' Plenty | **Native workload path** | Chunk loading exercises native feature generation, population, and lighting passes. |
| 📍 **Maps & Claims** | Dynmap, JourneyMap, FTB Chunks | **Native workload path** | Exercises whether listeners evict terrain-related state when chunks unload. |
| 👾 **Custom Mobs & Bosses** | Alex's Mobs, Lycanites, Cataclysm | **Native workload path** | Spawns, ticks, and removes configured entities for lifecycle testing. |
| ⚙️ **Machines & Tech** | Create, Mekanism, Applied Energistics 2 | **Native workload path** | Places and removes configured block-entity workloads for cleanup testing. |
| 📦 **Full Modpacks** | ATM, Better MC, custom packs | **Scenario-dependent** | Differential reports can help compare memory behavior across controlled modpack changes. |

> [!TIP]
> **What about the `/hh adapters` command?**  
> For 99% of mods, zero adapters are needed. The **Workload Adapter SPI** is an *optional* extension point for mod authors who want to write specialized stress scenarios for proprietary, non-standard systems (such as off-thread simulations or custom dimension networks).

---

## How It Works

```text
1. PLAN (Seed)          2. EXECUTE (Tick Budget)    3. SETTLE (Eviction)      4. VERDICT (Slope)
Deterministic seed  ──> Max 10 ops/tick         ──> Drop tickets, wait    ──> Measure post-settle
enables replay          bounded work per tick      for native chunk unload   Ordinary Least Squares
```

1. **Deterministic Planning**: Every workload is generated from a fixed seed. When a leak is discovered, the exact coordinate sequence can be replayed across server restarts.
2. **Strict Tick Budgeting**: Operations run incrementally during server tick ends (`maxOperationsPerTick=10`, `maxMsPerTick=15`) so operators can bound the workload's impact and observe server health.
3. **Native Eviction & Settle**: After each batch, HeapHammer drops all tickets and allows vanilla `ServerChunkCache` to evict chunks naturally over configurable settle ticks.
4. **Statistical OLS Regression vs. GC Noise**: Rather than guessing from volatile instantaneous heap spikes ($\Delta\text{Heap}$), HeapHammer measures the slope ($y = mx + b$) and goodness of fit ($R^2$) across post-settle checkpoints.

---

## Built for Staging. Safe on Production.

HeapHammer is **designed primarily for staging and development servers** to validate modpacks before publishing updates. However, it is built with strict **zero-destruction safety invariants** so server admins can run diagnostics on live worlds:

- 🛡️ **Zero Chunk Corruption**: Uses dedicated test tickets (`TicketType heaphammer`) and is designed to avoid player chunks, world spawn, and player builds; verify behavior against the target version and configuration.
- ⏱️ **Watchdog Protection**: Operations are tick-budgeted (max 15 ms/tick) to reduce impact; monitor the target server and workload when running diagnostics.
- 🧹 **Clean Abort**: Running `/hh stop` or `/hh cleanup` invokes the cleanup path for test tickets and entities; verify the result after aborting a run in the target environment.

---

## Quickstart

HeapHammer is intended to run server-side; connecting players do not need the mod installed for the server diagnostics path.

### 1. Install
Download the compiled JAR from [CurseForge](https://www.curseforge.com/minecraft/mc-mods/heaphammer) or [GitHub Releases](https://github.com/DurdeuVlad/heaphammer/releases) and place it into your server's `mods/` directory:
```bash
cp heaphammer-*.jar /path/to/server/mods/
```

### 2. Run Stress Test
Run from server console (or in-game with OP Level 2):
```text
# 1. Verify server health and chunk status
/hh doctor

# 2. Run the chunk test. The defaults give a verdict you can trust: 8 cycles, the first 2
#    ignored as warm-up, 40 chunks each, a full GC before every measurement
/hh run chunks

# 3. View the verdict and slope
/hh report show last
```

### 3. Read the Output
HeapHammer prints a short report. This one comes from a test mod that keeps every unloaded chunk:

```text
=== HeapHammer Report: hh-20261221-235240-4912 ===
Status: COMPLETED | Verdict: SUSPICIOUS
Duration: 32s | Checkpoints: 10
Slope: 5.65 MB/cycle (R² = 1.00)
Net Delta: 47.60 MB
Rationale: SUSPICIOUS: 108.9 objects per cycle stay in memory after they should be gone (R² = 1.00): 851 of 851 LevelChunk. Heap trend: +5.65 MB/cycle.
```

### 4. Verdicts Explained
- **`PASS`**: Retained memory stays flat from cycle to cycle. A clean server measures under 0.2 MB per cycle.
- **`PASS (PLATEAU)`**: Initial cache warming that leveled off safely across subsequent cycles.
- **`SUSPICIOUS`**: Memory grew in every cycle, by more than 5 MB per cycle on a straight line ($R^2 \ge 0.70$, at least 4 measured cycles), or chunks, mobs, block entities or players that should be gone pile up in memory. In that case the text names them, for example `851 of 851 LevelChunk`. Something is leaking.
- **`INCONCLUSIVE`**: The run cannot tell, and the text says why and what to run next. The usual reasons: slow but steady growth of 0.5 to 5 MB per cycle (repeat with a larger `--batch`: a leak grows with it, warm-up does not), no garbage collection before the measurements, too few cycles, or a workload whose every operation was refused.
- **`CLEANUP_FAILED`**: Leftover chunk tickets or test entities were detected after cleanup.

The report also lists warnings (mods that refused or broke a test operation) and the five classes that grew most.

### 5. Server Flags That Matter
Many hosts use Aikar's flags, which contain `-XX:+DisableExplicitGC`. HeapHammer notices when the server ignores its garbage collection request and collects another way, so you do not have to change your flags.

---

## Modpack Triage Workflow

When your modpack has a memory leak, use HeapHammer to pinpoint the culprit mod:

```text
[Step 1: Baseline Run]          [Step 2: Add Suspect Mod]       [Step 3: Compare Diff]
/hh run chunks                ─> Add/update suspect mod     ─> /hh report diff <runA> <runB>
(Saved: run-01, Verdict: PASS)   /hh rerun run-01              Shows exact slope delta
                                 (Saved: run-02)               and culprit class!
```

```text
=== HeapHammer Report Diff ===
Run A: run-2026-09-07-100000 (Vanilla + Core Mods)
Run B: run-2026-09-07-103000 (+ Suspect Mod Added)
Net Delta:      +1.20 MB vs +54.00 MB (Diff: +52.80 MB)
Retained Slope: +0.24 MB/cyc vs +10.56 MB/cyc (Diff: +10.32 MB/cyc)
Classification: PASS -> SUSPICIOUS (CHANGED)
```

---

## Empirical Proof

The repository includes documented experiments for the regression engine, ticket lifecycle, and live-server command paths. Treat those results as environment-specific evidence, not a guarantee for every modpack or supported version:

### 1. Dedicated Server Benchmark Matrix (5 Cycles, Explicit GC)
| Test Condition | Retained Slope | Net Delta | Verdict | Real-World Outcome |
|---|---|---|---|---|
| **Clean Vanilla Control** | **+0.75 MB/cyc** | +3.00 MB | **`PASS`** | Zero false positives on healthy servers. |
| **Static Chunk Cache Leak** | **+10.56 MB/cyc** | +42.24 MB | **`SUSPICIOUS`** | Caught 100% of pinned `LevelChunk` instances ($R^2 = 0.9999$). |
| **Entity Tracker Leak** | **+6.41 MB/cyc** | +41.02 MB | **`SUSPICIOUS`** | Caught unevicted despawned entity references. |
| **Cross-Mod Collision (A+B)** | **+10.52 MB/cyc** | **+42.08 MB** | **`SUSPICIOUS`** | **Caught circular subscriber leak** that only manifests when both mods co-exist! |

### 2. Active Acceleration vs. Passive Waiting
- **Passive Idle Server (15 seconds)**: 0 chunks loaded $\rightarrow$ `0.00 MB/cycle` (Leak remains **dormant & invisible**).
- **Active HeapHammer (18 seconds)**: 35 chunks churned $\rightarrow$ **`+10.60 MB/cycle` (`+37.89 MB`)** $\rightarrow$ **`SUSPICIOUS` (Caught immediately!)**.

### 3. Automated Test Suite
- **86 unit and integration tests** pass continuously in CI (`./gradlew test`).
- Covers domain isolation (zero-Minecraft imports), OLS linear regression math, tick budget throttling, configurable safety ceilings, runtime circuit breaker, crash recovery journaling, and path traversal defense-in-depth.

### 4. Multi-Version Live Dedicated Server Command & Stability Matrix
Every operator command and scenario workload has been verified on genuine live Minecraft dedicated servers across all supported versions using [`tools/verify-live-server-commands.ps1`](tools/verify-live-server-commands.ps1):

| Minecraft Version | Target JVM | Test Environment | Commands Verified | Pass Rate | Crashes / Exceptions |
|---|---|---|---|---|---|
| **1.21.1** *(Primary)* | Java 21 | Fabric Dedicated Server (Port 25565) | **26 / 26** | **100%** | **0** |
| **1.20.1** | Java 17 | Fabric Dedicated Server (Port 25566) | **26 / 26** | **100%** | **0** |
| **1.18.2** | Java 17 | Fabric Dedicated Server (Port 25567) | **23 / 23** | **100%** | **0** |
| **1.16.5** | Java 17 / 8 | Fabric Dedicated Server (Port 25568) | **23 / 23** | **100%** | **0** |
| **1.12.2** | Java 8 | ForgeGradle / JUnit Suite | **4 / 4 Suites** | **100%** | **0** |

*See [docs/CASE_STUDIES.md](docs/CASE_STUDIES.md) and [docs/MULTI_VERSION_ARCHITECTURE.md](docs/MULTI_VERSION_ARCHITECTURE.md) for full server logs, class histograms, and raw JSON benchmark reports.*

---

<a id="commands"></a>
## Commands & Permissions

All commands are **operator gated (OP Level 2+)** and **permission gated**. Non-OP players without permissions cannot execute or tab-complete `/hh` commands.

### Permission Nodes (Fabric Permissions API / LuckPerms)
HeapHammer automatically integrates with Fabric Permissions API and LuckPerms if present, seamlessly falling back to vanilla OP Level 2:

| Permission Node | Description | Default Access |
|---|---|---|
| `heaphammer.admin` | Wildcard granting full access to all HeapHammer commands. | OP Level 2 |
| `heaphammer.use` | Root command access (`/hh`, `/hh version`, `/hh help`). | OP Level 2 |
| `heaphammer.run` | Execute workloads (`/hh run ...`, `/hh stop`, `/hh cleanup`). | OP Level 2 |
| `heaphammer.config` | View and reload runtime safety configuration (`/hh config ...`). | OP Level 2 |
| `heaphammer.diagnostics` | Capture class histograms and `.hprof` heap dumps. | OP Level 2 |
| `heaphammer.report` | View, export, and diff test reports (`/hh report ...`). | OP Level 2 |
| `heaphammer.doctor` | View server health and JVM metrics (`/hh doctor`, `/hh metrics`). | OP Level 2 |
| `heaphammer.plan` | Compute deterministic workload plans (`/hh plan ...`). | OP Level 2 |

### Command Reference
Execute via `/hh` in-game or `hh` directly from the dedicated server console:

| Command | Description | Example |
|---|---|---|
| `hh doctor` | Checks server readiness, loaded chunks, and ticket health. | `hh doctor` |
| `hh run chunks [flags]` | Executes deterministic chunk churn workload. | `hh run chunks --batch=40 --radius=8 --strategy=spiral` |
| `hh run entities [flags]` | Executes entity lifecycle stress workload. | `hh run entities --batch=50 --hold=20` |
| `hh run entities --profile=...` | Runs persistent or capability-gated unticked-ring entity profiles. | `hh run entities --profile=persistent --diagnostics=world-store` |
| `hh run blockentities [flags]` | Executes block entity placement and destruction stress. | `hh run blockentities --batch=20` |
| `hh run players [flags]` | Exercises real test-player login/logout lifecycle actions where supported. | `hh run players --logins-per-cycle=5 --actions=join,respawn,quit` |
| `hh run ... --duration=... --interval=...` | Repeats bounded workload bursts for a finite soak schedule. | `hh run chunks --duration=10m --interval=30s` |
| `hh status` | Displays active test progress, current cycle, and tickets. | `hh status` |
| `hh stop` | Immediately halts test and releases all tickets. | `hh stop` |
| `hh cleanup` | Forcibly purges all active HeapHammer tickets and entities across all dimensions. | `hh cleanup` |
| `hh config show` | Displays active safety limits, circuit breaker, and crash recovery settings. | `hh config show` |
| `hh config reload` | Hot-reloads safety configuration from `config/heaphammer.json`. | `hh config reload` |
| `hh report show <id\|last>` | Displays memory retention slope, $R^2$, and verdict. | `hh report show last` |
| `hh report diff <runA> <runB>` | Compares two runs to detect regressions between modpack updates. | `hh report diff run-01 run-02` |
| `hh compare <runA> <runB>` | Alias for evidence-backed report comparison, including R² and diagnostic deltas. | `hh compare run-01 run-02` |
| `hh replay <run-id>` | Replays the exact resolved operation sequence. | `hh replay run-01` |
| `hh diagnostics histogram` | Samples top 10 JVM class instances and memory size. | `hh diagnostics histogram` |
| `hh diagnostics heapdump` | Dumps a standard HotSpot `.hprof` snapshot for MAT/JProfiler. | `hh diagnostics heapdump` |

---

## Production Safety & Crash Resilience

HeapHammer is specifically engineered for safe execution on live staging and production servers:

1. **Configurable Safety Ceilings (`config/heaphammer.json`)**:
   - Out-of-bounds parameters passed by overzealous operators (e.g., `--radius=1000 --batch=50000`) are actively validated and rejected with clear instructions on how to adjust limits safely in `config/heaphammer.json` (`maxRadius: 32`, `maxBatchSize: 128`, `maxIterations: 50`, `maxOperationsPerTick: 50`, `maxMillisPerTick: 35`).
   - Admins running stress-testing staging hardware can freely elevate these limits in `config/heaphammer.json`.
2. **Runtime Memory Circuit Breaker**:
   - Actively evaluates JVM available heap memory on every server tick.
   - If available heap drops below `minFreeMemoryMb` (default `64 MB`), the circuit breaker trips, immediately aborting the test and releasing all tickets and entities before an `OutOfMemoryError` or server watchdog crash can occur.
3. **Automated Server Crash Recovery**:
   - If the server halts unexpectedly during testing (e.g. power loss or external mod crash), all spawned test entities are persistent-tagged with `heaphammer:test`, and placed blocks/entities are tracked in `heaphammer/active_run_journal.json`.
   - On the next server startup (`SERVER_STARTED`), HeapHammer automatically detects the interrupted run, purges all leftover test entities across all worlds, reverts placed test blocks to air, releases chunk tickets, and cleans the journal.
4. **Path Traversal Defense-in-Depth**:
   - Strict alphanumeric whitelist validation (`^[a-zA-Z0-9_-]{1,64}$`) on `ExperimentId` completely neutralizes directory traversal (`../`) vulnerabilities in report loading and replay pipelines.

### Key Command Flags
- `--iterations=<int>`: Number of test cycles (default: `8`).
- `--warmup=<int>`: First cycles to leave out of the verdict (default: `2`, or `0` when you set `--iterations` yourself).
- `--batch=<int>`: Chunks, entities or block entities per cycle (default: `40`). `players` uses `--logins-per-cycle` instead.
- `--dimension=<id>`: Dimension to test in, for example `minecraft:the_nether` (default: where you are, or the overworld from the console).
- `--center=<x>,<z>`: Workload center. Chunk coordinates for `chunks`; block coordinates for `entities`, `blockentities` and `players` (default: your position; `chunks` starts at least 48 chunks east of you, because chunks near players or the world spawn never unload and would hide a leak).
- `--radius=<int>`: Radius around the center: chunks for `chunks` (default: `6`), blocks for `entities` (default: `24`).
- `--strategy=<name>`: `SPIRAL`, `RING`, `RANDOM_WALK`, `HOTSPOT_CHURN`, `GRID_SWEEP`.
- `--hold=<ticks>`: Ticks to keep chunks or entities loaded, once per cycle (default: `20`).
- `--settle=<ticks>`: Ticks to wait for chunk eviction after releasing tickets (default: `40`).
- `--explicit-gc=<bool>`: Run JVM garbage collection at cycle checkpoints (default: `true`). The server pauses for each collection: a fraction of a second on a small server, a few seconds with a large pack. Without it the measurements contain garbage and the verdict is always `INCONCLUSIVE`.
- `--diagnostics=<list>`: Extra evidence to collect (default: `retention,histogram`: count the test objects that stay in memory, and list the classes that grew most). `none` turns it off.
- `--seed=<long>`: Custom seed for repeatable sequence generation.

---

## Multi-Version Architecture

HeapHammer uses **Hexagonal Architecture (Ports & Adapters)**. The core domain, math engine, and scenario planning are pure Java with **zero Minecraft dependencies**, aiming to preserve compatibility across supported versions:

- **1.21.4 / 1.21.1** (Fabric & NeoForge, Java 21) — Active modern trunk and cutting-edge releases
- **1.20.6 / 1.20.4 / 1.20.1** (Fabric & Forge, Java 21/17) — Modern Gold Standard modpacks
- **1.19.4 / 1.19.2** (Fabric & Forge, Java 17) — Modern LTS bridge
- **1.18.2** (Fabric & Forge, Java 17) — World-Gen Overhaul LTS
- **1.17.1 / 1.16.5** (Fabric & Forge, Java 17/8) — Nether Legacy & Caves bridges
- **1.15.2 / 1.14.4** (Fabric, Java 8/17) — Village & Pillage / Buzzy Bees modern chunk ticket origins
- **1.12.2 / 1.7.10** (MinecraftForge, Java 8) — Classic & Golden Age Titans

*See [docs/MULTI_VERSION_ARCHITECTURE.md](docs/MULTI_VERSION_ARCHITECTURE.md) for version-specific port implementations and adapter details.*

---

## Documentation & Building

- **Build Mod**: `./gradlew test build buildTestmods` (Fabric), `cd loaders/neoforge && ../../gradlew build` (NeoForge)
- **Documentation Hub**: [docs/README.md](docs/README.md)
- **Case Studies & Benchmarks**: [docs/CASE_STUDIES.md](docs/CASE_STUDIES.md)
- **Architecture & Version Ports**: [docs/MULTI_VERSION_ARCHITECTURE.md](docs/MULTI_VERSION_ARCHITECTURE.md)
- **Release Branching Lifecycle**: [docs/PUBLICATION.md](docs/PUBLICATION.md)
- **Architecture Decisions**: [docs/DECISION.md](docs/DECISION.md)
- **Contributing**: [CONTRIBUTING.md](CONTRIBUTING.md)

---

## License

Licensed under the **[LGPL-3.0 License](LICENSE)**.
