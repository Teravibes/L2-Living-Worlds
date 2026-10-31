#!/usr/bin/env bash
# Cold Bot Sim 4.0 measuring run (design section 12): the same bots, from one database snapshot, kept live for a while
# (hot) and then left to the cold model for the same time (cold). Uses the Java and MariaDB the game server runs on.
#   bash tests/run_measure.sh [minutes per run, default 60] [bots, default 30]
#   MEASURE_MODES="hot" or "cold" runs one half (the hot half takes the snapshot, the cold half reuses it); the comparison
#   prints once both CSVs exist. Default: both halves.
# Both halves start from the same rows: the snapshot is restored and every bot's last resolve set to the start, so no half
# catches up the time since the snapshot; the hot half writes the bots it picked and the cold half measures those.
# What is compared (tests/measure_compare.py): each bot's hunting in the zone it
# started in, timed every second from its row in both halves; the kills of that zone's monsters made while it hunted
# there, per hour of it, and the same kills priced by the server's per-kill formula (Attackable.soloExpSp at its starting
# level). Left out, and listed: a bot that started in another zone or level in the cold half, a bot live under 80% of the
# hot half or with a 10-minute hunting stretch without a kill in it (hot engine), and a bot that hunted its zone under
# half the run in either half. Over a third of the picked bots out for hot engine reasons makes the run INVALID.
# Verdict: cold/hot of kills and formula exp per zone hour within 10%, per level band (3+ bots, 300+ hot kills) and all
# compared bots pooled (900+ hot kills), each only judged when its 90% interval (resampling the bots) is at most 20 points
# wide. Any judged FAIL fails the run; PASS needs the pooled check judged. Deaths, adena and raw exp are shown, not judged.
set -u
PROJECT="$(cd "$(dirname "$0")/.." && pwd)"
MINUTES="${1:-60}"
BOTS="${2:-30}"
MODES="${MEASURE_MODES:-hot cold}"
OUT="${MEASURE_CLASSES:-/tmp/l2-measure-classes}"
MEASURE_INI="$PROJECT/dist/game/modules/living-measure/config/module.ini"
POP_INI="$PROJECT/dist/game/modules/living-population/config/module.ini"
DB_INI="$PROJECT/dist/game/config/Database.ini"
JAVA_BIN="${JAVA_HOME:-/usr/lib/jvm/java-25-openjdk-amd64}/bin"
ini() { sed -n "s/^$1[[:space:]]*=[[:space:]]*//p" "$DB_INI" | tr -d '\r' | head -1; }
export MYSQL_PWD="$(ini Password)"
DB=(mysql -u"$(ini Login)")
DUMP=/tmp/l2-measure-snapshot.sql

