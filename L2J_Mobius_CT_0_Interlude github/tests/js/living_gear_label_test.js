/*
 * Regression harness for the gear line of the Living Population bot panel in tools/l2admin/index.html.
 *
 * Bots buy gear one slot at a time, so the old gear tier stays 0 and the panel used to call every such bot
 * "Starter gear (tier 0)" whatever it wore. The line now counts the worn pieces by grade, and the Gear
 * ranking sorts by their average grade. Bots whose pieces carry no grade keep the old tier line.
 *
 * Usage: node tests/js/living_gear_label_test.js     (run from the project root, or anywhere)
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
  "\n;Object.assign(__api,{lpGear,lpGearScore,LP_RANKS,lpAdenaByGradeHtml});"
)(...Object.values(sandbox), api);
const { lpGear, lpGearScore, LP_RANKS, lpAdenaByGradeHtml } = api;

const piece = (slot, item, grade) => (grade === undefined ? { slot, item } : { slot, item, grade });
const mixed = {
  gearTier: 0, gearLevel: 0, gearGrade: "none",
  equipment: [
    piece("Weapon", "Apprentice Adventurer's Long Sword", "none"), piece("Shield", "Hoplon", "D"),
    piece("Chest", "Mithril Breastplate", "D"), piece("Legs", "Mithril Gaiters", "D"),
    piece("Head", "Bronze Helmet", "none"), piece("Necklace", "Necklace of Wisdom", "D"),
    piece("Arrows", "Wooden Arrow")
  ]
};

console.log(">>> gear line from what the bot wears");
check(lpGear(mixed) === "Wears 4 D-grade, 2 no-grade pieces", "counts worn pieces by grade, best grade first: " + lpGear(mixed));
check(!/Starter gear/.test(lpGear(mixed)), "a bot with its own gear is not called starter gear");
check(lpGear({ gearTier: 0, gearLevel: 0, gearGrade: "none", equipment: [piece("Weapon", "Gladius", "D")] }) === "Wears 1 D-grade piece", "one piece reads singular");

console.log(">>> old tier line when no piece has a grade");
check(lpGear({ gearTier: 0, gearLevel: 0, gearGrade: "none" }) === "Starter gear (tier 0)", "no item list keeps the tier line");
check(lpGear({ gearTier: 2, gearLevel: 20, gearGrade: "D", equipment: [piece("Arrows", "Wooden Arrow")] }) === "D-grade set for level 20 (tier 2)", "pieces without a grade keep the tier line");

console.log(">>> Gear ranking");
check(Math.abs(lpGearScore(mixed) - 4 / 6) < 1e-9, "score is the average grade of the graded pieces");
check(lpGearScore({ gearGrade: "C" }) === 2, "without an item list the score is the tier's grade");
check(LP_RANKS.gear.value({ equipment: [piece("Chest", "Full Plate Armor", "C")] }) > LP_RANKS.gear.value(mixed), "a C-grade bot ranks above a mostly D-grade bot");

console.log(">>> Adena rankings (FPC-611)");
const earners = [
  { id: 1, name: "Ana", level: 25, adena: 1000, adenaEarned: 5000, incomeRate: 300 },
  { id: 2, name: "Bo", level: 30, adena: 3000, adenaEarned: 9000, incomeRate: 900 },
  { id: 3, name: "Cy", level: 45, adena: 50000, adenaEarned: 200000, incomeRate: 0 }
];
check(LP_RANKS.earned.value(earners[1]) === 9000 && LP_RANKS.income.value(earners[1]) === 900, "earned and adena an hour rankings read the snapshot counters");
const byGrade = lpAdenaByGradeHtml(earners);
check(/<b>D<\/b>[\s\S]*?<td class="n">2<\/td><td class="n">2,000<\/td><td class="n">7,000<\/td><td class="n">600<\/td>/.test(byGrade), "D grade row averages the two D grade bots");
check(/Bo<\/span>/.test(byGrade), "the top earner of a grade is the best adena an hour");
check(/<b>C<\/b>[\s\S]*?<td class="n">0<\/td><td>-<\/td>/.test(byGrade), "a grade with no hunting yet shows no top earner");
check(!/No grade/.test(byGrade), "grades without bots are left out");

console.log(failures ? failures + " check(s) failed" : "all checks passed");
process.exit(failures ? 1 : 0);
