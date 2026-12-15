# This Source Code Form is subject to the terms of the Mozilla Public
# License, v. 2.0. If a copy of the MPL was not distributed with this
# file, You can obtain one at http://mozilla.org/MPL/2.0/.

"""Run from the repo root after ./mill --no-server zioRuntime.test.compile."""

import json
import os
import subprocess as sp
import tempfile
import time
from pathlib import Path

if not __debug__:
    raise RuntimeError("Run without -O so benchmark checks execute")

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent
OUT = Path(tempfile.mkdtemp(prefix="macro-", dir=ROOT / "out"))


def paths(file, root=ROOT):
    result = []
    for ref in json.loads((root / "out" / file).read_text())["value"]:
        p = (
            ref.split(":")[-1]
            .replace("$MILL_OUT", str(root / "out"))
            .replace("$WORKSPACE", str(root))
            .replace(
                "$COURSIER",
                str(
                    Path(
                        os.getenv("COURSIER_CACHE", Path.home() / ".cache/coursier/v1")
                    )
                ),
            )
        )
        if Path(p).exists():
            result.append(p)
    return ":".join(result)


COMP = paths("core/test/scalaCompilerClasspath.json")
LIB = paths("zioRuntime/test/compileClasspath.json")
JAVA = ["java", "-Xmx4g", "-Xss4m", "-XX:ActiveProcessorCount=4", "-XX:+UseParallelGC"]


def setup():
    print("Results", OUT, flush=True)
    sp.run(["javac", "-cp", COMP, "-d", OUT, HERE / "Driver.java"], check=True)


def source(n, mode="plan", parents=0, repeats=1, kind="def", depth=0, width=1):
    """One compilation unit. The shape and blueprint stay fixed across controls."""
    z = mode == "views"
    loader = "ZIOAccess.Loader" if z else "DirectAccess.Loader"
    header = "package decval.audit\nimport decval.*\n"
    fields = range(n)
    types = ["Int", "String", "Boolean", "Long"] if kind == "mixed" else ["Int"]

    def ty(i):
        return types[i % len(types)]

    def member(i):
        return "val" if kind == "val" or (kind == "mixed" and i % 3 == 1) else "def"

    def shape(name, ids, extra=""):
        return (
            "trait "
            + name
            + "[F[+_]] {\n"
            + "".join(f"{member(i)} f{i}: F[{ty(i)}]\n" for i in ids)
            + extra
            + "}\n"
        )

    if parents:
        names = [f"Part{i}" for i in range(parents)]
        for i, name in enumerate(names):
            header += shape(name, range(i * n // parents, (i + 1) * n // parents))
        header += (
            "trait S[F[+_]] extends " + " with ".join(x + "[F]" for x in names) + "\n"
        )
    else:
        header += shape("S", fields)
    methods = "".join(f"{member(i)} f{i}: {loader}[{ty(i)}] = ???\n" for i in fields)
    header += f"class B extends S[{loader}] {{\n" + methods + "}\n"
    bp = "new B"
    root = "S"
    for d in range(depth):
        name = f"Group{d}"
        header += shape(
            name, [], "".join(f"def g{i}: {root}[F]\n" for i in range(width))
        )
        header += (
            f"class B{d} extends {name}[{loader}] {{\n"
            + "".join(f"def g{i}: {root}[{loader}] = {bp}\n" for i in range(width))
            + "}\n"
        )
        root, bp = name, f"new B{d}"
    expr = f"LoadPlan.of[{root}](bp)"
    if mode == "views":
        expr = "ZIOAccess.views[S](bp)"
    result = f"object Use {{ def bp = {bp}\n"
    if mode == "shared":
        result += "def derive(bp:B) = " + expr + "\n"
        expr = "derive(bp)"
    result += "".join(f"def x{i} = {expr}\n" for i in range(repeats))
    return header + result + "}\n"


class Session:
    def __init__(self, name):
        self.root = OUT / name
        self.root.mkdir(exist_ok=True)
        self.vm = None
        self.csv = self.root / "samples.csv"
        self.csv.write_text(
            "case,round,status,ms,allocMiB,peakMiB,classes,bytes,startupMs\n"
        )

    def close(self):
        if self.vm:
            self.vm.stdin.close()
            self.vm.wait()
            self.vm.stdout.close()
            self.vm = None

    def run(self, key, code, rep, opts=(), cp=LIB):
        dest = self.root / (key + "-" + str(rep))
        dest.mkdir()
        src = dest / "Case.scala"
        src.write_text(code)
        startup = 0
        if self.vm is None:
            start = time.perf_counter()
            with open(self.root / "compiler.log", "a") as log:
                self.vm = sp.Popen(
                    JAVA + ["-cp", COMP + ":" + str(OUT), "Driver"],
                    stdin=sp.PIPE,
                    stdout=sp.PIPE,
                    stderr=log,
                    text=True,
                )
            assert self.vm.stdout.readline().strip() == "ready"
            startup = round(1000 * (time.perf_counter() - start))
        args = [
            "-color:never",
            "-no-indent",
            "-old-syntax",
            "-cp",
            cp,
            "-d",
            str(dest),
            *opts,
            str(src),
        ]
        self.vm.stdin.write("\t".join(args) + "\n")
        self.vm.stdin.flush()
        row = self.vm.stdout.readline().strip() or "crash,0,0,0"
        files = list(dest.rglob("*.class"))
        line = f"{key},{rep},{row},{len(files)},{sum(x.stat().st_size for x in files)},{startup}"
        print(line, flush=True)
        with self.csv.open("a") as output:
            print(line, file=output)
        if not row.startswith("ok,"):
            self.close()
        return row.startswith("ok,")
