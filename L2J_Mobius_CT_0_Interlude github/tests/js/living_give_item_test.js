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
  "\n;Object.assign(__api,{lpAddRequest,lpWriteRequest,lpGiveSlots,lpGiveCandidates,lpGiveFilter,lpGiveGradesOf,lpGiveSentence,lpGiveEntry,lpGiveMaxCount,lpGive,lpReadRequestFile,lpGiveTimedOut,lpState,LP_GIVE_GEAR,lpOpenGive,lpGiveOffline,lpGiveEnchantable,lpGiveMaxEnchant,lpGiveSend});"
)(...Object.values(sandbox), api);
const { lpAddRequest, lpWriteRequest, lpGiveSlots, lpGiveCandidates, lpGiveFilter, lpGiveGradesOf, lpGiveSentence, lpGiveEntry, lpGiveMaxCount, lpGive, lpReadRequestFile, lpGiveTimedOut, lpState, LP_GIVE_GEAR, lpOpenGive, lpGiveOffline, lpGiveEnchantable, lpGiveMaxEnchant, lpGiveSend } = api;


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
// The server's "give" object: what the bot wears and knows, and its verdict on what it may take (legal per gear kind, supplies, recipes).
const bot = (hot) => ({ id: 7, name: "Tester", level: 30, hot, adena: 5000, give: {
  legal: { WEAPON: [1], CHEST: [4] }, supplies: [6], recipeLegal: hot ? [7, 8] : [7],
  gear: { WEAPON: 1 }, recipes: [9] } });
const slot = (b, k) => lpGiveSlots(b).find(s => s.key === k);
const ids = (l) => l.map(e => e.i).join(",");

