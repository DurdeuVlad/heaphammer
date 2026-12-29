---
title: Players
description: Test players join and leave, and HeapHammer counts how many your mods still remember.
keywords: [player test, login, logout, join, leave, respawn, teleport, cohort, hh_test, fake player, dimension change]
---

```text
/hh run players
```

Finds mods that keep a player after they log off or respawn. One such player costs 1 to 5 MB with a big pack, and a busy server has hundreds of logins a day. In five of the big packs we tried, this test found a real leak in one of the mods.

{{ picture("players", "Test players: a real login with nobody behind it.", "Grey figures stand in a circle on a meadow, one of them is just appearing") }}

## What happens

A test player joins the server and leaves again, 8 times. It is a real login that every mod notices, only without a person behind it. The names start with `hh_test_`, such as `hh_test_1c99b469`.

**Your players may see them come and go in the chat.** Bots that announce who joins will announce them too.

## Do more

```text
/hh run players --logins=5 --cohort=true --actions=join,respawn,teleport,dimchange,lookat,quit
```

| Flag | What it does |
|---|---|
| `--logins=5` | Five logins per cycle instead of one. The long form is `--logins-per-cycle` |
| `--cohort=true` | All of them are online at the same time and stand in a ring |
| `--actions=` | What each one does, in this order |

| Action | What it does |
|---|---|
| `join`, `quit` | Log in and log off. Always there, even if you leave them out |
| `respawn` | Die and come back. Mods often keep the old body |
| `teleport` | Jump to another place |
| `dimchange` | Go to another dimension |
| `lookat` | Look at the next player in the ring. For mods that show what you look at |

## What stays

The game writes a small file for every player who ever joined, and it does so for some of the test players too: in `playerdata`, `stats` and `advancements` of the world. They do no harm. On a copy you never notice them.

If a login is refused, for example because the whitelist or another mod says no, the report gives the reason.
