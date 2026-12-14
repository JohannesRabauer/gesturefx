"""Summarise an eyelog.csv written by GestureFX (-Dgesturefx.eyeLog=true).

    python tools/eyelog_summary.py [eyelog.csv]

Question answered: does the measured eye opening (ear_ratio = ear / adaptive baseline) change when an effect is
running, when a hand is near the face, or right after the face events that trigger effects? Effects are drawn after
tracking, so any difference is indirect (the person reacting, the hand covering the face, monitor light).
"""
import csv
import statistics as st
import sys


def mean(v):
    return st.fmean(v) if v else float("nan")


def p90(v):
    return sorted(v)[int(0.9 * (len(v) - 1))] if v else float("nan")


def line(name, rows):
    r = [x["ratio"] for x in rows]
    print("%-34s n=%5d  mean=%.3f  p90=%.3f  wide(>1.15)=%4.1f%%" % (
        name, len(r), mean(r), p90(r), 100 * sum(1 for x in r if x > 1.15) / len(r) if r else float("nan")))


def main():
    path = sys.argv[1] if len(sys.argv) > 1 else "eyelog.csv"
    rows = []
    with open(path, newline="") as f:
        for d in csv.DictReader(f):
            if d["present"] != "1" or d["ear_ratio"] in ("NaN", ""):
                continue
            rows.append({
                "t": float(d["t"]), "ratio": float(d["ear_ratio"]), "fx": d["fx_active"] == "1",
                "hands": int(d["hands"]), "hd": float(d["hand_face_dist"]), "ev": d["face_events"],
                "luma": float(d["face_luma"]), "mode": d["mode"],
            })
    if not rows:
        print("no usable rows (face never present?)")
        return
    print("frames with a face: %d, %.0f s\n" % (len(rows), rows[-1]["t"] - rows[0]["t"]))

    near = lambda x: x["hands"] > 0 and x["hd"] < 1.5  # hand within 1.5 face widths of the face centre
    # Compare effect on/off while controlling for the hand: the interesting pair is "hand near, fx off" vs "hand near, fx on"
    line("all frames", rows)
    line("no hand near, no effect", [x for x in rows if not near(x) and not x["fx"]])
    line("no hand near, effect running", [x for x in rows if not near(x) and x["fx"]])
    line("hand near, no effect", [x for x in rows if near(x) and not x["fx"]])
    line("hand near, effect running", [x for x in rows if near(x) and x["fx"]])

    print("\nby group:")
    for m in sorted({x["mode"] for x in rows}):
        line("  " + m, [x for x in rows if x["mode"] == m])

    # eye opening in the 1.5 s after an effect starts vs the 1.5 s before it
    pre, post = [], []
    prev = False
    starts = []
    for x in rows:
        if x["fx"] and not prev:
            starts.append(x["t"])
        prev = x["fx"]
    for s in starts:
        pre += [x["ratio"] for x in rows if s - 1.5 <= x["t"] < s]
        post += [x["ratio"] for x in rows if s <= x["t"] < s + 1.5]
    print("\neffect starts: %d" % len(starts))
    if starts:
        print("  eye ratio 1.5 s before: %.3f   1.5 s after: %.3f" % (mean(pre), mean(post)))

    # which effect trigger came first? face-triggered effects are a confound (the face caused the effect)
    trig = [x for x in rows if x["ev"] != "-"]
    print("\nframes with face events (these trigger effects): %d" % len(trig))
    for e in sorted({k for x in trig for k in x["ev"].split("+")}):
        line("  during " + e, [x for x in trig if e in x["ev"].split("+")])

    # monitor light: does face brightness move together with the effect, and does the ratio follow brightness?
    lf = [x["luma"] for x in rows if x["fx"]]
    ln = [x["luma"] for x in rows if not x["fx"]]
    print("\nface brightness: effect running %.1f, no effect %.1f (0-255)" % (mean(lf), mean(ln)))
    if len(rows) > 10:
        try:
            print("correlation(luma, eye ratio) = %.2f" % st.correlation([x["luma"] for x in rows], [x["ratio"] for x in rows]))
        except st.StatisticsError:
            pass

    print("\nHow to read it:")
    print("- 'no hand near, effect running' clearly above 'no hand near, no effect': you (or the light) react to effects.")
    print("- 'hand near, no effect' already high: the raised hand disturbs the mesh, not the effect.")
    print("- high only during SURPRISE/BROW: the face event itself (a real widening) triggers the effect.")


if __name__ == "__main__":
    main()
