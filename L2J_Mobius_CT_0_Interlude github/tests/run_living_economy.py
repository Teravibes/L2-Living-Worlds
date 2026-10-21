"""Exercise actual economy DAOs and live supply capture against a built game core."""
import argparse
from contextlib import nullcontext
import os
from pathlib import Path
import subprocess
import tempfile


def main():
    project = Path(__file__).resolve().parent.parent
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--core", type=Path, required=True)
    parser.add_argument("--classes", type=Path, help="Keep compiled test classes in this directory")
    args = parser.parse_args()
    core = args.core.resolve()
    dependencies = sorted(p for p in (project / "dist/libs").glob("*.jar") if "-sources" not in p.name)
    classpath = os.pathsep.join(map(str, [core, *dependencies]))
    sources = list((project / "tests/core/economy-stubs").rglob("*.java"))
    sources.append(project / "tests/core/LivingEconomyIntegrationTest.java")
    build = project.parent / "build"
    build.mkdir(exist_ok=True)
    if args.classes:
        args.classes.mkdir(parents=True, exist_ok=True)
    output = nullcontext(str(args.classes.resolve())) if args.classes else tempfile.TemporaryDirectory(prefix="l2-economy-", dir=build)
    with output as classes:
        subprocess.run(["javac", "-encoding", "UTF-8", "-cp", classpath, "-d", classes, *map(str, sources)], check=True)
        subprocess.run(["java", "-cp", os.pathsep.join([classes, classpath]), "LivingEconomyIntegrationTest"], check=True, timeout=60)


if __name__ == "__main__":
    main()
