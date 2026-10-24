#!/usr/bin/env bash
# Runs the Living Population scenario tests on a real game server with no client (Linux; used in Claude's sandbox).
# Installs Java 25 and MariaDB if missing, loads a fresh game database on the first run, builds the core, switches the
# living-scenarios module (plus the analysis export) on for this run only, starts the server, waits for the scenarios to
# finish and the server to stop, prints the results and puts the configs back.
#   bash tests/run_scenarios.sh [timeout seconds, default 1200]
# FRESH=1 CONFIRM_DROP=l2jmobiusinterlude drops and reloads that database first (a new population); otherwise the bots
# of the last run carry on. Only for a throwaway test database: it deletes the game data in it.
set -u
PROJECT="$(cd "$(dirname "$0")/.." && pwd)"
TIMEOUT="${1:-1200}"
JAVA_HOME_25=/usr/lib/jvm/java-25-openjdk-amd64
OUT="${SCENARIO_CLASSES:-/tmp/l2-scenario-classes}"
SCEN_INI="$PROJECT/dist/game/modules/living-scenarios/config/module.ini"
POP_INI="$PROJECT/dist/game/modules/living-population/config/module.ini"
LOG=/tmp/l2-scenarios-server.log

if [ ! -x "$JAVA_HOME_25/bin/java" ] || ! command -v mysqld_safe >/dev/null; then
	echo ">>> installing Java 25 and MariaDB"
	apt-get update -qq && apt-get install -y -qq openjdk-25-jdk-headless mariadb-server >/dev/null || exit 1
fi

echo ">>> database"
if ! mysqladmin -uroot status >/dev/null 2>&1; then
	mkdir -p /run/mysqld && chown mysql /run/mysqld
	(mysqld_safe --user=mysql >/tmp/l2-mysqld.log 2>&1 &)
	for _ in $(seq 1 60); do mysqladmin -uroot status >/dev/null 2>&1 && break; sleep 1; done
fi
mysqladmin -uroot status >/dev/null 2>&1 || { echo "MariaDB did not start"; exit 1; }
if [ "${FRESH:-0}" = "1" ]; then
	[ "${CONFIRM_DROP:-}" = "l2jmobiusinterlude" ] || { echo "FRESH=1 drops the database l2jmobiusinterlude: add CONFIRM_DROP=l2jmobiusinterlude to confirm"; exit 1; }
	mysql -uroot -e "DROP DATABASE IF EXISTS l2jmobiusinterlude" 2>/dev/null
	rm -rf "$PROJECT"/dist/game/log/LivingPopulation-*
fi
if ! mysql -uroot -e "use l2jmobiusinterlude" 2>/dev/null; then
	mysql -uroot -e "CREATE DATABASE l2jmobiusinterlude; ALTER USER 'root'@'localhost' IDENTIFIED VIA mysql_native_password USING PASSWORD('');" || exit 1
	for f in "$PROJECT"/dist/db_installer/sql/game/*.sql; do mysql -uroot l2jmobiusinterlude < "$f" || { echo "could not load $f"; exit 1; }; done
fi

echo ">>> build"
CP=$(ls "$PROJECT"/dist/libs/*.jar | grep -v sources | tr '\n' ':')
rm -rf "$OUT" && mkdir -p "$OUT"
(cd "$PROJECT" && "$JAVA_HOME_25/bin/javac" -proc:none -nowarn --release 25 -encoding UTF-8 -cp "$CP" -d "$OUT" $(find java -name '*.java')) >/tmp/l2-scenario-build.log 2>&1 || { grep -v "^Note" /tmp/l2-scenario-build.log | tail -20; echo "build failed"; exit 1; }

echo ">>> configs for this run"
# The shipped scenario config must be off: if it is on, an earlier run was killed before it could restore it.
grep -qE '^Enabled\s*=\s*True' "$SCEN_INI" && { echo "living-scenarios is enabled in $SCEN_INI: an earlier run did not restore it; set Enabled = False (or git checkout the file) and run again"; exit 1; }
BAK=$(mktemp -d)
cp "$SCEN_INI" "$BAK/scen.ini" && cp "$POP_INI" "$BAK/pop.ini"
restore() { cp "$BAK/scen.ini" "$SCEN_INI"; cp "$BAK/pop.ini" "$POP_INI"; }
trap restore EXIT
trap 'exit 130' INT TERM HUP
sed -i -E 's/^Enabled\s*=.*/Enabled = True/' "$SCEN_INI"
sed -i -E 's/^Enabled\s*=.*/Enabled = True/; s/^AnalysisExport\s*=.*/AnalysisExport = True/; s/^SimSpeed\s*=.*/SimSpeed = 1/' "$POP_INI"
rm -f "$PROJECT/dist/game/log/living-scenarios.json" "$PROJECT"/dist/game/log/LivingPopulation-samples.csv*

echo ">>> server (up to ${TIMEOUT}s)"
(cd "$PROJECT/dist/game" && timeout -k 30 "$TIMEOUT" "$JAVA_HOME_25/bin/java" -Xmx3g -XX:-OmitStackTraceInFastThrow -cp "$OUT:$CP" org.l2jmobius.gameserver.GameServer >"$LOG" 2>&1)
echo ">>> results (server log: $LOG)"
grep -h "SCENARIO \(PASS\|FAIL\)\|SCENARIOS DONE\|SCENARIO run stopped" "$LOG" | sed 's/^\[[^]]*\] //'
grep -c "Exception" "$LOG" | xargs -I{} echo "exception lines in the log: {}"
grep -q "SCENARIOS DONE" "$LOG" || { echo "the scenarios did not finish (timeout or crash)"; exit 1; }
! grep -q "SCENARIO FAIL\|SCENARIO run stopped" "$LOG"
