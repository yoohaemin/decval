# This Source Code Form is subject to the terms of the Mozilla Public
# License, v. 2.0. If a copy of the MPL was not distributed with this
# file, You can obtain one at http://mozilla.org/MPL/2.0/.

"""Blocking compiler and runtime checks outside normal incremental builds."""

import re
import subprocess as sp

from harness import JAVA, LIB, Session, setup, source


def wide(n):
    code = re.sub(
        r"def f(\d+): DirectAccess.Loader\[Int\] = \?\?\?",
        r"def f\1: DirectAccess.Loader[Int] = Data.read(\1)",
        source(n),
    )
    assert "???" not in code
    # Keep the assertions themselves below the JVM method size limit.
    checks = []
    for start in range(0, n, 128):
        body = "\n".join(
            f"assert(x.f{i} == {i})" for i in range(start, min(start + 128, n))
        )
        checks.append(f"def check{start}(x:S[Resolved]):Unit = {{\n{body}\n}}")
    calls = "\n".join(f"check{i}(loaded.value)" for i in range(0, n, 128))
    return (
        code
        + """
object Data {
  val cell = nativeModel.cell[Int]("fixed")
  val loader = cell.load(cell.source[Resolved](Right(0)))
  def read(i: Int) = loader.map(_ => i)
}
object Test {
"""
        + "\n".join(checks)
        + f"""
  def main(args:Array[String]):Unit = {{
    val p = Use.x0
    val names = Vector.tabulate({n})(i => "f"+i)
    assert(p.declarations.map(_.field) == names)
    val loaded = p.direct().toOption.get
    assert(loaded.resolutions.map(_.declaration.field) == names)
    {calls}
  }}
}}
"""
    )


def enum(n):
    labels = ", ".join(f"K{i}" for i in range(n))
    return f"""package decval.audit
import decval.*
enum Item {{ case {labels} }}
object Test {{
  def main(args:Array[String]):Unit = {{
    val d = jsonModel.enumOf[Item]
    Item.values.foreach(i => assert(d.decode(jsonModel.StringValue(i.toString)) == Right(i)))
    assert(d.decode(jsonModel.StringValue("unknown")) ==
      Left(DecodeError.Invalid("string is not one of: {labels}")))
  }}
}}
"""


def check():
    setup()
    s = Session("limits")
    try:
        for make, sizes in [(enum, [30, 31, 100]), (wide, [2000, 5000])]:
            for n in sizes:
                key = make.__name__ + str(n)
                if not s.run(key, make(n), 0, ("-Xcheck-macros",)):
                    raise RuntimeError((s.root / "compiler.log").read_text()[-3000:])
                sp.run(
                    JAVA
                    + [
                        "-cp",
                        str(s.root / (key + "-0")) + ":" + LIB,
                        "decval.audit.Test",
                    ],
                    check=True,
                )
    finally:
        s.close()


if __name__ == "__main__":
    check()
