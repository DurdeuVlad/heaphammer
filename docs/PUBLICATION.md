# HeapHammer Release & Publication Guide

This document establishes the canonical release, packaging, and distribution procedure for HeapHammer across GitHub Releases, Modrinth, and CurseForge.

---

## 1. Batched Release Philosophy & Lifecycle

HeapHammer uses a **Milestone-Batched Release Model**. We do **not** publish on individual issue fixes to prevent modpack update fatigue and ensure releases are verified against our full multi-mod test matrix.

```mermaid
gitGraph
   commit id: "fix(chunk): issue #12"
   commit id: "feat(entity): issue #14"
   branch release/v1.0.0
   checkout release/v1.0.0
   commit id: "chore: gather & freeze v1.0.0"
   commit id: "test: matrix validation"
   checkout master
   commit id: "fix(diag): issue #16"
   checkout release/v1.0.0
   commit id: "tag: v1.0.0 [DEPLOY]"
   checkout master
   merge release/v1.0.0 id: "merge to master"
   branch release/v1.1.0
   commit id: "chore: open next release v1.1.0"
```

### The Versioning Contract: Strict Major.Minor.Patch (Zero Alpha Policy)

HeapHammer adheres to a strict, production-oriented Semantic Versioning standard (`MAJOR.MINOR.PATCH`).

> [!IMPORTANT]
> **Zero Alpha / Pre-Release Policy**:
> We do **not** launch alpha, beta, or pre-release versions (no `alpha.1`, `-beta`, or `-dev` tags in released artifacts or version strings). Every release launched on GitHub, Modrinth, and CurseForge is an official, production-ready release.

#### Version Progression Rule of Thumb:
1. **Major Releases (`X.0.0`)**:
   - Triggered when modifying something big or adding a big new feature / fundamental architectural milestone (e.g. cross-loader paradigm shifts, breaking API evolutions, major framework overhauls).
2. **Minor Releases (`X.Y.0`)**:
   - Triggered for every new feature or feature-ish enhancement (e.g. new scenario executors, new detection heuristics, external workload adapter integrations).
3. **Bug Fix / Patch Releases (`X.Y.Z`)**:
   - Reserved exclusively for bug fixes that are really bad, need fixing, and cannot wait until the next scheduled minor version.

---

### The 4-Phase Release Cycle

| Phase | Branch | Actions | Deployment |
|---|---|---|---|
| **1. Development** | Topic Branches (`feat/*`, `fix/*`) | Features and fixes developed in isolation with test-first evidence. | **None** |
| **2. Active Release** | `release/v<M>.<m>.0` | Staging line gathering upcoming features. CI compiles and verifies unit and integration tests. | **Staging Gate** |
| **3. Release Gate** | `release/v<M>.<m>.x` | Tag release (`v1.0.0`). Merge back to `master` and sync downstream to historical LTS branches (`ver/*`). | **Publish to GitHub, Modrinth, CurseForge** |
| **4. Next Cycle & LTS Decision** | `release/v<M>.<m+1>.0` | If the prior release line is an official LTS line, retain its maintenance branch; otherwise retire the branch. Cut next release branch, bump `gradle.properties`, and resume development. | **Development Resumes** |

---

## 2. Multi-Version Artifact Matrix (LTS Policy from v1.1.1)

Starting from **v1.1.1**, HeapHammer focuses active release distribution exclusively on the **canonical LTS Minecraft versions** (8 since v1.3.1), producing dedicated binaries for the dominant mod loaders on each line:

| Minecraft Version | Git Branch | Root Build (Primary Loader) | Nested Loader Builds | Build JDK |
|---|---|---|---|---|
| **1.21.1** *(Primary)* | `master` / `release/v*` | Fabric (Loom) | `loaders/neoforge` (ModDevGradle) | 21 |
| **26.3** | `ver/26.3` | Fabric (Loom) | `loaders/neoforge` (ModDevGradle) | 25 |
| **26.1.2** | `ver/26.1.2` | Fabric (Loom) | `loaders/neoforge` (ModDevGradle) | 25 |
| **1.20.1** | `ver/1.20.1` | Fabric (Loom) | `loaders/forge` (MDG legacyforge) | 21 |
| **1.18.2** | `ver/1.18.2` | Fabric (Loom) | `loaders/forge` (MDG legacyforge) | 21 |
| **1.16.5** | `ver/1.16.5` | Fabric (Loom) | `loaders/forge` (ForgeGradle) | 21 |
| **1.12.2** | `ver/1.12.2-forge` | Forge (RetroFuturaGradle) | — | 17 |
| **1.7.10** | `ver/1.7.10-forge` | Forge (RetroFuturaGradle) | — | 17 |

> Intermediate/transitional versions (`1.21.4`, `1.20.6`, `1.20.4`, `1.19.4`, `1.19.2`, `1.17.1`, `1.15.2`, `1.14.4`) are retired from automated release pipelines to eliminate repository clutter and notification spam. The authoritative reference lives in [BUILD_TARGETS.md](BUILD_TARGETS.md).

---

## 3. Pre-Release Verification Checklist

