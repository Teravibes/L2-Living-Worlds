/*
 * Regression harness for the custom bot import and export of the Living Population Custom bots page in
 * tools/l2admin/index.html (FPC-749): file parsing (JSON and key=value text), the row checks, the preview and the request ops.
 *
 * Usage: node tests/js/living_custom_import_test.js     (run from the project root, or anywhere)
 */
"use strict";
const fs = require("fs");
const path = require("path");

const ROOT = path.resolve(__dirname, "..", "..");
const PANEL = path.join(ROOT, "tools", "l2admin", "index.html");

let failures = 0;
const check = (cond, msg) => { if (cond) console.log("  ok    " + msg); else { failures++; console.log("  FAIL  " + msg); } };

const html = fs.readFileSync(PANEL, "utf8");
const scriptMatch = /<script>\s*"use strict";([\s\S]*?)<\/script>/.exec(html);
if (!scriptMatch){ console.log("FAIL  could not find the panel script block"); process.exit(1); }
const stubEl = () => {
  const el = {
    _children:[], classList:{ add(){}, remove(){}, toggle(){} }, style:{}, innerHTML:"",
    textContent:"", value:"", files:[], type:"", checked:false, dataset:{},
    appendChild(c){ el._children.push(c); return c; },
    querySelector(){ return null; }, querySelectorAll:() => [],
    addEventListener(){}, removeEventListener(){}, remove(){}, contains:() => false, focus(){},
    getBoundingClientRect:() => ({ left:0, top:0, right:100, bottom:20, width:100, height:20 }),
    getContext:() => null, onclick:null, onchange:null, firstChild:null
  };
  return el;
};
const sandbox = {
  window:{ addEventListener(){}, scrollX:0, scrollY:0 },
  document:{ getElementById:() => stubEl(), querySelectorAll:() => [],
    createElement:() => stubEl(), createTextNode:(t) => ({ nodeType:3, textContent:t }),
    body:stubEl(), addEventListener(){}, removeEventListener(){},
    documentElement:{ setAttribute(){}, getAttribute:() => "dark" } },
  localStorage:{ getItem:() => null, setItem(){} },
  indexedDB:{ open:() => ({}) },
  console, setTimeout, clearTimeout,
  URL:{ createObjectURL:() => "", revokeObjectURL(){} },
  DataView, Uint8Array,
  DOMParser: function(){ this.parseFromString = () => ({ querySelectorAll:() => [] }); }
};
const api = {};
new Function(...Object.keys(sandbox), "__api", scriptMatch[1] +
  "\n;Object.assign(__api,{lpState,lpCbParse,lpCbCheck,lpCbChecked,lpCbClassId,lpCbPreviewHtml,lpCbGuideHtml,lpCbSend,lpCustomListHtml,LP_CB_EXAMPLE});"
)(...Object.values(sandbox), api);
const { lpState, lpCbParse, lpCbCheck, lpCbChecked, lpCbClassId, lpCbPreviewHtml, lpCbGuideHtml, lpCustomListHtml, LP_CB_EXAMPLE } = api;

const towns = ["Giran", "Town of Aden"];
const born = { name: "Old", classId: 90, sex: "m", face: 1, hairStyle: 2, hairColor: 3, greed: 70, town: "Giran", startLevel: 10, born: true, enabled: true, deleted: false };
const check1 = (row, designs) => lpCbCheck(row, new Set(), designs || [], towns);

console.log(">>> parsing");
const json = lpCbParse('[{"Name":"Halvard","Class":"Phoenix Knight","hairStyle":3}]');
check(json.length === 1 && json[0].name === "Halvard" && json[0].hair === 3, "JSON list, keys any case, hairStyle read as hair");
check(lpCbParse('{"bots":[{"name":"A"},{"name":"B"}]}').length === 2, '{"bots": [...]} is read');
const text = lpCbParse("# my bots\nname=Halvard class=Phoenix_Knight sex=m hair=3 level=20\n\nname=Selene class=103 sex=f\n");
check(text.length === 2 && text[0].class === "Phoenix_Knight" && text[1].sex === "f", "text lines, # and blank lines skipped");
let threw = ""; try { lpCbParse("[oops"); } catch (e){ threw = e.message; }
check(/not valid JSON/.test(threw), "broken JSON says so");
threw = ""; try { lpCbParse('{"x":1}'); } catch (e){ threw = e.message; }
check(/list of bots/.test(threw), "a JSON object without bots says what it must hold");

