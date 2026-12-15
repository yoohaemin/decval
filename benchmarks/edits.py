# This Source Code Form is subject to the terms of the Mozilla Public
# License, v. 2.0. If a copy of the MPL was not distributed with this
# file, You can obtain one at http://mozilla.org/MPL/2.0/.

"""Measure real Zinc invalidations inside a throwaway Mill build."""

import json
import re
import shutil
import subprocess as sp
import time

from harness import LIB, OUT, ROOT, source


def measure():
    project = OUT / "incremental"
    project.mkdir(exist_ok=False)
    for file in ["mill", ".mill-version"]:
        shutil.copy(ROOT / file, project / file)
    libs = ",".join(
        "PathRef(os.Path(" + json.dumps(p) + "))"
        for p in LIB.split(":")
        if "/scala-library/" not in p
    )
    scala = re.search(
        r'val scala3Version = "([^"]+)"', (ROOT / "build.mill").read_text()
    ).group(1)
    (project / "build.mill").write_text(
        """package build
import mill.*
import mill.scalalib.*
object bench extends ScalaModule:
  def scalaVersion = """
        + json.dumps(scala)
        + """
  def unmanagedClasspath = Task { Seq("""
        + libs
        + """) }
"""
    )
    folder = project / "bench/src"
    folder.mkdir(parents=True)

    def write(name, text):
        file = folder / (name + ".scala")
        if not file.exists() or file.read_text() != text:
            file.write_text(text)

    def compile_case(case, edit, i):
        def stamps():
            return {
                f.name: f.stat().st_mtime_ns
                for f in (project / "out/bench/compile.dest/classes/decval/audit").glob(
                    "*.class"
                )
            }

        before = stamps()
        start = time.perf_counter()
        out = sp.run(
            ["./mill", "-j", "4", "bench.compile"],
            check=False,
            cwd=project,
            stdout=sp.PIPE,
            stderr=sp.STDOUT,
            text=True,
        )
        duration = round(1000 * (time.perf_counter() - start))
        (project / f"{case}-{edit}-{i}.log").write_text(out.stdout)
        if out.returncode:
            raise ValueError(out.stdout[:800])
        changed = [
            name for name, mtime in stamps().items() if before.get(name) != mtime
        ]
        if i > 0 and edit == "consumer":
            assert "Use$.class" not in changed and "Consumer$.class" in changed, changed
        if edit == "signature":
            assert "Use$.class" in changed, changed
        print(
            f"{case},{edit},{i},{duration},{len(changed)},{int('Use$.class' in changed)}",
            flush=True,
        )

    print("case,edit,round,wallMs,rewrittenClasses,derivationRewritten")
    for case, args in [("plan", (420, "plan", 7)), ("views", (520, "views", 130))]:
        text = source(*args)
        head = "package decval.audit\nimport decval.*\n"
        shape, b = text.split("class B extends ")
        b, use = b.split("object Use")

        def inputs(x, y, z, shape=shape, head=head, b=b, use=use):
            write("Shape", shape.replace(" f0:", f" f0_{x}:"))
            write(
                "Blueprint",
                head
                + "class B extends "
                + b.replace(" f0:", f" f0_{x}:").replace(
                    "???", f'throw new Exception("{y}")', 1
                ),
            )
            write(
                "Consumer",
                head
                + "object Consumer { def first(s:S[Resolved])=s.f1+"
                + str(z)
                + " }",
            )
            write("Derive", head + "object Use" + use)

        x = y = z = 0
        inputs(x, y, z)
        compile_case(case, "initial", 0)
        for i in range(2):
            for change in ["noop", "consumer", "body", "signature"]:
                x += change == "signature"
                y += change == "body"
                z += change == "consumer"
                inputs(x, y, z)
                compile_case(case, change, i)


if __name__ == "__main__":
    measure()
