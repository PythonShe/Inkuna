#!/usr/bin/env python3
"""Compares the Android and iOS shell benchmarks on one scale.

    scripts/shell-parity.py --android DIR [DIR ...] --ios DIR [DIR ...]

DIRs are result directories from scripts/android-benchmark.sh
(apps/android/benchmark/results/<label>) and scripts/ios-benchmark.sh
(apps/ios/benchmark-results/<label>). With several runs per shell, each cell
takes the run with the least late time: noise on a shared host only adds.

Frames: both suites drive the same interactions, so the comparison is the
time frames spent past their deadline per iteration of a scenario, and how
many frames were late. Android's figures come from Macrobenchmark's
per-frame frameOverrunMs (the emulator panel runs at 120 Hz); iOS's from
the app's display-link monitor (PerfSignposts), which sees main-thread
hitches only, on a simulator that refreshes at 60 Hz. Android is therefore
also shown against a 60 Hz deadline: a frame that overran its 120 Hz slot
by less than one more refresh would have made a 60 Hz one.

Overrun counts everything after the app's work too: on the emulator a
frame can wait 150+ ms in eglSwapBuffers on the host GPU's translation,
and the next frame queues behind it. A display link sees none of that
(the simulator renders with native Metal). The like-for-like column is
therefore Android's own work per frame (frameDurationCpuMs: UI thread plus
RenderThread, still a superset of the main thread iOS's monitor sees)
against the same 60 Hz budget.

Startup: both shells log launch_to_app_ms (process start to the first app
code) and launch_to_content_ms (to the first frame with Tonight's content).
Content minus app is the part each shell's own code owns; the rest is the
platform's process spawn and loader.
"""
import argparse
import json
import pathlib
import re
import statistics

SCENARIOS = [
    # (label, Android benchmark, iOS test, iOS interval, intervals per iteration)
    ("Library scroll (6 flings)", "libraryScroll", "testLibraryScroll", "LibraryScroll", 6),
    ("Tab switch (8 switches)", "tabSwitch", "testTabSwitch", "TabSwitch", 8),
    ("Detail push/pop (3 rounds)", "bookDetailPushPop", "testBookDetailPushPop", "NavigationTransition", 6),
    ("Page turns, Latin (15)", "readerPageTurnsLatin", "testReaderPageTurnsLatin", "PageTurn", 15),
    ("Page turns, CJK (15)", "readerPageTurnsCjk", "testReaderPageTurnsCjk", "PageTurn", 15),
]
SLOT_120 = 1000 / 120
SLOT_60 = 1000 / 60


def android_frames(run_dir):
    found = next(pathlib.Path(run_dir).glob("*benchmarkData.json"), None)
    if found is None:
        return {}
    data = json.loads(found.read_text())
    out = {}
    for bench in data["benchmarks"]:
        sampled = bench.get("sampledMetrics", {})
        overruns = sampled.get("frameOverrunMs", {}).get("runs")
        if not overruns:
            continue
        cpus = sampled.get("frameDurationCpuMs", {}).get("runs") or [[] for _ in overruns]
        rows = []
        for run, cpu in zip(overruns, cpus):
            rows.append({
                "late120": sum(o > 0 for o in run),
                "hitch120": sum(max(o, 0) for o in run),
                "late60": sum(o > SLOT_120 for o in run),
                "hitch60": sum(max(o - SLOT_120, 0) for o in run),
                "lateCpu": sum(c > SLOT_60 for c in cpu),
                "hitchCpu": sum(max(c - SLOT_60, 0) for c in cpu),
                "frames": len(run),
            })
        out[bench["name"]] = rows
    return out


def ios_frames(run_dir, test, interval, per_iteration):
    path = pathlib.Path(run_dir) / f"frames-{test}.txt"
    if not path.exists():
        return None
    lines = [l for l in path.read_text().splitlines() if f"name={interval} " in l]
    values = [dict(re.findall(r"(\w+)=([\d.]+)", l)) for l in lines]
    chunks = [values[i:i + per_iteration] for i in range(0, len(values), per_iteration)]
    # XCTest's first iteration is a warm-up its own metrics discard.
    chunks = [c for c in chunks[1:] if len(c) == per_iteration]
    return [{
        "late60": sum(int(v["late"]) for v in c),
        "hitch60": sum(float(v["hitch_ms"]) for v in c),
        "frames": sum(int(v["frames"]) for v in c),
        "hz": float(c[0]["hz"]),
    } for c in chunks]


def median(rows, key):
    return statistics.median(r[key] for r in rows) if rows else float("nan")


def launches(run_dir):
    path = pathlib.Path(run_dir) / "launch.txt"
    if not path.exists():
        return None
    # Each launch logs its app line first; a launch that never reached
    # content (killed early) leaves an app line with no partner.
    pairs, pending = [], None
    for line in path.read_text().split():
        name, value = line.split("=")
        if name == "launch_to_app_ms":
            pending = float(value)
        elif pending is not None:
            pairs.append((pending, float(value)))
            pending = None
    if not pairs:
        return None
    return {
        "app": statistics.median(a for a, _ in pairs),
        "content": statistics.median(c for _, c in pairs),
        "own": statistics.median(c - a for a, c in pairs),
        "n": len(pairs),
    }


def best(runs, key):
    runs = [r for r in runs if r]
    return min(runs, key=lambda r: median(r, key)) if runs else None


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--android", nargs="+", required=True)
    parser.add_argument("--ios", nargs="+", required=True)
    args = parser.parse_args()

    android = [android_frames(d) for d in args.android]
    print("Frames: median per iteration; late frames, and time past the deadline in ms")
    print("| Scenario | Android overrun, 120 Hz | Android overrun, 60 Hz | Android work over 60 Hz budget | iOS sim, 60 Hz |")
    print("|---|---|---|---|---|")
    for label, a_name, i_test, i_interval, per in SCENARIOS:
        a = best([run.get(a_name) for run in android], "hitch60")
        a_cpu = best([run.get(a_name) for run in android], "hitchCpu")
        i = best([ios_frames(d, i_test, i_interval, per) for d in args.ios], "hitch60")
        cell = lambda rows, late, hitch: (
            f"{median(rows, late):.0f} late, {median(rows, hitch):.1f} ms (of {median(rows, 'frames'):.0f})"
            if rows else "-")
        print(f"| {label} | {cell(a, 'late120', 'hitch120')} | {cell(a, 'late60', 'hitch60')} "
              f"| {cell(a_cpu, 'lateCpu', 'hitchCpu')} | {cell(i, 'late60', 'hitch60')} |")

    print()
    print("Startup: median ms from process start")
    print("| Shell | to app code | to content | content minus app code | launches |")
    print("|---|---|---|---|---|")
    for name, dirs in (("Android", args.android), ("iOS", args.ios)):
        found = [l for l in (launches(d) for d in dirs) if l]
        if not found:
            print(f"| {name} | - | - | - | 0 |")
            continue
        l = min(found, key=lambda x: x["content"])
        print(f"| {name} | {l['app']:.0f} | {l['content']:.0f} | {l['own']:.0f} | {l['n']} |")


if __name__ == "__main__":
    main()
