import sys; sys.path[:0]=['/tmp/promo/lib','/tmp/promo/heaphammer']
from render import *; from brand import BRAND
O='/tmp/promo/heaphammer/out/'
def spark(vals,color,w=360,h=150):
    mx=max(vals) or 1; n=len(vals)
    pts=" ".join(f"{10+i*(w-20)/(n-1):.0f},{h-10-(v/mx)*(h-30):.0f}" for i,v in enumerate(vals))
    dots="".join(f'<circle cx="{10+i*(w-20)/(n-1):.0f}" cy="{h-10-(v/mx)*(h-30):.0f}" r="7" fill="{color}"/>' for i,v in enumerate(vals))
    return f'<svg width="{w}" height="{h}"><line x1="10" y1="{h-10}" x2="{w-10}" y2="{h-10}" stroke="rgba(255,255,255,.25)" stroke-width="2"/><polyline points="{pts}" fill="none" stroke="{color}" stroke-width="6" stroke-linejoin="round"/>{dots}</svg>'

V=[("PASS","#3ccf7a","Retained memory returns to baseline.","slope ≤ 1.0 MB/cycle",[3,3.2,3.1,3.3,3.2]),
   ("PASS (PLATEAU)","#7cc4ff","Caches warm up, then level off.","early rise, then flat",[1,6,8,8.4,8.5]),
   ("SUSPICIOUS","#ff5a3c","Memory climbs every cycle: a leak.","slope > 2.0 MB/cycle, R² > 0.90",[2,12,22,32,43]),
   ("FAIL","#ffc93c","Test tickets or entities left behind.","cleanup check failed",None)]
boxes="".join(f'''<div class="box"><span class="pill" style="background:{c};color:#111">{n}</span><div class="bt" style="margin-top:22px">{d}</div><div class="bd">{t}</div>
  <div style="position:absolute;left:34px;bottom:26px">{spark(v,c) if v else '<div class="mono" style="font-size:26px;color:#ffc93c;line-height:1.6">leftover tickets: 3<br>leftover entities: 12<br><span style="color:var(--muted)">expected 0 and 0</span></div>'}</div></div>''' for n,c,d,t,v in V)
jobs=[(*info_card(BRAND,"Four verdicts","Every run ends in one clear answer",f'<div class="grid" style="grid-template-columns:repeat(4,1fr)">{boxes}</div>'),O+'g-verdicts.png')]

S=[("1","Plan","A fixed seed generates the exact chunk, entity and block sequence, so any run replays."),
   ("2","Execute","Work runs in tick ends under a budget: at most 10 operations and 15 ms per tick."),
   ("3","Settle","Tickets drop and vanilla unloads chunks; HeapHammer waits, then measures."),
   ("4","Verdict","A least-squares slope and R² across checkpoints separate real leaks from GC noise.")]
steps="".join(f'<div class="box"><div style="font-family:Space Grotesk;font-weight:700;font-size:96px;color:var(--accent);line-height:1">{a}</div><div class="bt" style="margin-top:18px">{b}</div><div class="bd">{c}</div></div>'+('<div style="align-self:center;font-size:70px;color:var(--accent)">→</div>' if a!="4" else '') for a,b,c in S)
jobs.append((*info_card(BRAND,"How it works","Compress 48 hours of players into one test",f'<div class="grid" style="grid-template-columns:1fr auto 1fr auto 1fr auto 1fr;align-items:stretch">{steps}</div>'),O+'g-pipeline.png'))

Wk=[("Elytra flight and world churn","/hh run chunks","Loads and unloads hundreds of chunks in spiral, ring, random-walk or grid patterns.","Map and claim mods that keep LevelChunk references."),
    ("Mob farm swarms","/hh run entities","Spawns seeded batches, runs their AI for a set lifetime, then discards them.","Trackers that never forget dead entities."),
    ("Machines placed and broken","/hh run blockentities","Places grids of block entities, ticks them, opens inventories, removes them.","Block entities stuck in the tick queue."),
    ("Players joining and leaving","/hh run players","Real test players join, respawn and quit, cycle after cycle.","Per-player sessions that outlive the player.")]
wb="".join(f'<div class="box"><div class="bt">{a}</div><div class="mono" style="font-size:26px;color:var(--accent);margin-top:10px">{b}</div><div class="bd">{c}</div><div class="bd" style="color:var(--fg)"><b>Catches:</b> {d}</div></div>' for a,b,c,d in Wk)
jobs.append((*info_card(BRAND,"Workloads","Real Minecraft mechanics, not synthetic loops",f'<div class="grid" style="grid-template-columns:1fr 1fr;grid-template-rows:1fr 1fr">{wb}</div>'),O+'g-workloads.png'))

rows=[("1.21.1","✓","✓","—"),("1.20.1","✓","—","✓"),("1.18.2","✓","—","✓"),("1.16.5","✓","—","✓"),("1.12.2","—","—","✓"),("1.7.10","—","—","✓")]
tb="".join(f'<tr><td class="v">{a}</td>'+"".join(f'<td class="{"y" if x=="✓" else "n"}">{x}</td>' for x in (b,c,d))+'</tr>' for a,b,c,d in rows)
css=".t{width:100%;border-collapse:collapse;font-family:'Space Grotesk';font-size:40px}.t th{font-size:30px;color:var(--muted);text-align:center;padding:10px;font-weight:500;text-transform:uppercase;letter-spacing:.12em}.t td{text-align:center;padding:13px;border-top:2px solid var(--line)}.t td.v{text-align:left;font-weight:700}.y{color:#3ccf7a;font-weight:700}.n{color:rgba(255,255,255,.25)}"
jobs.append((*info_card(BRAND,"Supported versions","10 jars, 6 Minecraft versions, 3 loaders",f'<table class="t"><tr><th style="text-align:left">Minecraft</th><th>Fabric</th><th>NeoForge</th><th>Forge</th></tr>{tb}</table><div class="bd" style="margin-top:20px">Server-side only. Players connect without installing anything.</div>',css),O+'g-versions.png'))

