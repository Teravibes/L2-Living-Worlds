"""Isolated actual-core characterization, optionally compared to the original JAR."""
import argparse
import hashlib
import os
import re
from pathlib import Path
import subprocess
import tempfile
import zipfile


def check_reports(stdout):
    reports = [line for line in stdout.splitlines() if "checks passed" in line]
    if not reports:
        raise RuntimeError("No check report")
    for report in reports:
        match = re.search(r"\b(\d+) (?:behavior )?checks passed\b", report)
        if not match or int(match.group(1)) == 0:
            raise RuntimeError("Invalid or zero-check report: " + report)
    return reports


def main():
    project = Path(__file__).resolve().parent.parent
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--core", type=Path, required=True)
    parser.add_argument("--reference-core", type=Path)
    parser.add_argument("--evidence-dir", type=Path)
    parser.add_argument("--suite", choices=("snapshot", "storage", "orders", "test-gear", "social", "player-parties", "state-files", "world", "resolver", "raid-runtime", "lifecycle", "all"), default="all")
    args = parser.parse_args()
    suites = {
        "lifecycle": ["LivingPopulationLifecycleTest"],
        "snapshot": ["LivingPopulationSnapshotIntegrationTest"],
        "state-files": ["LivingPopulationStateFilesTest"],
        "world": ["LivingPopulationWorldActivitiesTest"],
        "resolver": ["LivingPopulationColdResolverTest"],
        "raid-runtime": ["LivingPopulationRaidRuntimeTest"],
        "orders": ["LivingPopulationWorkshopTest", "LivingPopulationOrdersTest"],
        "test-gear": ["LivingPopulationTestGearTest"],
        "social": ["LivingPopulationSocialTest"],
        "player-parties": ["LivingPopulationPlayerPartiesTest"],
        "storage": ["LivingPopulationStorageTest", "LivingPopulationStorageIntegrationTest", "LivingPopulationStoragePersistenceTest"],
    }
    selected = suites if args.suite == "all" else {args.suite: suites[args.suite]}
    dependencies = sorted(p for p in (project / "dist/libs").glob("*.jar") if "-sources" not in p.name)
    observations = {}
    cores = [("candidate", args.core)]
    if args.reference_core:
        cores.insert(0, ("reference", args.reference_core))
    if args.evidence_dir:
        args.evidence_dir.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="living-population-") as temp:
        scratch = Path(temp)
        for revision, core in cores:
            core = core.resolve(strict=True)
            classpath = os.pathsep.join(map(str, [core, *dependencies]))
            output = scratch / revision / "classes"
            output.mkdir(parents=True)
            sources = sorted((project / "tests/core/livingpop-stubs").rglob("*.java"))
            sources.append(project / "tests/core/LivingPopulationFixture.java")
            names = [name for group in selected.values() for name in group]
            with zipfile.ZipFile(core) as jar:
                if "snapshot" in selected and "org/l2jmobius/gameserver/livingpop/LivingPopulationSnapshot.class" in jar.namelist():
                    names.append("LivingPopulationSnapshotTest")
            overlays = {"LivingPopulationRaidRuntimeTest": ["livingpop-raid-stubs"],"LivingPopulationSocialTest": ["livingpop-social-stubs"],
                        "LivingPopulationColdResolverTest": ["livingpop-resolver-stubs", "livingpop-world-stubs"],
                        "LivingPopulationWorldActivitiesTest": ["livingpop-world-stubs"],
                        "LivingPopulationPlayerPartiesTest": ["livingpop-social-stubs", "livingpop-party-stubs"]}
            sources.extend(project / "tests/core" / (name + ".java") for name in names if name not in overlays)
            compile_run = subprocess.run(["javac", "-proc:none", "-encoding", "UTF-8", "-cp", classpath,
                                          "-d", str(output), *map(str, sources)], capture_output=True, text=True)
            if args.evidence_dir:
                (args.evidence_dir / (revision + "-compile.log")).write_text(compile_run.stdout + compile_run.stderr, encoding="utf-8")
            if compile_run.returncode or "An exception has occurred in the compiler" in compile_run.stderr:
                raise RuntimeError(compile_run.stdout + compile_run.stderr)
            observations[revision] = []
            for name in names:
                fixture_classpath = os.pathsep.join([str(output), classpath])
                if name in overlays:
                    overlay = scratch / revision / (name + "-classes")
                    overlay.mkdir()
                    domain_sources = sorted(p for group in overlays[name] for p in (project / "tests/core" / group).rglob("*.java"))
                    domain_sources.append(project / "tests/core" / (name + ".java"))
                    compiled = subprocess.run(["javac", "-proc:none", "-encoding", "UTF-8", "-cp", fixture_classpath,
                                               "-d", str(overlay), *map(str, domain_sources)], capture_output=True, text=True)
                    if args.evidence_dir:
                        (args.evidence_dir / (revision + "-" + name + "-compile.log")).write_text(compiled.stdout + compiled.stderr, encoding="utf-8")
                    if compiled.returncode or "An exception has occurred in the compiler" in compiled.stderr:
                        raise RuntimeError(compiled.stdout + compiled.stderr)
                    fixture_classpath = os.pathsep.join([str(overlay), fixture_classpath])
                fixture = scratch / revision / name
                fixture.mkdir(parents=True)
                entry = name if name == "LivingPopulationStorageTest" else "org.l2jmobius.gameserver.livingpop." + name
                result = subprocess.run(["java", "-Dlw.test.root=" + str(fixture), "-cp",
                                         fixture_classpath, entry],
                                        cwd=fixture, capture_output=True, text=True, timeout=60)
                if args.evidence_dir:
                    (args.evidence_dir / (revision + "-" + name + ".log")).write_text(result.stdout + result.stderr, encoding="utf-8")
                if result.returncode:
                    raise RuntimeError(result.stdout + result.stderr)
                lines = result.stdout.splitlines()
                reports = check_reports(result.stdout)
                print(revision + ": " + " / ".join(reports), flush=True)
                observations[revision].extend(line for line in lines if line.startswith("OBS:"))
        if args.reference_core:
            if not observations["reference"] or observations["reference"] != observations["candidate"]:
                raise AssertionError("Original and extracted observable state differ")
            digest = hashlib.sha256("\n".join(observations["candidate"]).encode()).hexdigest()
            print("Exact baseline/candidate observations match: " + digest)


if __name__ == "__main__":
    main()