console.log(">>> class names");
check(lpCbClassId("Phoenix Knight") === 90 && lpCbClassId("phoenix_knight") === 90 && lpCbClassId("90") === 90, "class by name, underscore or id");
check(lpCbClassId("Paladinn") === -1, "an unknown class is -1");

console.log(">>> row checks");
const ok = check1({ name: "Halvard", class: "Phoenix Knight", sex: "m", hair: 4, town: "town_of_aden", level: 20 });
check(ok.errors.length === 0 && ok.design.class === 90 && ok.design.race === "Human" && ok.design.town === "Town of Aden" && ok.design.greed === 50, "a good row: race from class, town matched, defaults filled");
check(check1({ name: "Bad Name!", class: 90 }).errors.some(e => /name/.test(e)), "bad name refused");
check(check1({ name: "Low", class: "Paladin" }).errors.some(e => /third class/.test(e)), "a second class is refused");
check(check1({ name: "Male", class: 90, sex: "m", hair: 5 }).errors.some(e => /hair must be 0-4/.test(e)), "male hair 5 refused");
check(check1({ name: "Fem", class: 103, sex: "f", hair: 6 }).errors.length === 0, "female hair 6 is fine");
check(check1({ name: "Lvl", class: 90, level: 81 }).errors.some(e => /level must be 1-80/.test(e)), "level 81 refused");
check(check1({ name: "Twn", class: 90, town: "Atlantis" }).errors.some(e => /unknown town/.test(e)), "unknown town refused");
check(check1({ name: "Vil", class: 90, town: "Starting village" }).design.town === "", "starting village is the empty town");
check(check1({ name: "Typo", class: 90, haircolour: 1 }).errors.some(e => /unknown field "haircolour"/.test(e)), "a misspelled field is named");
check(check1({ name: "NoClass" }).errors.some(e => /class is missing/.test(e)), "a new bot needs a class");
const seen = new Set();
lpCbCheck({ name: "Twice", class: 90 }, seen, [], towns);
check(lpCbCheck({ name: "twice", class: 90 }, seen, [], towns).errors.some(e => /twice in the file/.test(e)), "a name twice in the file is refused the second time");
const edit = check1({ name: "old", greed: 10 }, [born]);
check(edit.existing === born && edit.errors.length === 0 && edit.design.class === 90 && edit.design.hair === 2 && edit.design.greed === 10 && edit.design.town === "Giran", "an existing name edits it and keeps the fields left out");
check(check1({ name: "Old", class: 103 }, [born]).errors.some(e => /lock once/.test(e)), "a born bot's class cannot change");
check(check1({ name: "Tog", class: 90, on: "yes" }).on === true && check1({ name: "Tog", class: 90 }).on === null, "on read from the row, null when left out");

console.log(">>> example and guide");
check(LP_CB_EXAMPLE.every(r => lpCbCheck(Object.fromEntries(Object.entries(r).map(([k, v]) => [k.toLowerCase(), v])), new Set(), [], towns).errors.length === 0), "every example row passes the checks");
check(/Phoenix Knight/.test(lpCbGuideHtml()) && /0-4 male, 0-6 female/.test(lpCbGuideHtml()), "the guide lists the classes and the hair ranges");

console.log(">>> preview and send");
lpState.data = { customBots: { designs: [born], towns, log: [] } };
lpState.cbImport = { file: "bots.json", rows: [{ name: "New1", class: 90 }, { name: "Old", greed: 5 }, { name: "Bad!", class: 90 }], on: true };
const rows = lpCbChecked();
check(rows.length === 3 && rows.filter(r => !r.errors.length).length === 2, "two rows ready, one with a problem");
const prev = lpCbPreviewHtml();
check(/3 bot\(s\), 2 ready, 1 with problems/.test(prev) && /Create 2 bot\(s\)/.test(prev) && /cb-bad/.test(prev), "the preview counts rows and marks the bad one");
check(/id="cb_imp"/.test(lpCustomListHtml()) && /id="cb_exp"/.test(lpCustomListHtml()) && !/id="cb_exp"[^>]*disabled/.test(lpCustomListHtml()), "the Designs header has Import and Export (export on with designs)");
lpState.data = { customBots: { designs: [], towns, log: [] } };
check(/id="cb_exp"[^>]*disabled/.test(lpCustomListHtml()), "Export is greyed out with no designs");

if (failures){ console.log("\n" + failures + " FAILURE(S)"); process.exit(1); }
console.log("\nAll custom bot import checks passed.");
