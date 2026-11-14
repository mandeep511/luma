#!/usr/bin/env python3
"""Turn a `:ml` logcat capture into the CPU baseline table.

Two input shapes are supported, and the script never invents a value:

1. `LumaIndex: perf bulk node=<node> items=<n> windowMs=<ms> perMin=<n> batch=<b>
   stage=<stage> n=<n> p50=<ms> p95=<ms> max=<ms> capped=<bool>`
   Written by `CpuStages` in a debug build (on by default there) every 30 s per bulk stream.
2. The debug bake-off lines (`LumaIndex: bakeoff asset=... cpuMs=... gpuMs=...` and
   `LumaIndex: bakeoff summary ...`), so a run of the existing acceleration harness can be folded
   into the same table without a second tool.

Usage:
  python tools/cpu-bench/summarize.py logcat.txt
  python tools/cpu-bench/summarize.py logcat.txt --out docs/research/cpu-baseline-2026-11-15.md
  python tools/cpu-bench/summarize.py --selftest

Anything the log does not contain is reported as UNMEASURED. `--selftest` checks the parser against a
synthetic log; it does not claim any device number.
"""

from __future__ import annotations

import argparse
import math
import re
import statistics
import sys
from dataclasses import dataclass, field

UNMEASURED = "UNMEASURED"

PERF_RE = re.compile(r"perf bulk node=(?P<node>\S+) items=(?P<items>\d+) windowMs=(?P<window>\d+)"
                     r"(?: perMin=(?P<per_min>\d+))?(?: batch=(?P<batch>\d+))?"
                     r" stage=(?P<stage>\S+) n=(?P<n>\d+) p50=(?P<p50>\d+) p95=(?P<p95>\d+)"
                     r" max=(?P<max>\d+) capped=(?P<capped>true|false)")
BAKEOFF_ASSET_RE = re.compile(r"bakeoff asset=(?P<asset>-?\d+) cosine=(?P<cos>[-\d.]+)"
                              r"(?: fullCosine=(?P<full>[-\d.]+))? cpuMs=(?P<cpu>\d+)"
                              r"(?: gpuMs=(?P<gpu>\d+))?")
BAKEOFF_SUMMARY_RE = re.compile(r"bakeoff summary (?P<body>.*)")


