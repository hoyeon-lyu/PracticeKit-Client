#!/usr/bin/env python3
"""1.14: blends the Discord community study (study21.json, agg21.py) into KitProfile.java.

Camera (yaw p90, direction changes, pitch p90) and hand speed (switch gap p10) move 35% toward the community
median; flicks and yaw p99 are left alone (short edited clips: cuts read as flicks). Two movement numbers are
added per style: the strafe run (ticks between direction changes, 20 / direction changes per second, capped by
the p90 sustained turn) and the calm share (frames the camera rests)."""
import json, re, sys
study = json.load(open(sys.argv[1]))
path = sys.argv[2]
src = open(path).read()
gen = {k: (study["vanilla"][k] + study["krtiers"][k]) / 2 for k in ("yaw_p90", "dir_changes_s", "pitch_p90", "switch_gap_p10_ms", "yaw_run_ms_p90", "calm_share")}
SRC = {"mace": study["mace"], "crystal": study["crystal"], "general": gen}
GROUP = {"mace": ["mace", "elytra_mace", "firework_mace", "spear_mace"], "crystal": ["crystal"]}
def group(style):
    for g, ss in GROUP.items():
        if style in ss: return g
    return "general"
W = 0.35
pat = re.compile(r'm\.put\("(\w+)", new P\(([^"]*), "([^"]*)"\)\);')
def repl(m):
    style = m.group(1)
    nums = [float(x.strip().rstrip("F")) for x in m.group(2).split(",") if x.strip()]
    nums = nums[:9]
    yawP90, yawP99, flicks, back, dirc, pitch, gap, heal, reeq = nums
    s = SRC[group(style)]
    yawP90 += W * (s["yaw_p90"] - yawP90)
    dirc += W * (s["dir_changes_s"] - dirc)
    pitch += W * (s["pitch_p90"] - pitch)
    gap += W * (s["switch_gap_p10_ms"] - gap)
    run = min(20.0 / max(0.5, dirc), s["yaw_run_ms_p90"] / 50.0 * 2.5)
    calm = s["calm_share"]
    tag = {"mace": "mace community", "crystal": "crystal community", "general": "vanilla+krtiers"}[group(style)]
    src_txt = m.group(3).split(" + discord")[0] + " + discord " + tag
    vals = [yawP90, yawP99, flicks, back, dirc, pitch, gap, heal, reeq, run, calm]
    return 'm.put("%s", new P(%s, "%s"));' % (style, ", ".join("%.3fF" % v for v in vals), src_txt)
out, n = pat.subn(repl, src)
out = out.replace("""float switchGapMs, float healFrom, float reequipMs, String source) {""",
                  """float switchGapMs, float healFrom, float reequipMs, float strafeRun, float calm, String source) {""")
open(path, "w").write(out)
print("styles", n)
