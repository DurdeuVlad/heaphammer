---
title: Permissions
description: Who may use /hh, and how to give it to somebody who is not an operator.
keywords: [luckperms, permission, op, operator, node, heaphammer.admin, moderator, console]
---

Without any setup, **operators of level 2 and higher** and the server console may do everything. Nobody else even sees the command.

## With LuckPerms on Fabric

```text
/lp user Alex_Builds permission set heaphammer.admin true
```

That is everything. To allow only some of it, give `heaphammer.use` **and** the ones you want:

| Permission | Allows |
|---|---|
| `heaphammer.admin` | Every command. No other one is needed |
| `heaphammer.use` | `/hh` itself. Needed beside every one below. It also brings the verdict into the player's chat |
| `heaphammer.run` | `/hh run` |
| `heaphammer.stop` | `/hh stop`, `/hh abort`, `/hh cancel` |
| `heaphammer.cleanup` | `/hh cleanup` |
| `heaphammer.plan` | `/hh plan` |
| `heaphammer.report` | `/hh report`, `/hh compare` |
| `heaphammer.diagnostics` | `/hh diagnostics`, with heap dumps. Be careful with this one |
| `heaphammer.` and the command | The other commands: `version`, `help`, `capabilities`, `doctor`, `status`, `metrics`, `inspect`, `checkpoint`, `scenario`, `replay`, `rerun`, `fixture`, `adapters`, `config` |

A permission set to `false` counts for operators too.

## On NeoForge and Forge

Only the operator level counts there. HeapHammer does not ask LuckPerms.

## The console is enough

You do not have to be in the game. Everything on this wiki works in the server console, without the `/`.
