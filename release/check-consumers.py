# This Source Code Form is subject to the terms of the Mozilla Public
# License, v. 2.0. If a copy of the MPL was not distributed with this
# file, You can obtain one at http://mozilla.org/MPL/2.0/.

"""Compile outside the build, using only the dependencies a reader would resolve."""

import json
import re
import shutil
import subprocess as sp
import sys
from functools import cache
from pathlib import Path

sys.path.insert(0, str(Path("benchmarks").resolve()))
from harness import JAVA, OUT, Session, setup

repo = OUT / "maven"


def stage():
    for manifest in Path("out").glob("*/publishArtifacts.json"):
        bundle = json.loads(manifest.read_text())["value"]
        meta = bundle["meta"]
        target = repo / "com/yoohaemin" / meta["id"] / meta["version"]
        target.mkdir(parents=True)
        for ref, name in bundle["payload"]:
            if name.endswith((".pom", meta["version"] + ".jar")):
                shutil.copyfile(Path("out") / ref.split(":$MILL_OUT/")[1], target / name)
    return meta["version"]  # check-publication.py enforces one version


@cache
def classpath(version, modules):
    coords = [f"com.yoohaemin:decval-{m}_3:{version}" for m in modules]
    cp = sp.check_output(
        ["cs", "fetch", "--classpath", "--no-default", "-r", repo.as_uri(), "-r", "central", *coords],
        text=True,
    ).strip()
    for m in modules:
        jar = f"decval-{m}_3-{version}.jar"
        if not any(Path(p).is_relative_to(repo) and Path(p).name == jar for p in cp.split(":")):
            sys.exit(f"Did not resolve {jar} from the local bundle")
    return cp


def compile_consumer(key, code, cp):
    session = Session(key)
    try:
        if not session.run(key, code, 0, cp=cp):
            sys.exit((session.root / "compiler.log").read_text())
        return session.root / (key + "-0")
    finally:
        session.close()


def smoke_check(version):
    integrations = ("zio", "cats")
    runtime = classpath(version, integrations)
    classes = compile_consumer("consumer", Path("release/Consumer.scala").read_text(), runtime)
    sp.run(JAVA + ["-cp", f"{classes}:{runtime}", "outside.Consumer"], check=True)


def example_pages():
    yield Path("README.md"), ("core",)
    yield Path("docs/getting-started.md"), ("core",)
    for page in sorted(Path("docs/cookbook").glob("*.md")):
        if page.stem == "index":
            continue
        advertised = re.search(r"\[([^\]]*decval-[^\]]+)\]\(\.\./reference/modules\)", page.read_text())
        if not advertised:
            sys.exit(f"Missing module list in {page}")
        yield page, tuple(re.findall(r"decval-([a-z]+)", advertised[1]))


def check_examples(version):
    session = Session("examples")
    try:
        for page, modules in example_pages():
            text = page.read_text()
            code = "\n".join(re.findall(r"(?ms)^```scala\n(.*?)^```", text))
            source = "package outside\nobject Recipe {\n" + code + "\n}\n"
            if not code or not session.run(page.stem, source, 0, cp=classpath(version, modules)):
                sys.exit(f"{page}: " + (session.root / "compiler.log").read_text())
    finally:
        session.close()


if __name__ == "__main__":
    setup()
    version = stage()
    smoke_check(version)
    check_examples(version)