Run these automated quality gates before tagging:

```bash
# 1. Run unit test suite
./gradlew test

# 2. Run automated live-server adversarial integration suite
./gradlew adversarialServerTest

# 3. Package release JAR and synthetic testmod fixtures
./gradlew build buildTestmods
```

- [ ] `fabric.mod.json`: Verify `id: "heaphammer"`, `version`, `license: "LGPL-3.0"`, and `environment: "*"`.
- [ ] Brand Assets: Verify `icon.png` (512x512) and `assets/heaphammer_banner.png` (16:9).

---

## 4. Release Execution: Step-by-Step

### Step 1: Tag and Push Release
```bash
git checkout release/v1.0.0
git tag -a v1.0.0 -m "Release v1.0.0: Deterministic Minecraft server stress testing and retained-memory regression detector"
git push origin v1.0.0
```

### Step 2: Merge Back to Master
```bash
git checkout master
git merge --no-ff release/v1.0.0 -m "chore(release): merge release/v1.0.0 into master"
git push origin master
```

### Step 3: Cut Next Minor/Patch Release Branch
```bash
git checkout -b release/v1.1.0
# Update mod_version=1.1.0 in gradle.properties (strictly X.Y.Z, no alpha tags)
git commit -am "chore(version): initialize release/v1.1.0 development line"
git push origin release/v1.1.0
```

---

## 5. Platform Distribution Configuration

