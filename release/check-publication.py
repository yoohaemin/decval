# This Source Code Form is subject to the terms of the Mozilla Public
# License, v. 2.0. If a copy of the MPL was not distributed with this
# file, You can obtain one at http://mozilla.org/MPL/2.0/.

"""Check the exact bundles Mill will send to Maven Central."""

import json
import os
import re
import subprocess
import sys
from pathlib import Path
from xml.etree import ElementTree

modules = "core typesafe jsoniter storage management zio zquery cats fetch".split()
expected = {f"decval-{name}_3" for name in modules}
pins = dict(re.findall(r'^val (\w+Version) = "([^"]+)"', Path("build.mill").read_text(), re.M))
zio = ("dev.zio", "zio_3", pins["zioVersion"])
cats = ("org.typelevel", "cats-effect_3", pins["catsEffectVersion"])
external = {
    "zio": [zio],
    "cats": [cats],
    "zquery": [zio, ("dev.zio", "zio-query_3", pins["zioQueryVersion"])],
    "fetch": [cats, ("com.47deg", "fetch_3", pins["fetchVersion"])],
    "typesafe": [("com.typesafe", "config", "1.4.10")],
    "jsoniter": [("com.github.plokhotnyuk.jsoniter-scala", "jsoniter-scala-core_3", "2.45.0")],
}


def check_dependencies(pom, name, version):
    module = name.removeprefix("decval-").removesuffix("_3")
    required = [("org.scala-lang", "scala-library", pins["scala3Version"])]
    if module != "core":
        required.append(("com.yoohaemin", "decval-core_3", version))
    if module == "management":
        required.append(("com.yoohaemin", "decval-storage_3", version))
    required.extend(external.get(module, []))
    actual = []
    for dep in pom.findall("{*}dependencies/{*}dependency"):
        if dep.findtext("{*}scope", "compile") != "compile" or dep.findtext("{*}optional", "false") != "false":
            sys.exit(f"Unexpected dependency scope in {name}")
        actual.append(tuple(dep.findtext("{*}" + key, "") for key in ("groupId", "artifactId", "version")))
    if sorted(actual) != sorted(required):
        sys.exit(f"Incorrect dependencies for {name}: expected {required}, got {actual}")


found = set()
versions = set()

for manifest in Path("out").glob("*/publishArtifacts.json"):
    bundle = json.loads(manifest.read_text())["value"]
    meta = bundle["meta"]
    name, version = meta["id"], meta["version"]
    if name in found or meta["group"] != "com.yoohaemin":
        sys.exit(f"Unexpected coordinates in {manifest}")
    found.add(name)
    versions.add(version)
    # Mill 1.4 uses relocatable PathRefs rooted at the build output directory.
    files = {}
    for ref, filename in bundle["payload"]:
        _, marker, relative = ref.partition(":$MILL_OUT/")
        if not marker:
            sys.exit(f"Unexpected artifact path in {manifest}: {ref}")
        files[filename] = manifest.parent.parent / relative
    prefix = f"{name}-{version}"
    for suffix in (".pom", ".jar", "-sources.jar", "-javadoc.jar"):
        if not files[prefix + suffix].stat().st_size:
            sys.exit(f"Empty artifact for {name}{suffix}")
    pom = ElementTree.parse(files[prefix + ".pom"])
    check_dependencies(pom, name, version)
    for key, value in (("groupId", meta["group"]), ("artifactId", name), ("version", version)):
        if pom.findtext("{*}" + key) != value:
            sys.exit(f"Incorrect {key} in {name}")
    for key in ("name", "description", "url", "licenses/license", "scm", "developers/developer"):
        if pom.find("/".join("{*}" + part for part in key.split("/"))) is None:
            sys.exit(f"Missing {key} in {name}")

if found != expected or len(versions) != 1:
    sys.exit(f"Unexpected modules or versions: {found ^ expected}, {versions}")
version = versions.pop()
if os.environ.get("DECVAL_SNAPSHOT") == "true":
    sha = subprocess.check_output(["git", "rev-parse", "HEAD"], text=True).strip()
    if not re.fullmatch(rf".+\+\d+-{sha[:8]}-SNAPSHOT", version):
        sys.exit(f"Refusing to publish {version} as a snapshot of {sha}")
# Keep the copyable installation snippets in sync even on untagged builds.
guide = Path("docs/getting-started.md").read_text()
modules = Path("docs/reference/modules.md").read_text()
coordinate = r'com\.yoohaemin::decval-core:([^"]+)'
example_version = re.search(coordinate, guide).group(1)
if re.findall(coordinate, Path("README.md").read_text()) != [example_version]:
    sys.exit("README dependency disagrees with Getting Started")
tracker = Path("docs/public/FlightTracker.sc").read_text()
if re.findall(coordinate, tracker) != [example_version]:
    sys.exit("Flight tracker dependency disagrees with Getting Started")
if re.findall(coordinate, modules) != [example_version, example_version] or (
    f'"decval-core" % "{example_version}"' not in modules
):
    sys.exit("Installation snippets disagree with Getting Started")
if len(sys.argv) > 1 and version != example_version:
    sys.exit(f"Documentation specifies {example_version}, releasing {version}")
if len(sys.argv) > 1 and sys.argv[1] != "v" + version:
    sys.exit(f"Release tag does not match bundle version {version}")
print(f"Verified {len(found)} com.yoohaemin modules at {version}")