echo ">>> build"
CP=$(ls "$PROJECT"/dist/libs/*.jar | grep -v sources | tr '\n' ':')
rm -rf "$OUT" && mkdir -p "$OUT"
(cd "$PROJECT" && "$JAVA_BIN/javac" -proc:none -nowarn --release 25 -encoding UTF-8 -cp "$CP" -d "$OUT" $(find java -name '*.java')) >/tmp/l2-measure-build.log 2>&1 || { tail -20 /tmp/l2-measure-build.log; echo "build failed"; exit 1; }

if [[ "$MODES" == hot* ]] || [ ! -s "$DUMP" ]; then
	echo ">>> snapshot"
	mysqldump -u"$(ini Login)" l2jmobiusinterlude > "$DUMP" || { echo "could not dump the database"; exit 1; }
else
	echo ">>> reusing the snapshot the hot half took ($DUMP)"
fi

CLOCK="$PROJECT/dist/game/log/LivingPopulation-clock.txt"
# The module's own state files (sim clock, gear orders and requests, shot demand, ledger, market, town stock, snapshot, and
# any raid files) are read back at start, so they are saved with the database snapshot and put back before each half and at the end.
LOGDIR="$PROJECT/dist/game/log"
STATE=/tmp/l2-measure-state
# Every stored time (bot rows: resolves, legs, risk, rests; state files: stock decay, orders, wishes) is read against the sim
# clock, so both halves boot at the same sim time: the snapshot's sim time plus SIM_AHEAD, set through the clock file's offset
# (the clock may move forward, never back). SIM_AHEAD must exceed the real time between the snapshot and the cold half's boot.
SIM_AHEAD=$(( 3 * 3600 * 1000 ))
if [[ "$MODES" == hot* ]] || [ ! -d "$STATE" ]; then
	rm -rf "$STATE" && mkdir -p "$STATE/files" || exit 1
	cp -p "$LOGDIR"/LivingPopulation* "$STATE/files/" || { echo "could not save the state files"; exit 1; }
	echo $(( $(date +%s%3N) + $( [ -f "$CLOCK" ] && tr -dc '0-9-' < "$CLOCK" || echo 0 ) )) > "$STATE/snap_sim_ms"
fi
put_state() {
	rm -rf "$LOGDIR"/LivingPopulation*
	cp -p "$STATE/files/"* "$LOGDIR"/ || { echo "could not put the state files back"; return 1; }
	local missing=0
	for f in "$STATE/files/"*; do cmp -s "$f" "$LOGDIR/$(basename "$f")" || missing=$((missing + 1)); done
	local extra=$(( $(ls -d "$LOGDIR"/LivingPopulation* | wc -l) - $(ls "$STATE/files" | wc -l) ))
	echo "state files: $(ls "$STATE/files" | wc -l) saved, $missing not identical in log, $extra extra in log"
}
BAK=$(mktemp -d)
cp "$MEASURE_INI" "$BAK/m.ini" && cp "$POP_INI" "$BAK/p.ini"
STARTED=0
restore() {
	cp "$BAK/m.ini" "$MEASURE_INI"; cp "$BAK/p.ini" "$POP_INI"
	put_state >/dev/null
	[ "$STARTED" = 1 ] && "${DB[@]}" l2jmobiusinterlude < "$DUMP" && echo "database put back from the snapshot"
}
trap restore EXIT
sed -i -E 's/^Enabled\s*=.*/Enabled = True/; s/^ColdModel\s*=.*/ColdModel = 4/; s/^SimSpeed\s*=.*/SimSpeed = 1/' "$POP_INI"
[ "$MODES" != "${MODES#hot}" ] && rm -f "$PROJECT/dist/game/log/living-measure-picks.txt" # the hot half picks the bots; the cold half measures the same ones

for MODE in $MODES; do
	echo ">>> $MODE run ($MINUTES min, $BOTS bots)"
	STARTED=1
	"${DB[@]}" l2jmobiusinterlude < "$DUMP" || exit 1
	PUT=$(put_state) || exit 1
	TARGET=$(( $(cat "$STATE/snap_sim_ms") + SIM_AHEAD ))
	NEWOFF=$(( TARGET - $(date +%s%3N) ))
	if [ "$NEWOFF" -le 0 ]; then echo "too long since the snapshot for SIM_AHEAD: take a new snapshot (run the hot half again)"; exit 1; fi
	echo "$NEWOFF" > "$CLOCK"
	# Every bot was last resolved at the boot's sim time, so no half's first resolve catches up the time since the snapshot.
	"${DB[@]}" l2jmobiusinterlude -e "UPDATE living_population_bots SET last_resolved_at = $TARGET, next_resolve_at = $TARGET"
	echo "MEASURE CHECK $MODE: boots at sim time $TARGET (snapshot + $(( SIM_AHEAD / 60000 )) min, clock offset $NEWOFF ms); bots whose last resolve is not the boot time: $("${DB[@]}" -N l2jmobiusinterlude -e "SELECT COUNT(*) FROM living_population_bots WHERE last_resolved_at <> $TARGET") of $("${DB[@]}" -N l2jmobiusinterlude -e "SELECT COUNT(*) FROM living_population_bots"); $PUT"
	sed -i -E "s/^Enabled\s*=.*/Enabled = True/; s/^Mode\s*=.*/Mode = $MODE/; s/^Bots\s*=.*/Bots = $BOTS/; s/^Minutes\s*=.*/Minutes = $MINUTES/" "$MEASURE_INI"
	rm -f "$PROJECT/dist/game/log/living-measure-$MODE.csv"
	(cd "$PROJECT/dist/game" && timeout -k 30 $(( (MINUTES + 25) * 60 )) "$JAVA_BIN/java" -Xmx3g -cp "$OUT:$CP" org.l2jmobius.gameserver.GameServer > /tmp/l2-measure-$MODE.log 2>&1)
	[ -f "$PROJECT/dist/game/log/living-measure-$MODE.csv" ] || { echo "the $MODE run wrote no results (see /tmp/l2-measure-$MODE.log)"; exit 1; }
	ROWS=$(( $(wc -l < "$PROJECT/dist/game/log/living-measure-$MODE.csv") - 1 ))
	echo "MEASURE ROWS $MODE: $ROWS of $BOTS"
done

HOT_CSV="$PROJECT/dist/game/log/living-measure-hot.csv"
COLD_CSV="$PROJECT/dist/game/log/living-measure-cold.csv"
if [ ! -f "$HOT_CSV" ] || [ ! -f "$COLD_CSV" ]; then
	echo "one half still to run"
	exit 0
fi
python3 "$PROJECT/tests/measure_compare.py" "$HOT_CSV" "$COLD_CSV" "$MINUTES"
