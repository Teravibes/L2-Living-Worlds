"""Real MariaDB phases in an explicitly supplied, already-created acceptance container.

Never downloads images, starts services, or selects an existing player database.
"""
import argparse
import json
import os
from pathlib import Path
import re
import subprocess
import shutil


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--core", type=Path, required=True)
    parser.add_argument("--reference-core", type=Path, required=True)
    parser.add_argument("--container-info", type=Path, required=True)
    parser.add_argument("--work-dir", type=Path, required=True)
    parser.add_argument("--phase", choices=("seed", "rollback", "interrupt", "verify"), required=True)
    args = parser.parse_args()
    project = Path(__file__).resolve().parent.parent
    info = json.loads(args.container_info.read_text())
    if not re.fullmatch(r"lw-acceptance-[0-9a-f]{10}", info["name"]) or not re.fullmatch(r"127\.0\.0\.1:\d+", info["address"]):
        raise RuntimeError("Only an explicitly created loopback acceptance container is allowed")
    docker = ["docker", "--host", "npipe:////./pipe/dockerDesktopLinuxEngine"]
    identity = json.loads(subprocess.check_output([*docker, "inspect", info["name"]], text=True))[0]
    if identity["Id"] != info["id"] or identity["Config"]["Labels"].get("lw.acceptance") != "tasks-1-3":
        raise RuntimeError("Disposable container identity/label mismatch")
    args.work_dir.mkdir(parents=True, exist_ok=True)
    results = {}
    for label, core in (("reference", args.reference_core), ("candidate", args.core)):
        folder = args.work_dir.resolve() / label
        schema = "lw_acceptance_native_" + label
        if args.phase == "seed":
            folder.mkdir()
            ddl = "CREATE DATABASE " + schema + " CHARACTER SET utf8mb4; USE " + schema + ";\n"
            ddl += (project / "dist/game/modules/living-population/sql/install.sql").read_text()
            subprocess.run([*docker, "exec", "-i", info["name"], "mariadb", "-uroot"], input=ddl, text=True, check=True)
            config = folder / "config"
            config.mkdir()
            (config / "Database.ini").write_text("Driver = com.mysql.cj.jdbc.Driver\nURL = jdbc:mysql://" + info["address"] + "/" + schema + "?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC\nLogin = root\nPassword =\nMaximumDatabaseConnections = 4\nTestDatabaseConnections = False\nBackupDatabase = False\n")
            (folder / "identity.json").write_text(json.dumps({"container": info["id"], "schema": schema}))
        recorded = json.loads((folder / "identity.json").read_text())
        if recorded != {"container": info["id"], "schema": schema}:
            raise RuntimeError("Existing fixture identity mismatch")
        expected_url = "jdbc:mysql://" + info["address"] + "/" + schema + "?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC"
        config_values = dict(line.split("=", 1) for line in (folder / "config/Database.ini").read_text().splitlines() if "=" in line)
        config_values = {key.strip(): value.strip() for key, value in config_values.items()}
        if config_values.get("URL") != expected_url or config_values.get("Login") != "root" or config_values.get("Password") != "":
            raise RuntimeError("Fixture connection settings no longer match the disposable container")
        classes = folder / "classes"
        if classes.exists():
            shutil.rmtree(classes)
        classes.mkdir()
        dependencies = sorted(p for p in (project / "dist/libs").glob("*.jar") if "-sources" not in p.name)
        classpath = os.pathsep.join(map(str, [core.resolve(strict=True), *dependencies]))
        # Deliberately use the actual DatabaseFactory/Hikari/driver; only catalogs are fixtures.
        sources = list((project / "tests/core/livingpop-stubs/org/l2jmobius/gameserver/data/xml").glob("*.java"))
        sources += [project / "tests/core/LivingPopulationFixture.java", project / "tests/core/LivingPopulationDatabaseIntegrationTest.java"]
        compiled = subprocess.run(["javac", "-proc:none", "-encoding", "UTF-8", "-cp", classpath, "-d", str(classes), *map(str, sources)], capture_output=True, text=True)
        (folder / "compile.log").write_text(compiled.stdout + compiled.stderr)
        compiled.check_returncode()
        if "exception has occurred in the compiler" in (compiled.stdout + compiled.stderr).lower():
            raise RuntimeError("javac reported an internal compiler failure")
        result = subprocess.run(["java", "-cp", os.pathsep.join([str(classes), classpath]),
                                 "org.l2jmobius.gameserver.livingpop.LivingPopulationDatabaseIntegrationTest",
                                 args.phase, str(folder), identity["Config"]["Hostname"]], cwd=folder,
                                capture_output=True, text=True, timeout=90)
        (folder / (args.phase + ".log")).write_text(result.stdout + result.stderr, encoding="utf-8")
        expected = 91 if args.phase == "interrupt" else 0
        if result.returncode != expected:
            raise RuntimeError(label + " phase failed: " + result.stdout + result.stderr)
        results[label] = [line for line in result.stdout.splitlines() if line.startswith("OBS:")]
        reports = [line for line in result.stdout.splitlines() if "checks passed" in line]
        if args.phase != "interrupt" and not any(re.search(r"[1-9][0-9]* checks passed", report) for report in reports):
            raise AssertionError(label + " did not report positive executed checks")
        print(label + ": " + (" / ".join(reports) if reports else "snapshot process deliberately halted at shop-sync boundary"), flush=True)
    if args.phase != "interrupt" and (not results["reference"] or results["reference"] != results["candidate"]):
        raise AssertionError("Real-database reference/candidate observations differ")
    print("MariaDB " + args.phase + " observations match")


if __name__ == "__main__":
    main()
