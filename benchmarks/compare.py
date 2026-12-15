# This Source Code Form is subject to the terms of the Mozilla Public
# License, v. 2.0. If a copy of the MPL was not distributed with this
# file, You can obtain one at http://mozilla.org/MPL/2.0/.

"""Compile matched consumers against two already-built checkouts."""

import csv
import os
import statistics
import sys
from pathlib import Path

from harness import LIB, OUT, Session, paths, setup, source


def compare(base):
    setup()
    libraries = {
        "base": paths("zioRuntime/test/compileClasspath.json", base),
        "candidate": LIB,
    }
    cases = {
        "flat100": source(100),
        "flat1000": source(1000),
        "nested": source(5, depth=1, width=20),
        "mixed": source(500, kind="mixed"),
        "repeat20": source(100, repeats=20),
        "shared20": source(100, "shared", repeats=20),
        "views": source(520, "views", 130),
    }
    s = Session("compare")
    try:
        for i in range(5):
            for case, code in cases.items():
                for version in list(libraries)[:: 1 if i % 2 else -1]:
                    if not s.run(f"{case}-{version}", code, i, cp=libraries[version]):
                        raise RuntimeError(
                            (s.root / "compiler.log").read_text()[-2000:]
                        )
    finally:
        s.close()
    with s.csv.open() as f:
        rows = [r for r in csv.DictReader(f) if r["round"] != "0"]
    lines = [
        "| Fixture | ms | MiB allocated | Classes | Class bytes |",
        "|---|---:|---:|---:|---:|",
    ]
    for case in cases:
        cells = []
        for metric, threshold in [
            ("ms", 1.15),
            ("allocMiB", 1.10),
            ("classes", None),
            ("bytes", None),
        ]:
            a, b = [
                statistics.median(
                    int(r[metric]) for r in rows if r["case"] == case + "-" + version
                )
                for version in libraries
            ]
            if threshold and b > a * threshold:
                print(f"::warning::{case} {metric} increased from {a} to {b}")
            cells.append(f"{a:g} → {b:g}")
        lines.append("| " + case + " | " + " | ".join(cells) + " |")
    report = "\n".join(lines) + "\n"
    print(report)
    (OUT / "comparison.md").write_text(report)
    if summary := os.environ.get("GITHUB_STEP_SUMMARY"):
        with open(summary, "a") as f:
            print("### Median consumer compilation, baseline → candidate\n", file=f)
            print(report, file=f)


if __name__ == "__main__":
    compare(Path(sys.argv[1]).resolve())
