/*
 * Regression harness for the "Give item" picker of the Living Population tab in tools/l2admin/index.html:
 * the slots a bot offers, the default (legal) lists, the grade/type/search narrowing, the confirmation sentence and the request entry.
 *
 * Usage: node tests/js/living_give_item_test.js     (run from the project root, or anywhere)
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
  "\n;Object.assign(__api,{lpGiveSlots,lpGiveCandidates,lpGiveFilter,lpGiveGradesOf,lpGiveSentence,lpGiveEntry,lpGiveMaxCount,lpGive});"
)(...Object.values(sandbox), api);
const { lpGiveSlots, lpGiveCandidates, lpGiveFilter, lpGiveGradesOf, lpGiveSentence, lpGiveEntry, lpGiveMaxCount, lpGive } = api;


const cat = [
  { i: 1, n: "Long Sword", c: "g", k: "WEAPON", t: "SWORD", g: 1, h: 0, m: 0 },
  { i: 2, n: "Staff", c: "g", k: "WEAPON", t: "BLUNT", g: 1, h: 1, m: 1 },
  { i: 3, n: "Heavy Sword S", c: "g", k: "WEAPON", t: "SWORD", g: 5, h: 0, m: 0 },
  { i: 4, n: "Mithril Breastplate", c: "g", k: "CHEST", t: "HEAVY", g: 1 },
  { i: 5, n: "Tunic", c: "g", k: "CHEST", t: "LIGHT", g: 1 },
  { i: 6, n: "Great Healing", c: "s", y: "potion", g: 0, s: 1 },
  { i: 7, n: "Recipe: Soulshot D", c: "r", p: 1463, pn: "Soulshot D", pg: 1, d: 0, l: 2, r: 100, u: 1 },
  { i: 8, n: "Recipe: Dwarven Thing", c: "r", p: 99, pn: "Thing", pg: 1, d: 1, l: 5, r: 60, u: 0 },
  { i: 9, n: "Recipe: Known", c: "r", p: 98, pn: "Known", pg: 1, d: 0, l: 1, r: 100, u: 1 }
];
lpGive.cat = { items: cat, byId: Object.fromEntries(cat.map(e => [e.i, e])) };
const bot = (hot) => ({ id: 7, name: "Tester", level: 30, hot, adena: 5000, give: {
  maxGrade: 1, armor: "HEAVY", weapons: ["SWORD"], mage: false, shield: true, hands: 1, supplies: [6],
  gear: { WEAPON: 1 }, craft: { dwarven: 0, common: 3 }, recipes: [9] } });
const slot = (b, k) => lpGiveSlots(b).find(s => s.key === k);
const ids = (l) => l.map(e => e.i).join(",");

console.log(">>> slots");
check(slot(bot(false), "bag").off === true, "a simulated bot cannot take bag items");
check(slot(bot(true), "bag").off === false, "a live bot can");
check(slot(bot(false), "WEAPON").now === "Long Sword", "the slot shows what the bot holds");

console.log(">>> default lists show what the bot may use");
check(ids(lpGiveCandidates(bot(true), slot(bot(true), "WEAPON"), false)) === "1", "weapon: its own type and grade only");
check(ids(lpGiveCandidates(bot(true), slot(bot(true), "WEAPON"), true)) === "1,2,3", "show everything lifts the filter");
check(ids(lpGiveCandidates(bot(true), slot(bot(true), "CHEST"), false)) === "4", "chest: its armor kind");
check(ids(lpGiveCandidates(bot(true), slot(bot(true), "potion"), false)) === "6", "supplies: the legal ones");
check(ids(lpGiveCandidates(bot(true), slot(bot(true), "recipe"), false)) === "7", "recipes: learnable (craft level, not known, dwarven book needs dwarven skill)");
check(ids(lpGiveCandidates(bot(false), slot(bot(false), "recipe"), false)) === "7", "cold bot: only recipes the crafting model can use");

console.log(">>> narrowing");
const w = slot(bot(true), "WEAPON");
check(ids(lpGiveFilter(w, cat.filter(e => e.k === "WEAPON"), "5", "", "")) === "3", "by grade");
check(ids(lpGiveFilter(w, cat.filter(e => e.k === "WEAPON"), "", "BLUNT", "")) === "2", "by type");
check(ids(lpGiveFilter(w, cat, "", "", "staff")) === "2", "by search text");
check(ids(lpGiveFilter(w, cat, "", "", "3")) === "3", "by item id typed in search");
check(lpGiveGradesOf(cat.filter(e => e.k === "WEAPON")).join() === "5,1", "grades list, best first");

console.log(">>> confirmation and request");
check(lpGiveSentence(bot(true), w, cat[0], 1) === "Equips Long Sword on Tester (replaces Long Sword).", "equip sentence names the replaced piece: " + lpGiveSentence(bot(true), w, cat[0], 1));
check(/^Teaches Tester Recipe: Soulshot D/.test(lpGiveSentence(bot(true), slot(bot(true), "recipe"), cat[6], 1)), "recipe sentence says teach");
check(lpGiveSentence(bot(true), slot(bot(true), "adena"), null, 1000) === "Gives Tester 1,000 adena (it has 5,000).", "adena sentence");
const e = lpGiveEntry(bot(true), w, cat[0], 5, false);
check(e.kind === "EQUIP" && e.slot === "WEAPON" && e.item === 1 && e.count === 1 && e.bot === 7 && e.force === false && /^g[a-z0-9]+$/.test(e.id), "equip entry");
const a = lpGiveEntry(bot(true), slot(bot(true), "adena"), null, 1000, false);
check(a.kind === "ADENA" && a.count === 1000 && a.item === undefined, "adena entry has no item");
check(lpGiveEntry(bot(true), w, null, 1, false) === null, "no item, no entry");
check(lpGiveMaxCount(slot(bot(true), "adena")) === 2000000000, "adena cap matches the server");

if (failures){ console.log("\n" + failures + " FAILED"); process.exit(1); }
console.log("\nall ok");
