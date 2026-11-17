/*
 * The bot navigation layers of the Population map (tools/l2admin/src/navlayers.js) on the module's real files:
 * load -> save with no edit gives the same bytes, an edit rewrites only its own lines, a rename carries to the quest hunts,
 * and the checks refuse what the server could not read.
 *
 * Usage: node tests/js/navlayers_test.js     (run from the project root, or anywhere)
 */
"use strict";
const fs = require("fs");
const path = require("path");
const childProcess = require("child_process");

const ROOT = path.resolve(__dirname, "..", "..");
const nav = require(path.join(ROOT, "tools", "l2admin", "src", "navlayers.js"));
const DATA = path.join(ROOT, "dist", "game", "modules", "living-population", "data");

let failures = 0;
const check = (cond, msg) => { if (cond) console.log("  ok    " + msg); else { failures++; console.log("  FAIL  " + msg); } };
const read = name => fs.readFileSync(path.join(DATA, name), "utf8");
const diffLines = (a, b) => { const x = a.split("\n"), y = b.split("\n"); return x.filter((l, i) => l !== y[i]).length + Math.abs(x.length - y.length); };

// 1. Round trip: every file comes back byte for byte, also with Windows line ends.
for (const name of Object.values(nav.BNAV_FILES)){
  const text = read(name);
  check(nav.bnavSerialize(nav.bnavParse(text)) === text, name + ": load -> save is byte-identical");
  const crlf = text.replace(/\n/g, "\r\n");
  check(nav.bnavSerialize(nav.bnavParse(crlf)) === crlf, name + ": same with CRLF line ends");
}
const docs = { zones: nav.bnavParse(read("zones.xml")), walks: nav.bnavParse(read("town_walks.xml")), places: nav.bnavParse(read("quest_places.xml")) };
check(nav.bnavValidate(docs).length === 0, "the shipped files pass the checks: " + nav.bnavValidate(docs).slice(0, 2).join("; "));

// 2. One edit: move a spot of a zone; only that line changes and it keeps the file's layout.
const zones = nav.bnavEls(nav.bnavRoot(docs.zones), "zone");
const cruma = zones.find(z => nav.bnavGet(z, "name") === "Cruma Tower: Area 1");
const spot = nav.bnavEls(cruma, "spot")[0];
nav.bnavSet(spot, "x", 17000); nav.bnavSet(spot, "y", 111000);
const moved = nav.bnavSerialize(docs.zones);
check(diffLines(read("zones.xml"), moved) === 1, "moving a spot rewrites one line");
check(moved.includes('\t\t<spot x="17000" y="111000" z="-3531" />'), "the moved spot keeps tabs, attribute order and ' />'");

// 3. Rename: the quest hunts that name the zone follow; the name is escaped like the generator does.
const kirunak = zones.find(z => nav.bnavGet(z, "name") === "Kirunak's Hill: Area 4");
const hunts = nav.bnavEls(nav.bnavRoot(docs.places), "hunt").filter(h => nav.bnavGet(h, "zone") === "Kirunak's Hill: Area 4").length;
check(hunts > 0, "quest_places.xml has hunts in Kirunak's Hill: Area 4");
nav.bnavRenameZone(docs, kirunak, "Kirunak's Hill: Top");
const placesText = nav.bnavSerialize(docs.places);
check((placesText.match(/zone="Kirunak&apos;s Hill: Top"/g) || []).length === hunts, "every hunt there now names the new zone");
check(/<hunt zone="Kirunak&apos;s Hill: Top" npc="20033" count="18" \/><!-- Shade Horror -->/.test(placesText), "a renamed hunt keeps its monster comment");

