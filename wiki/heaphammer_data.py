"""Everything the wiki takes from HeapHammer itself.

Limits and their defaults come from the newest released version (the git tag).
The two lines on the front page are real runs, kept in content/runs.
"""
import html
import json
import re
import sys
from pathlib import Path

sys.path[:0] = [str(Path(__file__).parent / "shell")]
from base import Base  # noqa: E402

E = html.escape
CONFIG = "src/main/java/com/dwurdy/heaphammer/infrastructure/config/HeapHammerConfig.java"
WORDS = {
    "maxRadius": "The largest `--radius`, in chunks. The mob test counts in blocks and allows four times this number.",
    "maxIterations": "The largest `--iterations`: cycles in one run.",
    "maxBatchSize": "The largest `--batch` and `--logins-per-cycle`: things loaded per cycle.",
    "maxWarmupIterations": "The largest `--warmup`: cycles at the start that do not count.",
    "maxHoldTicks": "The largest `--hold`. 20 ticks are one second.",
    "maxSettleTicks": "The largest `--settle`. 20 ticks are one second.",
    "maxOperationsPerTick": "The ceiling for steps in one tick. A run uses 10.",
    "maxMillisPerTick": "The ceiling for work in one tick, in milliseconds. A run uses 15.",
    "circuitBreakerEnabled": "Stop a run when the free memory gets too low.",
    "minFreeMemoryMb": "How low is too low, in MB. The smallest value is 16.",
    "autoCleanupOnStartup": "After a crash in the middle of a run, remove the test mobs and test blocks at the next start.",
}


def rich(text):
    return re.sub(r"`([^`]+)`", r"<code>\1</code>", E(text, quote=False))


class Wiki(Base):
    ARCHIVE = [CONFIG]
    LOGO = "assets/heaphammer_logo.png"

    def __init__(self, root):
        super().__init__(root)
        fields = re.findall(r"private (?:int|long|boolean) (\w+) = (\w+);", self.tree[CONFIG].decode("utf-8"))
        self.limits = dict(fields)
        if self.limits.keys() != WORDS.keys():
            raise SystemExit(f"{self.ref} has other settings than the wiki explains: "
                             f"{self.limits.keys() ^ WORDS.keys()}")
        self.runs = {f.stem: json.loads(f.read_text("utf-8")) for f in (self.root / "content/runs").glob("*.json")}

    # ---- charts --------------------------------------------------------

    def growth(self, name):
        heap = self.runs[name]["heapMb"]
        return [round(v - heap[0], 1) for v in heap]

    def home_chart(self):
        """Memory added since the start, after each cycle, for a clean and a leaking server."""
        w, h, left, right, top, bottom, high = 760, 400, 58, 20, 22, 48, 35
        x = lambda i: left + i * (w - left - right) / 8
        y = lambda v: h - bottom - v * (h - top - bottom) / high
        grid = "".join(f'<path class="g" d="M{left} {y(v):.1f}H{w - right}"/><text class="n" x="{left - 10}" y="{y(v) + 5:.1f}" '
                       f'text-anchor="end">{v}</text>' for v in range(0, high + 1, 10))
        ticks = "".join(f'<text class="n" x="{x(i):.1f}" y="{h - bottom + 22}" text-anchor="middle">{i or "start"}</text>'
                        for i in range(9))
        warm = (f'<rect class="w" x="{x(0):.1f}" y="{top}" width="{x(2) - x(0):.1f}" height="{h - top - bottom}"/>'
                f'<text class="n" x="{x(0) + 10:.1f}" y="{top + 20}">warm-up, does not count</text>')
        lines = ""
        for name, label, at in (("clean", "Clean server", (8, -14)), ("leak", "With a leaking mod", (5, None))):
            v = self.growth(name)
            path = "M" + "L".join(f"{x(i):.1f} {y(n):.1f}" for i, n in enumerate(v))
            dots = "".join(f'<g class="p" tabindex="0"><circle class="hit" cx="{x(i):.1f}" cy="{y(n):.1f}" r="20"/>'
                           f'<circle class="dot" cx="{x(i):.1f}" cy="{y(n):.1f}" r="4.5"/>'
                           f'<text x="{min(x(i), w - 50):.1f}" y="{y(n) - 14:.1f}" text-anchor="middle">+{n:.1f} MB</text></g>'
                           for i, n in enumerate(v) if i)
            tx, ty = (x(8), y(v[8]) - 40) if name == "clean" else (x(6) - 24, y(v[6]) - 26)
            lines += (f'<g class="{name}"><path class="l" d="{path}"/>{dots}'
                      f'<text class="name" x="{tx:.1f}" y="{ty:.1f}" text-anchor="end">{label}</text></g>')
        return (f'<svg class="chart" viewBox="0 0 {w} {h}" role="img" aria-label="Memory added since the start. Clean server: '
                f'{self.growth("clean")[-1]} MB after 8 cycles. With a mod that keeps every chunk: {self.growth("leak")[-1]} MB.">'
                f'{warm}{grid}{ticks}<text class="n" x="{(left + w - right) / 2}" y="{h - 4}" text-anchor="middle">after cycle</text>'
                f'{lines}</svg>')

    def m_run_table(self, link):
        rows = "".join(f"<tr><td>{i or 'Start'}</td><td>{a:+.1f}</td><td>{b:+.1f}</td></tr>"
                       for i, (a, b) in enumerate(zip(self.growth("clean"), self.growth("leak"))))
        return ("<table><thead><tr><th>Cycle</th><th>Clean server, MB</th><th>With a leaking mod, MB</th></tr></thead>"
                f"<tbody>{rows}</tbody></table>")

    def m_stamp(self, link, verdict, *points):
        """A verdict as a stamp, with the shape of the line that leads to it. Drawn, not measured."""
        css = verdict.split()[0].lower().replace("_", "-")
        hi, lo = max(points), min(min(points), 0)
        step = 150 / (len(points) - 1)
        xy = [(5 + i * step, 62 - (p - lo) * 52 / max(hi - lo, 10)) for i, p in enumerate(points)]
        path = "M" + "L".join(f"{a:.1f} {b:.1f}" for a, b in xy)
        dots = "".join(f'<circle cx="{a:.1f}" cy="{b:.1f}" r="3.5"/>' for a, b in xy)
        return (f'<div class="verdict {css}"><b>{E(verdict)}</b><svg viewBox="0 0 160 70" width="160" height="70" '
                f'aria-hidden="true"><path d="{path}"/>{dots}</svg></div>')

    # ---- macros --------------------------------------------------------

    def m_limits(self, link):
        return "".join(f'<div class="setting" id="{k.lower()}"><h3><code>{k}</code></h3><p>{rich(WORDS[k])}</p>'
                       f'<p class="meta">Default: <code>{v}</code></p></div>' for k, v in self.limits.items())

    def m_limit(self, link, key):
        return self.limits[key]

    def say(self, name):
        run = self.runs[name]
        return f"[HeapHammer] chunks test completed after 28s. {run['rationale']}"

    def m_chat(self, link, *lines):
        """Game chat, the way an operator sees it. A first line with / is what was typed."""
        out = []
        for line in lines:
            css = ' class="cmd"' if line.startswith("/") else ""
            out.append(f"<div{css}>{E(line, quote=False)}</div>")
        return f'<div class="chat">{"".join(out)}</div>'

    def m_result(self, link, name):
        return self.m_chat(link, "/hh run chunks", self.say(name), "Details: /hh report show last")
