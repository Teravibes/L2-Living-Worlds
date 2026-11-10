/*
 * Regression harness for the list-entry settings in tools/l2admin/index.html (the Adena amount and
 * Adena chance rows of the Drops & Spoil page).
 *
 * Adena is item 57 in DropAmountMultiplierByItemId and DropChanceMultiplierByItemId. The stock server
 * applies that entry instead of DeathDropAmountMultiplier and DeathDropChanceMultiplier, so the panel
 * edits the 57 entry on its own and must leave every other entry of the list untouched.
 *
 * Usage: node tests/js/rates_list_entry_test.js     (run from the project root, or anywhere)
 */
"use strict";
const fs = require("fs");
const path = require("path");

const ROOT = path.resolve(__dirname, "..", "..");
const PANEL = path.join(ROOT, "tools", "l2admin", "index.html");
const RATES = path.join(ROOT, "dist", "game", "config", "Rates.ini");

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
  "\n;Object.assign(__api,{parseIni,serializeIni,getVal,setVal,savedVal,isModified,state,PANELS,refreshDirtyUI:()=>{}});"
)(...Object.values(sandbox), api);
const { parseIni, serializeIni, getVal, setVal, savedVal, isModified, state, PANELS } = api;

const original = fs.readFileSync(RATES, "utf8");
const load = (text) => {
  const f = parseIni(text);
  f.original = text; f.relPath = "game/config/Rates.ini"; f.dirty = false;
  state.files["Rates.ini"] = f;
  return f;
};
const AMOUNT = "DropAmountMultiplierByItemId:57", CHANCE = "DropChanceMultiplierByItemId:57";

console.log(">>> Adena rows on the Drops & Spoil page");
{
  const drops = PANELS.find(p => p.id === "drops");
  const keys = drops.fields.map(fd => fd.key);
  check(keys.includes(AMOUNT) && keys.includes(CHANCE), "the page has Adena amount and Adena chance rows");
  check(drops.fields.filter(fd => fd.key === AMOUNT || fd.key === CHANCE).every(fd => fd.default === "1"), "both default to 1");
}

console.log(">>> reading the 57 entry");
{
  load(original);
  check(getVal("Rates.ini", AMOUNT) === "1", "adena amount reads 1 from the shipped Rates.ini");
  check(getVal("Rates.ini", CHANCE) === "1", "adena chance reads 1 from the shipped Rates.ini");
  check(savedVal("Rates.ini", AMOUNT) === "1" && !isModified("Rates.ini", AMOUNT), "an untouched entry is not modified");
}

console.log(">>> writing the 57 entry");
{
  const f = load(original);
  const listBefore = getVal("Rates.ini", "DropAmountMultiplierByItemId");
  setVal("Rates.ini", AMOUNT, "100");
  const listAfter = getVal("Rates.ini", "DropAmountMultiplierByItemId");
  check(getVal("Rates.ini", AMOUNT) === "100", "adena amount now reads 100");
  check(listAfter === listBefore.replace(/^57,1;/, "57,100;"), "only the 57 entry changed (" + listAfter + ")");
  check(isModified("Rates.ini", AMOUNT) && f.dirty, "the row and the file show as changed");
  const before = original.split("\n"), after = serializeIni(f).split("\n");
  const changed = after.filter((l, i) => l !== before[i]);
  check(changed.length === 1 && /^DropAmountMultiplierByItemId = 57,100;6656,1;/.test(changed[0]), "one line of Rates.ini changed");
  check(getVal("Rates.ini", CHANCE) === "1", "adena chance is untouched");
  setVal("Rates.ini", AMOUNT, "1");
  check(serializeIni(f) === original, "setting it back to 1 restores the file byte for byte");
}

console.log(">>> blank, malformed and missing entries");
{
  const f = load(original);
  setVal("Rates.ini", AMOUNT, "");
  setVal("Rates.ini", AMOUNT, "5;6");
  check(serializeIni(f) === original, "a blank or malformed value leaves the list alone");
  load(original.replace(/^DropChanceMultiplierByItemId = .*$/m, "DropChanceMultiplierByItemId = 6656,2"));
  check(getVal("Rates.ini", CHANCE) === null, "a list without 57 reads as missing");
  setVal("Rates.ini", CHANCE, "3");
  check(getVal("Rates.ini", "DropChanceMultiplierByItemId") === "57,3;6656,2", "writing adds the 57 entry and keeps the rest");
  const g = load(original.replace(/^DropAmountMultiplierByItemId = .*\n/m, ""));
  check(getVal("Rates.ini", AMOUNT) === null, "a file without the list reads as missing");
  setVal("Rates.ini", AMOUNT, "50");
  check(/\nDropAmountMultiplierByItemId = 57,50$/.test(serializeIni(g)), "writing appends the list with the 57 entry");
}

console.log(failures ? failures + " check(s) failed" : "all checks passed");
process.exit(failures ? 1 : 0);