// 3b. Rename carries to zone_combat.tsv: column 2 of ZONE/REST/ZUNDEAD rows, every other line byte for byte (also CRLF).
const combat = read("zone_combat.tsv");
const oldRows = combat.split("\n").filter(l => /^(ZONE|REST|ZUNDEAD)\tKirunak's Hill: Area 4\t/.test(l));
check(oldRows.length > 0, "zone_combat.tsv has rows for Kirunak's Hill: Area 4");
const combat2 = nav.bnavRenameCombat(combat, [["Kirunak's Hill: Area 4", "Kirunak's Hill: Top"]]);
check(diffLines(combat, combat2) === oldRows.length, "the rename rewrites exactly those " + oldRows.length + " rows");
check(oldRows.every(l => combat2.includes(l.replace("Kirunak's Hill: Area 4", "Kirunak's Hill: Top"))), "each row keeps its numbers under the new name");
check(nav.bnavCombatZones(combat2).has("Kirunak's Hill: Top") && !nav.bnavCombatZones(combat2).has("Kirunak's Hill: Area 4"), "the combat table now knows the zone by its new name");
const crlfCombat = combat.replace(/\n/g, "\r\n");
check(nav.bnavRenameCombat(crlfCombat, [["Kirunak's Hill: Area 4", "Kirunak's Hill: Top"]]) === combat2.replace(/\n/g, "\r\n"), "same with CRLF line ends");
check(nav.bnavRenameCombat(combat, []) === combat, "no rename leaves the file byte-identical");

// 4. Add and delete: a new zone gets the file's layout; deleting it gives the old file back.
const before = nav.bnavSerialize(docs.zones);
const root = nav.bnavRoot(docs.zones);
const z = nav.bnavAdd(root, "zone", { name: "Test: New area 1", minLevel: 1, maxLevel: 10, mobLevel: "5.0", ground: "Test" }, false);
nav.bnavAdd(z, "spot", { x: 1, y: 2, z: 3 }, true);
const added = nav.bnavSerialize(docs.zones);
check(added.includes('\n\n\t<zone name="Test: New area 1" minLevel="1" maxLevel="10" mobLevel="5.0" ground="Test">\n\t\t<spot x="1" y="2" z="3" />\n\t</zone>\n'), "a new zone is written like the others, after a blank line");
check(nav.bnavSerialize(nav.bnavParse(added)) === added, "the file with the new zone reads back the same");
nav.bnavRemove(root, z);
check(nav.bnavSerialize(docs.zones) === before, "deleting it gives the file back as it was");

// 4b. "+ Area of this ground" copies the ground's levels, quest window, signs, entrance and teleports.
const apostate = zones.find(x => nav.bnavGet(x, "name") === "Catacomb of the Apostate");
const area = nav.bnavNewArea(root, apostate, "Catacomb of the Apostate: New area 1", apostate);
nav.bnavSet(apostate, "questMin", 7, true); nav.bnavSet(apostate, "starterRace", "Orc", true); // these exist on other zones, not this one
const area2 = nav.bnavNewArea(root, apostate, "Catacomb of the Apostate: New area 2", area);
for (const k of ["minLevel", "maxLevel", "mobLevel", "ground", "signs"]) check(nav.bnavGet(area, k) === nav.bnavGet(apostate, k), "a new area copies " + k);
check(nav.bnavGet(area2, "questMin") === "7" && nav.bnavGet(area2, "starterRace") === "Orc", "a new area copies questMin and starterRace");
check(JSON.stringify(nav.bnavEls(area, "entrance").map(e => e.attrs)) === JSON.stringify(nav.bnavEls(apostate, "entrance").map(e => e.attrs)) && nav.bnavEls(area, "entrance").length === 1, "a new area copies the catacomb entrance");
check(nav.bnavEls(area, "teleport").length === nav.bnavEls(apostate, "teleport").length, "a new area copies the teleports");
nav.bnavRemove(root, area); nav.bnavRemove(root, area2);
nav.bnavSet(apostate, "questMin", "", true); nav.bnavSet(apostate, "starterRace", "", true);
check(nav.bnavSerialize(docs.zones) === before, "removing them gives the file back as it was");

// 5. Checks refuse what the server cannot read.
nav.bnavSet(cruma, "minLevel", 60);
check(nav.bnavValidate(docs).some(e => /minLevel is above maxLevel/.test(e)), "minLevel above maxLevel is refused");
nav.bnavSet(cruma, "minLevel", 35);
nav.bnavSet(spot, "z", "abc");
check(nav.bnavValidate(docs).some(e => /z must be a whole number/.test(e)), "a spot without a whole-number z is refused");
nav.bnavSet(spot, "z", " -3531");
check(nav.bnavValidate(docs).some(e => /z must be a whole number/.test(e)), "a spot z with a space is refused (Integer.parseInt does not trim)");
nav.bnavSet(spot, "z", "-3531");
let refused = false;
try { nav.bnavParse('<a>\n\t<b x="1" /><c />\n</a>\n'); } catch (_){ refused = true; }
check(refused, "a file with two tags on one line is refused, not guessed at");

// 6. Flags as the zone review page counts them.
check(nav.bnavFlags(cruma, 5).some(f => /^thin: 2 spawns/.test(f)), "a 2-spawn area of a split ground is flagged thin");
check(!nav.bnavFlags(cruma, 1).some(f => /^thin/.test(f)), "a whole ground is never thin");

// 7. The map's jump ids are the zone review page's ids.
const names = zones.map(x => nav.bnavGet(x, "name"));
const py = childProcess.spawnSync("python3", ["-c", "import sys,json;sys.path.insert(0,sys.argv[1]);from build_zone_review import area_id;print(json.dumps([area_id(n) for n in json.load(sys.stdin)]))",
  path.join(ROOT, "tools", "zone_review")], { input: JSON.stringify(names), encoding: "utf8" });
if (py.status === 0) check(JSON.stringify(names.map(nav.bnavSlug)) === JSON.stringify(JSON.parse(py.stdout)), "bnavSlug matches area_id of build_zone_review.py for all " + names.length + " zones");
else console.log("  skip  python3 not found: slug check");

console.log(failures ? failures + " FAILED" : "all navigation layer checks passed");
process.exit(failures ? 1 : 0);
