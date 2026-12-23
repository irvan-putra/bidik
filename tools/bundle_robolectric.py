#!/usr/bin/env python3
"""Build the offline directory of Robolectric artifacts from what the build has resolved.

Robolectric downloads the Android framework jars it runs against at test time. When the
system property `robolectric.dependency.dir` is set it looks for them in that directory
instead, named `<artifactId>-<version>[-classifier].jar`, and throws if one is missing.

This script fills that directory from artifacts the project has already resolved, so the
list cannot go stale when Robolectric or an SDK level changes, and nothing is listed by
hand:

  * Gradle's module cache: ~/.gradle/caches/modules-2/files-2.1/org.robolectric/**
  * Maven's local repository: ~/.m2/repository/org/robolectric/**

Both layouts name the files exactly the way Robolectric asks for them, so the copy keeps
the file name. Run it after a test run with the network up, which is what fills those
caches with the current set.

    python3 tools/bundle_robolectric.py --out build/robolectric-bundle
"""

import argparse
import pathlib
import shutil
import sys

GROUP = "org.robolectric"
GROUP_PATH = GROUP.replace(".", "/")


def sources(home: pathlib.Path) -> list[pathlib.Path]:
    """Directories that hold artifacts of Robolectric's group."""
    roots = [
        home / ".gradle/caches/modules-2/files-2.1" / GROUP,
        home / ".m2/repository" / GROUP_PATH,
    ]
    return [root for root in roots if root.is_dir()]


def collect(roots: list[pathlib.Path]) -> dict[str, pathlib.Path]:
    """File name -> path, for every jar under the group's directories."""
    found: dict[str, pathlib.Path] = {}
    for root in roots:
        for jar in sorted(root.rglob("*.jar")):
            if jar.is_file():
                found.setdefault(jar.name, jar)
    return found


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument(
        "--out", default="build/robolectric-bundle", help="bundle directory"
    )
    parser.add_argument(
        "--home", default=str(pathlib.Path.home()), help="home directory to read"
    )
    args = parser.parse_args()

    home = pathlib.Path(args.home).expanduser().resolve()
    roots = sources(home)
    if not roots:
        sys.exit(
            "no Robolectric artifacts found under "
            f"{home}/.gradle/caches/modules-2/files-2.1/{GROUP} or {home}/.m2/repository/{GROUP_PATH}. "
            "Run the tests once with the network up first."
        )

    jars = collect(roots)
    if not jars:
        sys.exit(f"no jars found under {', '.join(str(root) for root in roots)}")

    framework = [name for name in jars if name.startswith("android-all")]
    if not framework:
        sys.exit(
            "no android-all jar found: the tests have not resolved an Android framework yet. "
            "Run them once with the network up before building the bundle."
        )

    out = pathlib.Path(args.out).resolve()
    out.mkdir(parents=True, exist_ok=True)
    for name, source in sorted(jars.items()):
        shutil.copyfile(source, out / name)

    manifest = out.parent / f"{out.name}.manifest.txt"
    lines = [
        f"{jars[name].stat().st_size:>12} {name} <- {jars[name]}"
        for name in sorted(jars)
    ]
    manifest.write_text("\n".join(lines) + "\n")

    print(
        f"bundled {len(jars)} jars into {out} ({sum(jars[n].stat().st_size for n in jars)} bytes)"
    )
    for line in lines:
        print(line)
    print(f"manifest: {manifest}")
    print(f"framework jars: {', '.join(sorted(framework))}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
