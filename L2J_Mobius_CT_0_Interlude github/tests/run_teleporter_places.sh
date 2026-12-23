#!/usr/bin/env bash
# Runs TeleporterModulePlacesTest against the built core (ant compile -> ../build/bin) from an empty working folder.
# Usage: ./tests/run_teleporter_places.sh [core-classes-dir]
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
CORE="${1:-${ROOT}/../build/bin}"
[ -d "${CORE}" ] || { echo "build the core first; missing ${CORE}"; exit 2; }
CP="${CORE}:$(ls "${ROOT}"/dist/libs/*.jar | grep -v sources | tr '\n' ':')"
WORK="$(mktemp -d)"
trap 'rm -rf "${WORK}"' EXIT
javac -encoding UTF-8 -proc:none -cp "${CP}" -d "${WORK}/classes" "${ROOT}/tests/core/TeleporterModulePlacesTest.java" || exit 1
mkdir "${WORK}/run" && cd "${WORK}/run" && java -cp "${WORK}/classes:${CP}" org.l2jmobius.gameserver.data.xml.TeleporterModulePlacesTest "${ROOT}/dist/game/data/xsd/teleporterData.xsd"