Sf=[("Safety ceilings","Oversized runs like --radius=1000 are rejected with the exact config key to raise. Defaults: radius 32, batch 128, 50 iterations."),
    ("Memory circuit breaker","Checks free heap every tick and stops the workload before the server is at risk."),
    ("Clean abort","/hh stop and /hh cleanup release every test ticket and entity in every dimension."),
    ("Stays off your builds","Uses its own chunk ticket type and avoids player chunks, world spawn and player builds.")]
sb="".join(f'<div class="box"><div class="bt">{a}</div><div class="bd">{b}</div></div>' for a,b in Sf)
jobs.append((*info_card(BRAND,"Built for staging, careful on production","Safe to run on a live world",f'<div class="grid" style="grid-template-columns:1fr 1fr;grid-template-rows:1fr 1fr">{sb}</div>'),O+'g-safety.png'))

tri=f'''<div class="grid" style="grid-template-columns:1fr auto 1fr auto 1.25fr;align-items:stretch">
<div class="box"><div class="bt">1. Baseline</div><div class="mono bd">/hh run chunks<br>--iterations=5</div><div style="margin-top:26px"><span class="pill" style="background:#3ccf7a;color:#111">PASS</span></div><div class="bd">+0.24 MB/cycle</div></div>
<div style="align-self:center;font-size:70px;color:var(--accent)">→</div>
<div class="box"><div class="bt">2. Add the suspect</div><div class="mono bd">/hh rerun run-01</div><div style="margin-top:26px"><span class="pill" style="background:#ff5a3c;color:#111">SUSPICIOUS</span></div><div class="bd">+10.56 MB/cycle</div></div>
<div style="align-self:center;font-size:70px;color:var(--accent)">→</div>
<div class="box"><div class="bt">3. Diff the runs</div><div class="mono" style="font-size:25px;line-height:1.6;margin-top:14px;color:var(--fg)">/hh report diff run-01 run-02<br><span style="color:var(--muted)">Retained slope</span> +0.24 → +10.56<br><span style="color:var(--muted)">Net delta</span> +1.20 → +54.00 MB<br><span style="color:#ff5a3c">PASS → SUSPICIOUS (CHANGED)</span></div></div></div>'''
jobs.append((*info_card(BRAND,"Modpack triage","Pin the leak on one mod",tri),O+'g-triage.png'))

D={}
D['verdicts'],D['pipeline'],D['workloads'],D['versions'],D['safety'],D['triage']=[j[:3] for j in jobs]
R='/tmp/repos/heaphammer/docs/promo/capture/raw/'; C='/tmp/promo/heaphammer/crops/'
F=lambda *a,**k: feature_card(BRAND,*a,**k)
ART='/tmp/repos/heaphammer/assets/heaphammer_banner.png'
cards=[
 ('01-title',title_card(BRAND,ART)),
 ('02-suspicious',F(C+'hh_report_suspicious.png',"Catch a leak in about a minute","A real run with a leaking test mod: SUSPICIOUS, +266 MB per cycle, R² 0.94, in 62 seconds. The replay line reruns it exactly.")),
 ('03-verdicts',D['verdicts']),
 ('04-pipeline',D['pipeline']),
 ('05-workloads',D['workloads']),
 ('06-entities',F(R+'hh_entities_swarm.png',"Mob farm swarms on demand","/hh run entities spawns seeded batches of mobs, runs them for a set time, discards them and checks what memory stays behind.",focus="center 60%")),
 ('07-blockentities',F(R+'hh_blockentities.png',"Machines placed and broken","/hh run blockentities places block entities, ticks them and removes them, cycle after cycle.",zoom=1.3,focus="40% 80%")),
 ('08-triage',D['triage']),
 ('09-diff',F(C+'hh_diff.png',"Prove which change caused it","/hh report diff compares two runs: same environment, PASS to SUSPICIOUS, +621 MB per cycle more.")),
 ('10-histogram',F(C+'hh_histogram.png',"See what fills the heap","/hh diagnostics histogram lists the top classes by size. /hh diagnostics heapdump writes an .hprof for MAT or JProfiler.")),
 ('11-doctor',F(C+'hh_doctor.png',"Check the server first","/hh doctor shows readiness, loaded chunks and any test tickets HeapHammer still holds.")),
 ('12-status',F(C+'hh_status.png',"Watch every run live","/hh status shows the experiment, its phase, the iteration and the tickets it holds right now.")),
 ('13-safety',D['safety']),
 ('14-ceiling',F(C+'hh_ceiling.png',"Refuses runs that are too big","Oversized runs are rejected, and the message names the config key to raise.")),
 ('15-config',F(C+'hh_config.png',"Limits you control","/hh config show lists every ceiling, the tick budget and the memory circuit breaker. Edit the JSON, then /hh config reload.")),
 ('16-commands',F(C+'hh_tabcomplete.png',"Every command tab-completes","Operator level 2 by default, with LuckPerms and Fabric Permissions API nodes for each command group.")),
 ('17-versions',D['versions']),
]
O2='/tmp/promo/heaphammer/gallery/'
import shutil; shutil.rmtree(O2,ignore_errors=True)
J=[(*c,O2+f'gallery-{k}.png') for k,c in cards]
J.append((*header_banner(BRAND,ART),O2+'banner.png'))
render_all(J)
