"""Run the public Phantom skill check regressions against the built game core, real skill data and effect handlers."""

import argparse
import os
from pathlib import Path
import subprocess
import tempfile


def main():
    project = Path(__file__).resolve().parent.parent
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--core", type=Path, default=project.parent / "build" / "bin")
    core = parser.parse_args().core.resolve()
    if not core.exists():
        parser.error(f"Build the core first; missing {core}")
    dependencies = sorted(p for p in (project / "dist" / "libs").glob("*.jar") if "-sources" not in p.name)
    classpath = os.pathsep.join(str(p) for p in [core, *dependencies])
    handlers = project / "dist" / "game" / "data" / "scripts" / "handlers"
    sources = [project / "tests" / "core" / "PhantomSkillChecksTest.java"]
    sources += [str(p) for p in handlers.rglob("*.java") if "effects" in p.parts or p.name == "EffectMasterHandler.java"]
    with tempfile.TemporaryDirectory(prefix="l2-skill-checks-") as classes:
        subprocess.run(["javac", "-proc:none", "-nowarn", "-encoding", "UTF-8", "-cp", classpath, "-d", classes, *map(str, sources)], check=True)
        subprocess.run(["java", "-cp", os.pathsep.join([classes, classpath]), "org.l2jmobius.gameserver.managers.PhantomSkillChecksTest",
                        str(project / "dist" / "game")], check=True, timeout=180)


if __name__ == "__main__":
    try:
        main()
    except subprocess.CalledProcessError as error:
        raise SystemExit(error.returncode) from None
