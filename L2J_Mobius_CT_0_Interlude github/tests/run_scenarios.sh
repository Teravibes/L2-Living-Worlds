#!/usr/bin/env bash
# Runs the Living Population scenario tests on a real game server with no client (Linux).
# Uses the Java and MariaDB the game server already runs on: Java 25 (JAVA_HOME, or java on the PATH) and a running
# MariaDB reached with the Login and Password from dist/game/config/Database.ini. It loads the game database on the
# first run if it does not exist yet, builds the core, switches the living-scenarios module (plus the analysis export)
# on for this run only, starts the server, waits for the scenarios to finish and the server to stop, prints the results
# and puts the configs back.
#   bash tests/run_scenarios.sh [timeout seconds, default 1200]
# FRESH=1 CONFIRM_DROP=l2jmobiusinterlude drops and reloads that database first (a new population); otherwise the bots
# of the last run carry on. Only for a throwaway test database: it deletes the game data in it.
set -u
PROJECT="$(cd "$(dirname "$0")/.." && pwd)"
TIMEOUT="${1:-1200}"
OUT="${SCENARIO_CLASSES:-/tmp/l2-scenario-classes}"
SCEN_INI="$PROJECT/dist/game/modules/living-scenarios/config/module.ini"
POP_INI="$PROJECT/dist/game/modules/living-population/config/module.ini"
DB_INI="$PROJECT/dist/game/config/Database.ini"
LOG=/tmp/l2-scenarios-server.log

echo ">>> java"
if [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/java" ]; then
	JAVA_BIN="$JAVA_HOME/bin"
elif command -v java >/dev/null && command -v javac >/dev/null; then
	JAVA_BIN="$(dirname "$(readlink -f "$(command -v javac)")")"
else
	echo "no JDK found: set JAVA_HOME to the JDK 25 the game server runs on"; exit 1
fi
JAVA_MAJOR=$("$JAVA_BIN/java" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1)
[ "${JAVA_MAJOR:-0}" -ge 25 ] 2>/dev/null || { echo "Java 25 or newer is needed (found ${JAVA_MAJOR:-none} in $JAVA_BIN)"; exit 1; }

echo ">>> database"
ini() { sed -n "s/^$1[[:space:]]*=[[:space:]]*//p" "$DB_INI" | tr -d '\r' | head -1; }
DB_USER="$(ini Login)"
export MYSQL_PWD="$(ini Password)" # read by the mysql client, so the password is not on the command line
DB=(mysql -u"${DB_USER:-root}")
"${DB[@]}" -e "select 1" >/dev/null 2>&1 || { echo "cannot reach MariaDB as '${DB_USER:-root}' (Login/Password in $DB_INI): start the database the game server uses"; exit 1; }
if [ "${FRESH:-0}" = "1" ]; then
	[ "${CONFIRM_DROP:-}" = "l2jmobiusinterlude" ] || { echo "FRESH=1 drops the database l2jmobiusinterlude: add CONFIRM_DROP=l2jmobiusinterlude to confirm"; exit 1; }
	"${DB[@]}" -e "DROP DATABASE IF EXISTS l2jmobiusinterlude" 2>/dev/null
	rm -rf "$PROJECT"/dist/game/log/LivingPopulation-*
fi
if ! "${DB[@]}" -e "use l2jmobiusinterlude" 2>/dev/null; then
	"${DB[@]}" -e "CREATE DATABASE l2jmobiusinterlude" || exit 1
	for f in "$PROJECT"/dist/db_installer/sql/game/*.sql; do "${DB[@]}" l2jmobiusinterlude < "$f" || { echo "could not load $f"; exit 1; }; done
fi

echo ">>> build"
CP=$(ls "$PROJECT"/dist/libs/*.jar | grep -v sources | tr '\n' ':')
rm -rf "$OUT" && mkdir -p "$OUT"
(cd "$PROJECT" && "$JAVA_BIN/javac" -proc:none -nowarn --release 25 -encoding UTF-8 -cp "$CP" -d "$OUT" $(find java -name '*.java')) >/tmp/l2-scenario-build.log 2>&1 || { grep -v "^Note" /tmp/l2-scenario-build.log | tail -20; echo "build failed"; exit 1; }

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
(cd "$PROJECT/dist/game" && timeout -k 30 "$TIMEOUT" "$JAVA_BIN/java" -Xmx3g -XX:-OmitStackTraceInFastThrow -cp "$OUT:$CP" org.l2jmobius.gameserver.GameServer >"$LOG" 2>&1)
echo ">>> results (server log: $LOG)"
grep -h "SCENARIO \(PASS\|FAIL\)\|SCENARIOS DONE\|SCENARIO run stopped" "$LOG" | sed 's/^\[[^]]*\] //'
grep -c "Exception" "$LOG" | xargs -I{} echo "exception lines in the log: {}"
grep -q "SCENARIOS DONE" "$LOG" || { echo "the scenarios did not finish (timeout or crash)"; exit 1; }
! grep -q "SCENARIO FAIL\|SCENARIO run stopped" "$LOG"