def percentile(values: list[int], q: float) -> int | None:
    """Nearest-rank, same definition as bakeoff/logcat.py and StageTimer.percentiles."""
    if not values:
        return None
    clean = sorted(values)
    if q == 0.5:
        return clean[len(clean) // 2]
    rank = max(0, math.ceil(q * len(clean)) - 1)
    return clean[min(rank, len(clean) - 1)]


@dataclass
class StageWindow:
    node: str
    items: int
    window_ms: int
    batch: int | None
    stage: str
    n: int
    p50: int
    p95: int
    peak: int
    capped: bool


@dataclass
class BakeOff:
    cpu_ms: list[int] = field(default_factory=list)
    gpu_ms: list[int] = field(default_factory=list)
    summary: dict[str, str] = field(default_factory=dict)


@dataclass
class Report:
    windows: list[StageWindow] = field(default_factory=list)
    bakeoff: BakeOff = field(default_factory=BakeOff)
    perf_lines: int = 0


def parse(text: str) -> Report:
    report = Report()
    for line in text.splitlines():
        m = PERF_RE.search(line)
        if m:
            report.perf_lines += 1
            report.windows.append(
                StageWindow(
                    node=m.group("node"),
                    items=int(m.group("items")),
                    window_ms=int(m.group("window")),
                    batch=int(m.group("batch")) if m.group("batch") else None,
                    stage=m.group("stage"),
                    n=int(m.group("n")),
                    p50=int(m.group("p50")),
                    p95=int(m.group("p95")),
                    peak=int(m.group("max")),
                    capped=m.group("capped") == "true",
                )
            )
            continue
        m = BAKEOFF_ASSET_RE.search(line)
        if m:
            report.bakeoff.cpu_ms.append(int(m.group("cpu")))
            if m.group("gpu"):
                report.bakeoff.gpu_ms.append(int(m.group("gpu")))
            continue
        m = BAKEOFF_SUMMARY_RE.search(line)
        if m:
            for token in m.group("body").split():
                if "=" in token:
                    k, _, v = token.partition("=")
                    report.bakeoff.summary[k] = v
    return report


def throughput_by_node(report: Report) -> dict[str, tuple[int, int, int | None]]:
    """node -> (items, wall_ms, batch) summed over that node's *largest* stage windows.

    Each window prints every stage it saw, so summing all rows would multiply the item count by the
    number of stages. The runner stage (`bulk.<node>.run`) is the per-node denominator.
    """
    out: dict[str, tuple[int, int, int | None]] = {}
    for w in report.windows:
        if w.stage != f"bulk.{w.node}.run":
            continue
        items, ms, batch = out.get(w.node, (0, 0, None))
        out[w.node] = (items + w.items, ms + w.window_ms, w.batch if batch is None else max(batch, w.batch or 0))
    return out


def stage_rows(report: Report) -> list[tuple[str, str, int, str, str, str]]:
    """(stage, n, capped) rows with the median and worst window percentile."""
    by_stage: dict[str, list[StageWindow]] = {}
    for w in report.windows:
        by_stage.setdefault(w.stage, []).append(w)
    rows = []
    for stage in sorted(by_stage):
        ws = by_stage[stage]
        p50 = statistics.median(w.p50 for w in ws)
        p95 = statistics.median(w.p95 for w in ws)
        worst = max(w.p95 for w in ws)
        n = sum(w.n for w in ws)
        capped = any(w.capped for w in ws)
        rows.append((stage, str(n), capped, f"{p50:.0f}", f"{p95:.0f}", f"{worst}"))
    return rows


def render(report: Report) -> str:
    lines: list[str] = []
    lines.append("| Stage | Samples | Median p50 (ms) | Median p95 (ms) | Worst p95 (ms) | Capped |")
    lines.append("|---|---|---|---|---|---|")
    rows = stage_rows(report)
    if rows:
        for stage, n, capped, p50, p95, worst in rows:
            lines.append(f"| `{stage}` | {n} | {p50} | {p95} | {worst} | {'yes' if capped else 'no'} |")
    else:
        lines.append(f"| {UNMEASURED} | - | - | - | - | - |")

    lines.append("")
    lines.append("| Node | Items | Wall (ms) | Images/min | Claimed batch |")
    lines.append("|---|---|---|---|---|")
    tput = throughput_by_node(report)
    if tput:
        for node in sorted(tput):
            items, ms, batch = tput[node]
            per_min = (items * 60_000 // ms) if ms else None
            lines.append(
                f"| `{node}` | {items} | {ms} | {per_min if per_min is not None else UNMEASURED} | "
                f"{batch if batch is not None else UNMEASURED} |"
            )
    else:
        lines.append(f"| {UNMEASURED} | - | - | - | - |")

    bo = report.bakeoff
    lines.append("")
    lines.append("| Bake-off | p50 (ms) | p95 (ms) | n |")
    lines.append("|---|---|---|---|")
    if bo.cpu_ms:
        lines.append(
            f"| CPU per photo | {percentile(bo.cpu_ms, 0.5)} | {percentile(bo.cpu_ms, 0.95)} | "
            f"{len(bo.cpu_ms)} |"
        )
    else:
        lines.append(f"| CPU per photo | {UNMEASURED} | {UNMEASURED} | 0 |")
    if bo.gpu_ms:
        lines.append(
            f"| GPU per photo | {percentile(bo.gpu_ms, 0.5)} | {percentile(bo.gpu_ms, 0.95)} | "
            f"{len(bo.gpu_ms)} |"
        )
    if bo.summary:
        lines.append("")
        lines.append("Summary line: `" + " ".join(f"{k}={v}" for k, v in sorted(bo.summary.items())) + "`")
    if not report.perf_lines:
        lines.append("")
        lines.append(
            "No `perf bulk` lines in this capture: the CPU stage trace was off or no bulk window ran. "
            "Per-stage data is UNMEASURED for this log."
        )
    return "\n".join(lines)


SYNTHETIC = """\
11-15 03:00:00.000 100 100 I LumaIndex: perf bulk node=embed.image items=32 windowMs=30000 perMin=64 batch=16 stage=bulk.embed.image.run n=32 p50=184 p95=210 max=260 capped=false
11-15 03:00:00.000 100 100 I LumaIndex: perf bulk node=embed.image items=32 windowMs=30000 perMin=64 batch=16 stage=embed.image.decode n=32 p50=9 p95=31 max=44 capped=false
11-15 03:00:00.000 100 100 I LumaIndex: perf bulk node=embed.image items=32 windowMs=30000 perMin=64 batch=16 stage=embed.image.invoke n=32 p50=171 p95=196 max=240 capped=false
11-15 03:00:30.000 100 100 I LumaIndex: perf bulk node=embed.image items=31 windowMs=30000 perMin=62 batch=16 stage=bulk.embed.image.run n=31 p50=190 p95=215 max=265 capped=false
11-15 03:00:30.000 100 100 I LumaIndex: perf bulk node=embed.image items=31 windowMs=30000 perMin=62 batch=16 stage=embed.image.invoke n=31 p50=180 p95=205 max=250 capped=false
11-15 03:01:00.000 100 100 I LumaIndex: perf bulk node=ocr.latin items=8 windowMs=30000 perMin=16 batch=16 stage=bulk.ocr.latin.run n=8 p50=910 p95=1040 max=1200 capped=false
11-15 03:01:00.000 100 100 I LumaIndex: perf bulk node=ocr.latin items=8 windowMs=30000 perMin=16 batch=16 stage=ocr.latin.engine n=8 p50=225 p95=260 max=300 capped=false
11-15 02:20:46.625 2 2 I LumaIndex: bakeoff asset=7312 cosine=0.9988 fullCosine=0.9985 cpuMs=22467 gpuMs=2274
11-15 02:20:46.626 2 2 I LumaIndex: bakeoff asset=7111 cosine=0.9969 fullCosine=0.9966 cpuMs=24432 gpuMs=3768
11-15 02:20:46.633 2 2 I LumaIndex: bakeoff summary n=2 meanCosine=0.9970 cpuMsPerPhoto=23449 cpuP95Ms=24432
"""


def selftest() -> int:
    report = parse(SYNTHETIC)
    assert report.perf_lines == 7, report.perf_lines
    tput = throughput_by_node(report)
    assert set(tput) == {"embed.image", "ocr.latin"}, tput
    items, ms, batch = tput["embed.image"]
    assert (items, ms) == (63, 60_000), (items, ms)
    assert batch == 16
    assert items * 60_000 // ms == 63
    stages = {r[0]: r for r in stage_rows(report)}
    # Median of the two invoke windows: p50 (171,180) -> 175.5, p95 (196,205) -> 200.5.
    assert stages["embed.image.invoke"][3] == "176", stages["embed.image.invoke"]
    assert stages["embed.image.invoke"][4] == "200", stages["embed.image.invoke"]
    assert stages["embed.image.invoke"][5] == "205", stages["embed.image.invoke"]
    assert percentile([1, 2, 3, 4, 5, 6, 7, 8, 9, 10], 0.95) == 10
    assert percentile([1, 2, 3, 4, 5, 6, 7, 8, 9, 10], 0.5) == 6
    assert percentile([5], 0.95) == 5
    assert report.bakeoff.cpu_ms == [22467, 24432]
    assert percentile(report.bakeoff.cpu_ms, 0.5) == 24432
    assert report.bakeoff.summary["meanCosine"] == "0.9970"
    table = render(report)
    assert "embed.image.invoke" in table
    assert "UNMEASURED" not in table
    empty = render(parse("nothing here"))
    assert empty.count("UNMEASURED") >= 4, empty
    print("selftest OK")
    return 0


def main(argv: list[str]) -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("log", nargs="?", help="logcat capture to parse")
    ap.add_argument("--out", help="write the table to this file instead of stdout")
    ap.add_argument("--selftest", action="store_true")
    args = ap.parse_args(argv)
    if args.selftest:
        return selftest()
    if not args.log:
        ap.print_help()
        return 2
    with open(args.log, encoding="utf-8", errors="replace") as fh:
        report = parse(fh.read())
    table = render(report)
    if args.out:
        with open(args.out, "w", encoding="utf-8", newline="\n") as fh:
            fh.write(table + "\n")
        print(f"wrote {args.out}")
    else:
        print(table)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
