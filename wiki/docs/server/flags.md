---
title: All flags
description: Everything you can add to a test, with what counts if you leave it out.
keywords: [flag, option, batch, iterations, warmup, radius, hold, settle, seed, explicit-gc, diagnostics, coverage, track-classes, parameter]
---

Flags go behind the test, in any order:

```text
/hh run entities --batch=80 --include-mod=create
```

## How much

| Flag | What it does | If you leave it out |
|---|---|---|
| `--batch=80` | Chunks, mobs or machines per cycle | 40 |
| `--iterations=20` | Cycles | 8 |
| `--warmup=3` | Cycles at the start that do not count | 2, or 1 if you set `--iterations` |
| `--hold=200` | How long things stay, in ticks. 20 are one second | 20 |
| `--settle=100` | How long to wait after letting them go | 40 |
| `--duration=8h` | [Repeat for this long](../tests/long.md). Needs `--interval` | One time |
| `--interval=5m` | A new round this often | |

## Where

| Flag | What it does | If you leave it out |
|---|---|---|
| `--dimension=minecraft:the_nether` | The dimension | Where you are. Console: the Overworld |
| `--center=200,200` | X and Z. **Chunks** for the chunk test, **blocks** for the others | Around you, for chunks at least 48 chunks to the east |
| `--radius=10` | How far around the center. Chunks or blocks, as above | 6 chunks, 24 blocks for mobs |
| `--strategy=ring` | [The order of the chunks](../tests/chunks.md) | `spiral` |

## What

| Flag | What it does | If you leave it out |
|---|---|---|
| `--include-mod=create,mekanism` | Only things of these mods. Mobs and machines | All mods |
| `--exclude-mod=create` | Everything but these | None |
| `--coverage=0.5` | Use only a part of all kinds, here half. 1 is all | 1 |
| `--profile=persistent` | [Unload the mobs in between](../tests/entities.md) | `transient` |
| `--logins=5`, `--cohort=true`, `--actions=` | [For the player test](../tests/players.md) | 1 login, one at a time, join and quit |

## How it measures

| Flag | What it does | If you leave it out |
|---|---|---|
| `--explicit-gc=false` | No cleaning up before measuring. No pauses, and **no verdict either** | `true` |
| `--diagnostics=none` | Leave out the counting and the list of what grew | `retention,histogram` |
| `--seed=7` | Another random order | 42 |

`--diagnostics` takes a list: `retention` counts what stays, `histogram` lists what grew, `world-store` looks at the saved world before and after, `event-metrics` counts what the game told the mods.

The numbers have [limits](limits.md), and you can move them.
