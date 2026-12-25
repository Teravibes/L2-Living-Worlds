#!/usr/bin/env bash
# Linux runner for the Classic/Interlude protocol tests (run_protocol.ps1 stays the official full run).
# Usage: bash tests/run_protocol.sh [TestName ...]   no names = every test listed in run_protocol.ps1
# Compiles the core with javac (no ant, no server, no database), then the protocol tests, then runs them.
# shortcut: skips P110PackagedRuntimeTest (needs the ant-built jars); run_protocol.ps1 covers it.
set -euo pipefail
JAVA_HOME=/usr/lib/jvm/java-25-openjdk-amd64; PATH="$JAVA_HOME/bin:$PATH"
cd "$(dirname "$0")/.."
OUT=$(mktemp -d); trap 'rm -rf "$OUT"' EXIT
CP=$(ls "$PWD"/dist/libs/*.jar | grep -v sources | tr '\n' ':')
find "$PWD/java" -name '*.java' | sed 's/.*/"&"/' > "$OUT/core.txt"
javac -proc:none -nowarn --release 25 -encoding UTF-8 -cp "$CP" -d "$OUT/bin" @"$OUT/core.txt"
{ ls "$PWD"/tests/protocol/*.java
  for e in AttackTrait DefenceTrait DispelBySlot KnockBack Stun; do echo "$PWD/dist/game/data/scripts/handlers/skill/effects/$e.java"; done
  echo "$PWD/dist/game/data/scripts/handlers/skill/targets/Self.java"
  echo "$PWD/dist/game/data/scripts/handlers/skill/effects/HealOverTime.java"
  echo "$PWD/dist/game/data/scripts/handlers/items/EnchantScrolls.java"
  echo "$PWD/dist/game/data/scripts/handlers/skill/effects/TalismanSlot.java"
  echo "$PWD/dist/game/data/scripts/handlers/skill/effects/JewelSlot.java"
  echo "$PWD/dist/game/data/scripts/handlers/skill/effects/AbsorbDamage.java"
  echo "$PWD/dist/game/data/scripts/handlers/skill/effects/Heal.java"; } | sed 's/.*/"&"/' > "$OUT/tests.txt"
javac -proc:none -nowarn -encoding UTF-8 -cp "$OUT/bin:$CP" -d "$OUT/test" @"$OUT/tests.txt"
if [ $# -gt 0 ]; then tests=("$@"); else
  mapfile -t tests < <(grep -oE "'((org\.[a-z0-9.]+\.)?(P110|Login)[A-Za-z0-9]+Test)'" tests/run_protocol.ps1 | tr -d "'")
fi
cd dist/game
[ $# -gt 0 ] || java -cp "$OUT/test:$OUT/bin:$CP" org.l2jmobius.gameserver.network.InterludeWireFixtures ../../tests/protocol/fixtures/interlude-746.txt
for t in "${tests[@]}"; do
  case "$t" in org.*) main=$t ;; *) main=org.l2jmobius.gameserver.network.$t ;; esac
  java -cp "$OUT/test:$OUT/bin:$CP" "$main" || { echo "FAILED: $t"; exit 1; }
done
echo "Protocol tests passed: ${#tests[@]}"