| Configuration Field | GitHub Releases | Modrinth | [CurseForge](https://www.curseforge.com/minecraft/mc-mods/heaphammer) |
|---|---|---|---|
| **Project Name / URL** | `HeapHammer` | `HeapHammer` | [`heaphammer`](https://www.curseforge.com/minecraft/mc-mods/heaphammer) |
| **Project ID** | N/A | N/A | `1687734` |
| **Category** | Release Tag | `Server Utility`, `Optimization` | `Server Utilities` $\to$ `Administrative` |
| **Client / Server Side** | N/A | **Server: Required**, Client: Unsupported | **Server Only** (Client: Not Needed) |
| **License** | LGPL-3.0 | LGPL-3.0-only | GNU LGPL v3.0 |
| **Primary File** | `build/libs/heaphammer-*.jar` | `build/libs/heaphammer-*.jar` | `build/libs/heaphammer-*.jar` |
| **Icon Asset** | `assets/heaphammer_logo.png` | `assets/heaphammer_logo.png` | `assets/heaphammer_logo.png` |
| **Banner Asset** | `assets/heaphammer_banner.png` | `assets/heaphammer_banner.png` | `assets/heaphammer_banner.png` |

---

## 6. Automated CI/CD Gating

- **Pushes to `master` / `ver/*`**: Run continuous integration (compile, test, archive artifacts). **Never deploy**.
- **Tags matching `v*.*.*`**: Trigger `.github/workflows/release.yml`, which builds and tests every supported version branch (root build plus every `loaders/*/` nested build) and publishes verified production jars.

### GitHub Actions Auto-Deployment (`release.yml`)

Production releases are deployed automatically via `.github/workflows/release.yml`:

- **Trigger**: Pushing a `v*.*.*` tag (e.g. `git tag v1.1.1 && git push origin v1.1.1`), or manual `workflow_dispatch`.
- **Build**: Parallel matrix builds across the 8 canonical Minecraft version branches (`master`, `ver/26.3`, `ver/26.1.2`, `ver/1.20.1`, `ver/1.18.2`, `ver/1.16.5`, `ver/1.12.2-forge`, `ver/1.7.10-forge`). Each job runs the full unit suite: `build` implies `test`: and then builds every nested `loaders/*/` project present on that branch. A failing test on any version blocks the release.
- **Naming**: Every artifact is staged as `heaphammer-<mc>-<loader>-<modver>.jar`. The mod version is forced uniform via `-Pmod_version=<tag>` so branch `gradle.properties` drift can never leak into a release.
- **Publish Architecture (2-Phase Deterministic Deployment)**:
  GitHub Releases receives every JAR plus `SHA256SUMS.txt` via `gh release`. Platform publishing is split into two deterministic phases to solve the CurseForge "Download Button" precedence problem:
  - **Phase 1 (`publish-platforms-secondary`)**: Uploads all historical LTS targets (`1.7.10 Forge`, `1.12.2 Forge`, `1.16.5`, `1.18.2`, `1.20.1`), the 26.x targets and secondary loaders (`1.21.1 NeoForge`) in parallel.
  - **Phase 2 (`publish-platforms-primary`)**: Uploads the primary modern target (`1.21.1 Fabric`) in a dedicated final step after Phase 1 settles. Because CurseForge's main overview page **"Download"** button serves whichever `Release` file has the most recent upload timestamp, uploading the modern standard last **guarantees that clicking "Download" on CurseForge always serves 1.21.1 Fabric** instead of a legacy 1.7.10 or 1.16.5 Forge JAR.
  - **Standardized Bracketed Display Names**: Files use high-visibility prefixes: `[<Loader> <MC>] HeapHammer <ModVer>` (e.g. `[Fabric 1.21.1] HeapHammer 1.1.1`, `[NeoForge 1.21.1] HeapHammer 1.1.1`, `[Forge 1.20.1] HeapHammer 1.1.1`). This prevents loader truncation in narrow launcher tables and mobile views.
  - **Clean Platform Changelog**: Instead of dumping the full SHA-256 table and commit logs into every file, a concise `PLATFORM_CHANGELOG.md` is generated with user-facing highlights and a direct link to the canonical GitHub Release.
  - **Curated Release Notes**: `docs/RELEASE_X_Y_Z.md` (e.g. `RELEASE_1_2_0.md` for tag `v1.2.0`) takes precedence over generated `git log` bullets on `master` — write the curated doc before tagging.
  - **Dual Quilt Tagging**: All Fabric builds automatically tag both `Fabric` and `Quilt`.
  - **Point-Release Coverage**: Major minor lines map point releases (e.g. `1.21.1` tags `1.21` and `1.21.1`; `1.20.1` tags `1.20` and `1.20.1`; `1.16.5` tags `1.16` through `1.16.5`) so launcher users on sub-releases find the file.
  - **Modrinth Scoping**: Modrinth versions are uniquely identified as `<modver>+<loader>.<mc>` (e.g. `1.1.1+neoforge.1.21.1`), with the primary 1.21.1 Fabric release designated as `featured: true`.
  - **Platform Failure Isolation**: Platform uploads use `warn-mode` so third-party API hiccups do not fail the overall pipeline.
- **Secrets required** (configured in repo Settings → Secrets and variables → Actions):
  - `CURSEFORGE_TOKEN` — CurseForge API token (upload scope on project `1687734`)
  - `MODRINTH_TOKEN` — Modrinth API token (write-version scope on the `heaphammer` project)
  - `GITHUB_TOKEN` — auto-provided by GitHub Actions

`tools/publish-release.ps1` remains available for local/manual staging and mirrors the same loader-qualified naming and nested-build discovery.

---

## 7. CurseForge & Modrinth Project Maintenance & Anti-Spam Guidelines

To prevent file browser clutter, notification fatigue, and ensure **ease of installation is #1 priority**:

### 1. One Active Release Per Version Policy (Eliminating the "100 Entries" Clutter)
CurseForge and Modrinth displays are file-centric. When publishing across multiple Minecraft versions:
- **The Core Rule**: For each supported Minecraft version, there must be **strictly ONE active release** (the latest mod version).
- **Why Historical Clutter Occurs**:
  - Across releases `v1.0.0`, `v1.0.1`, `v1.0.2`, and `v1.1.0`, files for all 14 branches accumulated unarchived on CurseForge, totaling ~100 entries on the public Files tab.
  - Older patch versions (`1.0.0`, `1.0.1`, `1.0.2`) and retired transitional branches (`1.14.4` through `1.20.6`) were left active, creating an overwhelming, unnavigable file list.
- **CurseForge Author Dashboard Cleanup Procedure**:
  1. Open the CurseForge Author Dashboard: [`curseforge.com/manage/projects/1687734/files`](https://curseforge.com/manage/projects/1687734/files).
  2. For all files belonging to prior mod releases (`v1.0.0`, `v1.0.1`, `v1.0.2`, `v1.1.0`), click `⋮` $\to$ **Archive File**.
  3. For all files targeting retired transitional versions (`1.14.4`, `1.15.2`, `1.17.1`, `1.19.2`, `1.19.4`, `1.20.4`, `1.20.6`), click `⋮` $\to$ **Archive File**.
  4. *Effect of Archiving*: The files immediately disappear from the public Files tab and launcher search/auto-recommenders, reducing the file list from 100 entries to strictly the 10 canonical LTS targets. The files remain downloadable for anyone with direct legacy links.

### 2. Active Canonical LTS Targets
Only the 8 canonical Minecraft lines remain unarchived and active on CurseForge and Modrinth:
- `26.3` (`[Fabric 26.3]` and `[NeoForge 26.3]`)
- `26.1.2` (`[Fabric 26.1.2]` and `[NeoForge 26.1.2]`)
- `1.21.1` (`[Fabric 1.21.1]` and `[NeoForge 1.21.1]`)
- `1.20.1` (`[Fabric 1.20.1]` and `[Forge 1.20.1]`)
- `1.18.2` (`[Fabric 1.18.2]` and `[Forge 1.18.2]`)
- `1.16.5` (`[Fabric 1.16.5]` and `[Forge 1.16.5]`)
- `1.12.2` (`[Forge 1.12.2]`)
- `1.7.10` (`[Forge 1.7.10]`)

### 3. Remediation for Uploaded Metadata
If an upload ever occurs with unformatted titles or changelog dumps:
- On CurseForge: Click **Edit** on the file in the author dashboard to adjust the **Display Name** to `[<Loader> <MC>] HeapHammer <ModVer>`, update the **Changelog** to the concise summary, and toggle the `Quilt` checkbox.
- On Modrinth: Unfeature intermediate or legacy version cards so that only the canonical LTS versions are highlighted.
