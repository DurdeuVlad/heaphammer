# The HeapHammer wiki

Made for <https://durdeuvlad.github.io/heaphammer/>. A push to `master` that touches the wiki, or a new
release, builds and publishes it (`.github/workflows/wiki.yml`). A pull request only builds it.

## Build it on your computer

```
pip install -r wiki/requirements.txt
cd wiki
mkdocs serve
```

Then open <http://127.0.0.1:8000/heaphammer/>. You need the git tags: `git fetch --tags`.

The build stops on a dead link, a missing picture, a heading that does not exist, or an em dash.

## Where things are

| Path | What it is |
|---|---|
| `docs/` | the pages |
| `content/pictures/` | pictures made in Blender (`.webp`, 1280 by 720) |
| `content/runs/` | the two real runs in the chart on the front page |
| `heaphammer_data.py` | reads the limits, draws the chart, the verdict stamps and the game chat |
| `brand/`, `templates/` | the looks: chart paper, a red and a blue pen, stamps for the verdict |
| `shell/` | search, menu, page layout, checks. The same in the wikis of all Dwurdy mods |

## It describes the released version

The limits come from `HeapHammerConfig.java` of the newest `vX.Y.Z` tag. A new limit without a text in
`heaphammer_data.py` stops the build. The other pages are written by hand: read the changelog and correct them
at every release. To preview the next version: `WIKI_REF=HEAD mkdocs serve`.

Every command was typed on a NeoForge 1.21.1 server with 1.3.1. To be checked at the next release:

- `--strategy=kill` for mobs reports a leak on a clean server, so `tests/entities.md` does not mention it.
- A run with `--duration` and `--iterations=1` always ends INCONCLUSIVE (`tests/long.md`).
- A wrong `--strategy` is accepted without a word (`tests/chunks.md`).
- The player test leaves files in `playerdata`, `stats` and `advancements` (`tests/players.md`).
- `/hh stop` ends with "Not one operation of the workload succeeded" (`find/verdict.md`).
- NeoForge and Forge do not ask LuckPerms (`server/permissions.md`).

## At every release: the version history

`/history/` shows players what each version has, what came later and what is broken in it. It is made from
`versions.txt`; how to write an entry stands at the top of that file.

1. Write the entry of the new version from its release notes, one per version number, and leave the date empty. It stays
   hidden until the tag exists. A tag without an entry only gets a link to its release notes, and the build says so.
2. If a version is only for one Minecraft version, or a line only true there, start the line with `[1.20.1]`.
3. Go through the `?` lines at the top: a problem that is fixed now becomes a `!` line of the new version, one that was
   found becomes a new `?` line.