console.log(">>> slots");
check(slot(bot(false), "bag").off === true, "a simulated bot without the server's bag flag cannot take bag items");
check(slot(bot(true), "bag").off === false, "a live bot can");
const coldBag = Object.assign(bot(false), {}); coldBag.give = Object.assign({}, coldBag.give, { bag: 1 });
check(slot(coldBag, "bag").off === false, "a simulated bot can when the server keeps its items (give.bag)");
check(/^Puts 1 Long Sword in Tester's bag, and wears it at once if it beats what it wears\.$/.test(lpGiveSentence(coldBag, slot(coldBag, "bag"), cat[0], 1)), "a simulated bot's sentence says its own bag look weighs gear at once");
check(slot(bot(false), "WEAPON").now === "Long Sword", "the slot shows what the bot holds");

console.log(">>> default lists show what the server says the bot may take");
check(ids(lpGiveCandidates(bot(true), slot(bot(true), "WEAPON"), false)) === "1", "weapon: the server's legal ids");
check(ids(lpGiveCandidates(bot(true), slot(bot(true), "WEAPON"), true)) === "1,2,3", "show everything lifts the filter");
check(ids(lpGiveCandidates(bot(true), slot(bot(true), "CHEST"), false)) === "4", "chest: the server's legal ids");
check(ids(lpGiveCandidates(bot(true), slot(bot(true), "LEGS"), false)) === "", "a kind the server lists nothing for shows nothing");
check(ids(lpGiveCandidates(bot(true), slot(bot(true), "potion"), false)) === "6", "supplies: the legal ones");
check(ids(lpGiveCandidates(bot(true), slot(bot(true), "recipe"), false)) === "7,8", "live bot: the recipes the server says it can learn");
check(ids(lpGiveCandidates(bot(false), slot(bot(false), "recipe"), false)) === "7", "cold bot: its own list");
check(ids(lpGiveCandidates(bot(true), slot(bot(true), "bag"), false)).split(",").length === cat.length, "the bag takes anything");

console.log(">>> cross-check with the server (tests/js/fixtures/give_legal.json, also read by GiveItemsTest)");
const fx = JSON.parse(fs.readFileSync(path.join(ROOT, "tests", "js", "fixtures", "give_legal.json"), "utf8"));
const fxCat = fx.pieces.map(p => Object.assign({ c: "g" }, p));
lpGive.cat = { items: fxCat, byId: Object.fromEntries(fxCat.map(e => [e.i, e])) };
const fxBot = { id: 1, name: "Fx", level: fx.level, hot: false, give: { legal: fx.legal, gear: fx.worn, supplies: [], recipeLegal: [], recipes: [] } };
LP_GIVE_GEAR.forEach(g => {
  const sl = slot(fxBot, g[0]);
  const want = (fx.legal[g[2]] || []).slice().sort((x, y) => x - y).join(",");
  check(lpGiveCandidates(fxBot, sl, false).map(e => e.i).sort((x, y) => x - y).join(",") === want, g[0] + ": the picker lists exactly the server's legal ids (" + want + ")");
  check(lpGiveCandidates(fxBot, sl, true).length === fxCat.filter(e => e.k === g[2]).length, g[0] + ": show everything lists the whole kind");
});
lpGive.cat = { items: cat, byId: Object.fromEntries(cat.map(e => [e.i, e])) };

console.log(">>> narrowing");
const w = slot(bot(true), "WEAPON");
check(ids(lpGiveFilter(w, cat.filter(e => e.k === "WEAPON"), "5", "", "")) === "3", "by grade");
check(ids(lpGiveFilter(w, cat.filter(e => e.k === "WEAPON"), "", "BLUNT", "")) === "2", "by type");
check(ids(lpGiveFilter(w, cat, "", "", "staff")) === "2", "by search text");
check(ids(lpGiveFilter(w, cat, "", "", "3")) === "3", "by item id typed in search");
check(lpGiveGradesOf(cat.filter(e => e.k === "WEAPON")).join() === "5,1", "grades list, best first");

console.log(">>> confirmation and request");
check(lpGiveSentence(bot(true), w, cat[0], 1) === "Equips Long Sword on Tester; Long Sword goes to its bag.", "equip sentence says the replaced piece goes to its bag: " + lpGiveSentence(bot(true), w, cat[0], 1));
const ears = Object.assign(bot(true), { give: { gear: { EAR1: 1 } } });
check(lpGiveSentence(ears, slot(ears, "EAR1"), cat[0], 1) === "Equips Long Sword on Tester.", "an earring with the other side free goes there and takes nothing off");
ears.give.gear.EAR2 = 2;
check(lpGiveSentence(ears, slot(ears, "EAR1"), cat[0], 1) === "Equips Long Sword on Tester; Long Sword goes to its bag.", "with both sides worn the chosen one goes to its bag");
check(lpGiveSentence(bot(true), slot(bot(true), "bag"), cat[5], 3) === "Puts 3 " + cat[5].n + " in Tester's bag.", "a potion in a live bot's bag is a plain bag item: " + lpGiveSentence(bot(true), slot(bot(true), "bag"), cat[5], 3));
check(lpGiveSentence(coldBag, slot(coldBag, "bag"), cat[5], 4) === "Gives Tester 4 " + cat[5].n + " (to its supplies, as the supply slots do).", "a potion in a simulated bot's Bag slot goes to its supplies: " + lpGiveSentence(coldBag, slot(coldBag, "bag"), cat[5], 4));
check(lpGiveSentence(coldBag, slot(coldBag, "bag"), cat[7], 1) === "Puts 1 " + cat[7].n + " in Tester's bag.", "a recipe item in a simulated bot's bag is a plain bag item: " + lpGiveSentence(coldBag, slot(coldBag, "bag"), cat[7], 1));
check(/^Teaches Tester Recipe: Soulshot D/.test(lpGiveSentence(bot(true), slot(bot(true), "recipe"), cat[6], 1)), "recipe sentence says teach");
check(lpGiveSentence(bot(true), slot(bot(true), "adena"), null, 1000) === "Gives Tester 1,000 adena (it has 5,000).", "adena sentence");
const e = lpGiveEntry(bot(true), w, cat[0], 5, false);
check(e.kind === "EQUIP" && e.slot === "WEAPON" && e.item === 1 && e.count === 1 && e.bot === 7 && e.force === false && /^g[a-z0-9]+$/.test(e.id), "equip entry");
const a = lpGiveEntry(bot(true), slot(bot(true), "adena"), null, 1000, false);
check(a.kind === "ADENA" && a.count === 1000 && a.item === undefined, "adena entry has no item");
check(lpGiveEntry(bot(true), w, null, 1, false) === null, "no item, no entry");
check(lpGiveMaxCount(slot(bot(true), "adena")) === 2000000000, "adena cap matches the server");

console.log(">>> giving up on an unanswered request");
const realNow = Date.now;
let clock = 1000000;
Date.now = () => clock;
lpState.data = { generatedAt: 500 };
check(!lpGiveTimedOut(500), "no newer snapshot: it waits (the server may be off; it applies it at its next start)");
lpState.data = { generatedAt: 800 };
check(!lpGiveTimedOut(500), "a newer snapshot: it waits a minute more");
clock += 59000;
check(!lpGiveTimedOut(500), "still within the minute");
clock += 2000;
check(lpGiveTimedOut(500), "a minute after the snapshot moved on it gives up");
Date.now = realNow;

console.log(">>> enchant box and request");
const wslot = slot(bot(true), "WEAPON");
check(lpGiveEnchantable(bot(true), wslot, cat[0]) === true, "gear in an equip slot shows the enchant box");
check(lpGiveEnchantable(bot(true), slot(bot(true), "bag"), cat[0]) === true, "gear to a live bot's bag shows it");
check(lpGiveEnchantable(coldBag, slot(coldBag, "bag"), cat[0]) === true && lpGiveEnchantable(bot(false), slot(bot(false), "bag"), cat[0]) === false, "gear to a simulated bot's bag shows it when the server keeps its items (give.bag)");
check(lpGiveEnchantable(bot(true), slot(bot(true), "potion"), cat[5]) === false && lpGiveEnchantable(bot(true), slot(bot(true), "bag"), cat[5]) === false, "supplies do not");
check(lpGiveEnchantable(bot(true), wslot, null) === false, "no item: hidden");
check(lpGiveSentence(bot(true), wslot, cat[0], 1, 6) === "Equips +6 Long Sword on Tester; Long Sword goes to its bag.", "the sentence says +6: " + lpGiveSentence(bot(true), wslot, cat[0], 1, 6));
check(lpGiveSentence(bot(true), wslot, cat[0], 1, 0) === "Equips Long Sword on Tester; Long Sword goes to its bag.", "+0 reads as before");
check(lpGiveEntry(bot(true), wslot, cat[0], 1, false, 6).enchant === 6, "the request carries enchant");
check(lpGiveEntry(bot(true), slot(bot(true), "potion"), cat[5], 3, false, 6).enchant === undefined, "a supply request carries none");
check(lpGiveMaxEnchant({ give: { maxEnchant: 12 } }) === 12, "the max comes from the snapshot's give object");
check(lpGiveMaxEnchant(bot(true)) === null, "neither the give object nor the catalog carries one: no upper limit here");
lpGive.cat.maxEnchant = 15;
check(lpGiveMaxEnchant(bot(true)) === 15 && lpGiveMaxEnchant({ give: { maxEnchant: 12 } }) === 12, "the catalog's max is used with the server off; the bot's own wins");
lpGive.cat.maxEnchant = undefined;

console.log(">>> server off: opens from the last snapshot");
Date.now = () => 1000000;
lpState.snapFileTime = 1000000 - 31000;
check(lpGiveOffline() === true, "a snapshot file written more than 30 s ago means the server is off");
lpState.data = { generatedAt: 1000000 + 9e9 }; // sim time far ahead after a sped-up run: the file's wall time decides
check(lpGiveOffline() === true, "a generatedAt far in the future does not hide a stopped server");
lpState.snapFileTime = 1000000 - 5000;
check(lpGiveOffline() === false, "a freshly written file does not");
lpState.data = { generatedAt: 1000000, writtenAt: 1000000 - 31000 }; // the launcher's file time is always "now"
check(lpGiveOffline() === true, "an old writtenAt means off even when the file time is now");
lpState.snapFileTime = 1000000 - 31000;
lpState.data = { generatedAt: 1000000, writtenAt: 1000000 - 5000 };
check(lpGiveOffline() === false, "a fresh writtenAt means on even with an old file time");
lpState.data = {};
check(lpGiveOffline() === true, "no writtenAt: the file time decides");
lpState.snapFileTime = 0;
check(lpGiveOffline() === false, "neither known: not off");
lpState.snapFileTime = 1000000 - 31000;
lpState.data = { generatedAt: 1000000 - 31000 };
const noGive = { id: 8, name: "Quiet", level: 30, hot: false, adena: 10, equipment: [{ slot: "weapon", item: "Old Blade", id: 9 }] };
const offSlots = lpGiveSlots(noGive, true);
check(offSlots.find(x => x.key === "WEAPON").now === "Old Blade (at last snapshot)", "'now wearing' comes from the snapshot and is labelled: " + offSlots.find(x => x.key === "WEAPON").now);
check(offSlots.find(x => x.key === "bag").off === false, "the bag is left to the server's answer");
check(ids(lpGiveCandidates(noGive, offSlots.find(x => x.key === "WEAPON"), true)) === "1,2,3", "show-everything lists with no give data");
process.on("unhandledRejection", () => {}); // the stubbed page has no real modal to mount in
lpGive.g = null; lpGive.asking = null;
lpOpenGive(noGive);
check(lpGive.asking === null && lpGive.g && lpGive.g.offline === true, "a stale snapshot opens the picker at once, with no describe asked");
lpGive.g = null;
lpState.snapFileTime = 1000000 - 5000;
lpOpenGive(noGive);
check(lpGive.g === null, "a fresh snapshot without give data still asks the server first");
Date.now = realNow;

(async () => {
  await new Promise(r => setTimeout(r, 10));
  process.removeAllListeners("unhandledRejection"); // only the stubbed modal's rejection above was expected
  console.log(">>> the request file");
  const dirWith = (text, err) => ({ getFileHandle: async () => { if (err) { const e = new Error(err); e.name = err; throw e; } return { getFile: async () => ({ text: async () => text }) }; } });
  check(JSON.stringify(await lpReadRequestFile(dirWith(null, "NotFoundError"))) === "{}", "no file: an empty request");
  check(JSON.stringify(await lpReadRequestFile(dirWith("  "))) === "{}", "an empty file: an empty request");
  check((await lpReadRequestFile(dirWith('{"remove":[{"id":1}]}'))).remove.length === 1, "a waiting request is read");
  check(await lpReadRequestFile(dirWith('{"remove":[{"id"')) === null, "a file it cannot parse is refused, never overwritten as empty");
  check(await lpReadRequestFile(dirWith("[1]")) === null, "a file that is not a request object is refused");
  check(await lpReadRequestFile(dirWith(null, "NotReadableError")) === null, "a file it cannot read is refused");

  console.log(">>> writing the request file back never brings back a gift the server answered");
  // The server may take the file between the page's read and write; the page then writes back a gift the server applied, and a
  // restart (which forgets the ids it saw) would apply it again. Gifts answered in the results file, or shown answered here, are dropped.
  const files = {};
  const fakeDir = { getFileHandle: async (name, opt) => {
    if (!(name in files) && !(opt && opt.create)){ const e = new Error("NotFoundError"); e.name = "NotFoundError"; throw e; }
    return { getFile: async () => ({ text: async () => files[name] }),
      createWritable: async () => { let t = ""; return { write: async (x) => { t += x; }, close: async () => { files[name] = t; } }; } };
  } };
  lpState.logDir = fakeDir;
  const giftIds = () => (JSON.parse(files["LivingPopulation-requests.json"]).give || []).map(e => e.id).join(",");
  const seed = () => {
    files["LivingPopulation-requests.json"] = JSON.stringify({ give: [{ id: "gA" }, { id: "gB" }, { id: "gC" }] });
    files["LivingPopulation-give-results.json"] = JSON.stringify({ results: [{ id: "gA", status: "ok", message: "done", at: 1 }] });
  };
  lpGive.sent = [{ id: "gB", state: "refused", message: "no" }, { id: "gC", state: "waiting", text: "x" }];
  seed();
  await lpAddRequest(req => { req.give = req.give.concat([{ id: "gD" }]); });
  check(giftIds() === "gC,gD", "a new gift: answered ones (results file, or answered here) are dropped, waiting ones kept: " + giftIds());
  seed();
  await lpWriteRequest([{ id: 5, name: "Five" }], null, false);
  check(giftIds() === "gC", "a removal write drops them too: " + giftIds());
  delete files["LivingPopulation-give-results.json"];
  files["LivingPopulation-requests.json"] = JSON.stringify({ give: [{ id: "gA" }] });
  await lpWriteRequest([], null, false);
  check(giftIds() === "gA", "no results file yet: nothing is dropped");
  console.log(">>> a gift sent while the server is off is queued");
  Date.now = () => 1000000;
  lpState.snapFileTime = 1000000 - 31000;
  files["LivingPopulation-requests.json"] = "{}";
  delete files["LivingPopulation-give-results.json"];
  lpGive.sent = [];
  await lpGiveSend({ b: noGive, slotKey: "WEAPON", item: cat[0], count: 1, enchant: 6, showAll: false, offline: true, mask: { querySelector: () => ({ querySelector: () => null }) } });
  const queuedGift = (JSON.parse(files["LivingPopulation-requests.json"]).give || [])[0];
  check(queuedGift && queuedGift.enchant === 6 && queuedGift.kind === "EQUIP" && queuedGift.force === false, "the gift is written to the request file with its enchant, force off");
  check(lpGive.sent[0] && lpGive.sent[0].queued === true && lpGive.sent[0].state === "waiting" && /\+6 Long Sword/.test(lpGive.sent[0].text), "it is shown as queued, with +6 in its text");
  check(!lpGiveTimedOut(lpGive.sent[0].snap), "and is not reported lost while no newer snapshot has come");
  files["LivingPopulation-requests.json"] = "{}";
  await lpGiveSend({ b: noGive, slotKey: "WEAPON", item: cat[0], count: 1, enchant: 40, showAll: false, offline: true, mask: { querySelector: () => ({ querySelector: () => null }) } });
  check((JSON.parse(files["LivingPopulation-requests.json"]).give || []).some(e => e.enchant === 40), "with no known max the request still goes (the server checks)");
  Date.now = realNow;
  if (failures){ console.log("\n" + failures + " FAILED"); process.exit(1); }
  console.log("\nall ok");
})();
