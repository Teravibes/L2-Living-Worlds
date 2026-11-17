/*
 * Regression harness for the History view of the Living Population tab (tools/l2admin/src/living-history.js, built into index.html).
 *
 * The History view replays the analysis export (samples.csv, decisions.jsonl, economy.jsonl, rotated .1 copies) and
 * must stay responsive on huge runs, so the checks here are the thinning and sampling rules and the numbers that
 * come out of them: the sample interval is measured before thinning, a thinned run keeps its hunting time and each
 * bot's last row, the decision reservoir and the economy decimator keep their first/last item, hot-vs-cold and A/B
 * compare behave on noise and on a real difference, and a whole run loads from in-memory folders in the real export
 * format. The panel script is read from index.html and evaluated in a stub, so the shipping code is tested.
 *
 * Usage: node tests/js/living_history_test.js     (run from the project root, or anywhere)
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
  "\n;Object.assign(__api,{lpHRng,LpHReservoir,LpHDecimator,LpHDecisionKeeper,LpHSampleThinner,lpHCsvFields,lpHSampleRow,lpHReadLines,lpHLoadRun,lpHParity,lpHCompare,lpHWhy," +
  "lpHEconomy,lpHBotsAt,lpHFrameTimes,lpHPosition,lpHParseAnchors,lpHThinDecisions,lpHSimLabel,lpHOrderFiles,lpHFiles,lpHLoadEconomy,lpHDecisionsPerBot,lpHSpanTuple,lpHRatesOf,LpHRateAccumulator,lpHSpanOf});"
)(...Object.values(sandbox), api);
const A = api;
// The same script with a storage that refuses everything (private mode, a blocked or full storage).
const noStore = { getItem(){ throw new Error("SecurityError"); }, setItem(){ throw new Error("QuotaExceededError"); } };
const B = {};
new Function(...Object.keys(sandbox), "__api", scriptMatch[1] + "\n;Object.assign(__api,{lpHReplayRows,lpHistChange});")(...Object.values(Object.assign({}, sandbox, { localStorage: noStore })), B);

const HOUR = 3600000;
const HEADER_OLD = "t,sim,id,name,class,class_name,level,exp_into_level,exp_total,adena,activity,zone,town,gear_tier,soulshots,escapes,deaths,kills,adena_earned,items_worth,phase,clan_id";
const HEADER_NEW = HEADER_OLD + ",x,y,z,pos_kind";
const T0 = 1700000000000;

// A run in the real export format: 6 bots, 40 samples a quarter hour; the first three go hot after step 20. fast scales the cold kill rate.
function writeRun(neu, seed, killRate) {
  killRate = killRate || 3.0;
  let r = A.lpHRng(seed || 1);
  const lines = [neu ? HEADER_NEW : HEADER_OLD];
  const decisions = [];
  for (let step = 0; step < 40; step++) {
    const t = T0 + step * HOUR / 4;
    for (let bot = 0; bot < 6; bot++) {
      const phase = (bot < 3 && step >= 20) ? "hot" : "cold";
      const kills = step * killRate * (phase === "cold" ? 1.0 : 1.2) * 0.25 + bot + r() * 0.5;
      const row = [t, "x", bot, "Bot" + bot, 10 + bot % 2, bot % 2 ? "Fighter" : "Mystic", 20 + Math.floor(step / 8), 100, 1000 * step + 5 * bot, 5000 + step, "hunting",
        "Talking Island newbie grounds", "", 1, 0, 0, 0, kills.toFixed(1), 0, 0, phase, 0];
      if (neu) {
        const kind = ["live", "fight", "zone", "town", "none", "travel"][bot];
        if (kind === "none") row.push("", "", "", "none"); else row.push(-84000 + step * 50 + bot * 30, 244000 + bot * 20, -3600, kind);
      }
      lines.push(row.join(","));
    }
    if (step % 5 === 0) {
      const d = { t, sim: "x", id: 0, name: "Bot0", class_name: "Mystic", level: 20, activity: "hunting", zone: "Talking Island newbie grounds", text: "hunt at " + step };
      if (neu) {
        d.considered = [{ goal: "hunt", priority: 0.9, reason: "level", blocker: null }, { goal: "shop", priority: 0.2, reason: "adena", blocker: "no money" }];
        d.chosen = { goal: "hunt", priority: 0.9, reason: "level", blocker: null };
      }
      decisions.push(JSON.stringify(d));
    }
  }
  const files = { "LivingPopulation-samples.csv": lines.join("\n") + "\n", "LivingPopulation-decisions.jsonl": decisions.join("\n") + "\n" };
  if (neu) {
    const econ = [];
    for (let s = 0; s < 10; s++) {
      econ.push({ t: T0 + s * HOUR / 4, sim: "x", cold_bots: 6, cold_adena: s === 3 ? null : 1000 + s, window_ms: 1800000, adena_created: s === 4 ? null : s * 10, adena_removed: s * 4, shot_demand_hours: 6,
        towns: [{ town: "Aden", stock_count: s, stock_value: 500 * s, top: [{ item: 57, count: s, price: 100 + s }], shots: [{ grade: "D", fired_per_hour: 2.5, wanted_per_hour: 3.0, stock: s }] },
                { town: "Giran", stock_count: 1, stock_value: 9, top: [], shots: null }] });
    }
    files["LivingPopulation-economy.jsonl"] = econ.map(e => JSON.stringify(e)).join("\n") + "\n";
  }
  return files;
}
// A folder handle over in-memory files, like the ones the panel gets (getFileHandle -> getFile -> a File/Blob).
function memDir(files) {
  return {
    async getFileHandle(name) {
      if (!(name in files)) { const e = new Error("not found"); e.name = "NotFoundError"; throw e; }
      return { async getFile() { return new Blob([files[name]]); } };
    },
    async *values() { for (const name of Object.keys(files)) yield { kind: "file", name }; }
  };
}
// memDir, but the server appends `extra` to file `name` after it was first opened (a run still being written).
function memDirGrowing(files, name, extra) {
  const dir = memDir(files);
  let opened = 0;
  return {
    async getFileHandle(n) {
      const h = await dir.getFileHandle(n);
      if (n !== name) return h;
      return { async getFile() { return new Blob([files[n] + (opened++ ? extra : "")]); } };
    },
    values: dir.values
  };
}
// Rows through the thinner as the loader feeds them; header HEADER_OLD, `rows` = [[...fields]].
function feed(thinner, header, rows) {
  const ix = {}; header.split(",").forEach((h, i) => { ix[h] = i; });
  rows.forEach(f => { const row = A.lpHSampleRow(f.map(String), ix); if (row) thinner.add(row); });
}
function mixedRows(steady, flippers, n) {
  // steady hunters (a sample every 15 sim minutes, always hunting) and flippers (hunting, town, hunting...): thinned below the row count the steady ones must keep their hunting time
  const rows = [];
  for (let k = 0; k < n; k++) {
    const t = T0 + k * 900000;
    for (let b = 0; b < steady + flippers; b++) {
      const act = (b < steady || k % 2) ? "hunting" : "town";
      rows.push([t, "x", b, "B" + b, 10, "Fighter", 20, 0, k * 1000, 0, act, "Z", "Giran", 1, 0, 0, 0, k, 0, 0, "cold", 0]);
    }
  }
  return rows;
}
// The hunting spans of one bot's rows that count for rates (lpHSpanOf, at most two intervals apart), as the accumulator takes them.
const spansOf = (rows, interval) => { const out = []; for (let i = 1; i < rows.length; i++) { if (rows[i].t <= rows[i - 1].t) continue; const sp = A.lpHSpanOf(rows[i - 1], rows[i]); if (sp && sp.gap <= 2 * interval) out.push(sp); } return out; };
const steadyHours = (run, steady) => { let h = 0; run.bots.forEach((rows, id) => { if (id < steady) spansOf(rows, run.spanGap).forEach(s => { h += s.tuple[0]; }); }); return h; };

(async () => {
  console.log("csv and line reading");
  check(JSON.stringify(A.lpHCsvFields('a,"b,c","d ""q"""')) === JSON.stringify(["a", "b,c", 'd "q"']), "quoted comma and doubled quote");
  const got = [];
  await A.lpHReadLines(new Blob(['x,"two\nlines",y\r\nplain,1,2\n']), l => got.push(l), { csv: true });
  check(got.length === 2 && got[0] === 'x,"two\nlines",y' && got[1] === "plain,1,2", "a quoted line break stays in its record, CRLF is dropped");
  const ix = {}; HEADER_OLD.split(",").forEach((h, i) => { ix[h] = i; });
  check(A.lpHSampleRow("1,x,1,N,1,C,5,0,0,0,hunting,Z,,0,0,0,0,1.5,0,0,cold,0".split(","), ix) !== null, "a whole row parses");
  check(A.lpHSampleRow("1,x,1,N,1,C,5".split(","), Object.assign({ __len: 22 }, ix)) === null, "a row with fewer fields than the header (a cut-off last line) is skipped");
  check(A.lpHSampleRow("1,x,1,N,1,C,5,0,0,0,hunting,Z,,0,0,0,0,1.5,0,0,cold,0".split(","), Object.assign({ __len: 22 }, ix)) !== null, "a whole row still parses with the header length known");
  check(A.lpHSampleRow("notanumber,x,1,N,1,C,5,0,0,0,hunting,Z,,0,0,0,0,1.5,0,0,cold,0".split(","), ix) === null, "a row with a bad time is skipped");

  console.log("thinning");
  let th = new A.LpHSampleThinner(60);
  feed(th, HEADER_NEW, (() => { const rows = []; for (let s = 0; s < 40; s++) for (let b = 0; b < 6; b++) rows.push([T0 + s * HOUR / 4, "x", b, "Bot" + b, 10, "F", 20, 0, s * 1000, 0, "hunting", "Z", "", 1, 0, 0, 0, s, 0, 0, "cold", 0, "", "", "", "none"]); return rows; })());
  let run = th.finish();
  check(run.thin > 1, "a run over the budget is thinned (every " + run.thin + "th row)");
  check(run.bots.get(0)[run.bots.get(0).length - 1].t === T0 + 39 * HOUR / 4, "the last row of a bot always stays");
  th = new A.LpHSampleThinner(4000);
  feed(th, HEADER_OLD, mixedRows(10, 30, 200));
  const thin = th.finish();
  th = new A.LpHSampleThinner(0);
  feed(th, HEADER_OLD, mixedRows(10, 30, 200));
  const full = th.finish();
  check(thin.thin > 1, "the mixed run is thinned");
  check(thin.rows <= 4000 + 40 && thin.totalRows === 8000, "the row budget holds (plus each bot's last row): " + thin.rows + " of " + thin.totalRows);
  check(thin.interval === 900000 && full.interval === 900000, "the sample interval is measured on the raw rows, before thinning");
  check(steadyHours(thin, 10) > 0.9 * steadyHours(full, 10), "steady hunters keep their hunting time when thinned (" + steadyHours(thin, 10).toFixed(1) + " of " + steadyHours(full, 10).toFixed(1) + " h)");
  th = new A.LpHSampleThinner(0);
  feed(th, HEADER_NEW, [[T0, "x", 1, "A", 1, "F", 5, 0, 0, 0, "hunting", "Z", "", 1, 0, 0, 0, 0, 0, 0, "cold", 0, "", "", "", "none"], [T0 + 1, "x", 1, "A", 1, "F", 5, 0, 0, 0, "hunting", "Z", "", 1, 0, 0, 0, 0, 0, 0, "cold", 0, 5, 6, 7, "live"]]);
  check(th.finish().hasX === true, "x, y are found when the first rows lack them");

  // Late rows of a big run keep their change rows: a long run whose bots flip between hunting and town all the way through, thinned to
  // a fraction; the hunting rates of its second half must stay close to the unthinned run's.
  const bigRows = [];
  for (let k = 0; k < 400; k++) for (let b = 0; b < 40; b++) {
    const t = T0 + k * 900000;
    const act = (b % 4 === 0 && k % 7 === 0) ? "in_town" : "hunting";
    const kills = Math.floor(k * (1 + b % 3) * 0.5);
    bigRows.push([t, "x", b, "B" + b, 10, "Fighter", 20, 0, k * 100 * (1 + b % 3), 0, act, act === "hunting" ? "Z" + (k < 200 ? 0 : 1) : "", "Giran", 1, 0, 0, Math.floor(k / 50), kills, 0, 0, "cold", 0]);
  }
  const lateRates = (thinner, from) => {
    const run = thinner.finish();
    const tot = [0, 0, 0, 0, 0];
    run.bots.forEach(rows => spansOf(rows, run.spanGap).forEach(sp => { if (sp.t >= from) { const tt = sp.tuple; for (let i = 0; i < 5; i++) tot[i] += tt[i]; } }));
    return { run, kph: tot[1] / tot[0], eph: tot[3] / tot[0], hours: tot[0] };
  };
  const fullT = new A.LpHSampleThinner(0); feed(fullT, HEADER_OLD, bigRows);
  const thinT = new A.LpHSampleThinner(3000); feed(thinT, HEADER_OLD, bigRows);
  const fullLate = lateRates(fullT, T0 + 200 * 900000), thinLate = lateRates(thinT, T0 + 200 * 900000);
  check(thinLate.run.thin > 1 && thinLate.run.rows <= 3000 + 40, "the big run is thinned (stride " + thinLate.run.thin + ", " + thinLate.run.rows + " of " + thinLate.run.totalRows + " rows)");
  check(Math.abs(thinLate.kph / fullLate.kph - 1) < 0.1 && Math.abs(thinLate.eph / fullLate.eph - 1) < 0.1, "second-half kills/h and exp/h of the thinned run match the unthinned run within 10% (" + thinLate.kph.toFixed(2) + " vs " + fullLate.kph.toFixed(2) + ")");
  const lateChange = Array.from(thinLate.run.bots.values()).reduce((n, rows) => n + rows.filter(r => r.t >= T0 + 300 * 900000 && r.activity === "in_town").length, 0);
  check(lateChange > 0, "late rows where a bot changed activity are still held (" + lateChange + ")");

  // The rates come from the raw rows: a thinned load and an unthinned load of the same files give identical Hot vs cold and Compare numbers,
  // and the replay rows still start at each bot's first row.
  const bigCsv = [HEADER_OLD].concat(bigRows.map((r, i) => r.concat(i % 3 === 0 ? [] : []).join(","))).join("\n") + "\n";
  const bigDir = memDir({ "LivingPopulation-samples.csv": bigCsv });
  const loadFull = await A.lpHLoadRun(bigDir, null, 0), loadThin = await A.lpHLoadRun(bigDir, null, 3000);
  check(loadThin.thin > 1 && loadFull.thin === 1 && loadThin.rows < loadFull.rows, "the same files load thinned (stride " + loadThin.thin + ") and unthinned");
  check(loadThin.bots.get(5)[0].t === loadFull.bots.get(5)[0].t && loadThin.bots.get(17)[0].t === T0, "a bot's first row survives thinning, so the replay starts at the start of the run");
  const hotflip = loadFull.bots; // mark half of the second-half spans hot in a copy of the rows, to exercise Hot vs cold on thinned data
  const phased = csv => csv.split("\n").map((l, i) => { if (i === 0 || !l) return l; const f = l.split(","); if (Number(f[2]) % 2 === 0 && Number(f[0]) >= T0 + 200 * 900000) f[20] = "hot"; return f.join(","); }).join("\n");
  const pdir = memDir({ "LivingPopulation-samples.csv": phased(bigCsv) });
  const pFull = await A.lpHLoadRun(pdir, null, 0), pThin = await A.lpHLoadRun(pdir, null, 3000);
  const pa = A.lpHParity(pFull), pb = A.lpHParity(pThin);
  check(pa.perZone.length > 0 && JSON.stringify(pa) === JSON.stringify(pb), "Hot vs cold from a thinned run equals the unthinned run exactly (" + pa.perZone.length + " zone rows)");
  const cmpSame = A.lpHCompare(pFull, pThin, 100, 12, 600);
  check(cmpSame.bots.length > 0 && cmpSame.bots.every(r => r.m && r.m[0][2] === 0) && cmpSame.classes.every(c => !c.m || (c.m[0][2] === 0 && c.m[0][3] <= 0 && c.m[0][4] >= 0)), "Compare of a thinned run against the unthinned one says no difference");
  check(JSON.stringify(A.lpHRatesOf(loadFull.bots).bots.get(0).hot) === JSON.stringify(loadFull.rates.bots.get(0).hot), "rates held in memory agree with the loader's streaming rates");
  const accSpan = new A.LpHRateAccumulator(10, { t0: T0, t1: T0 + 299 * 900000 }); // a short estimate window: spans seen before the interval is known are kept and counted
  const sRows = []; for (let k = 0; k < 300; k++) sRows.push({ id: 1, name: "S", clsName: "F", cls: 1, t: T0 + k * 900000, activity: "hunting", zone: "Z", phase: "cold", kills: k, deaths: 0, exp: k * 10, adena: 0, level: 20 });
  sRows.forEach(r => accSpan.add(r));
  const sr = accSpan.finish();
  check(sr.interval === 900000 && Math.abs(sr.bots.get(1).cold[0] - 299 / 4) < 1e-9 && sr.bots.get(1).blocks.length === 12 && Math.abs(sr.bots.get(1).blocks.reduce((t, w) => t + w[0], 0) - 299 / 4) < 1e-9, "299 quarter-hour spans are all counted, in 12 fixed time windows");

  // an interval that cannot be measured early (every bot appears once in the window), a changed sample interval, and more bots than rows
  const many = new A.LpHRateAccumulator(100);
  for (let b = 0; b < 300; b++) many.add({ id: b, name: "M" + b, clsName: "F", cls: 1, t: T0, activity: "hunting", zone: "Z", phase: "cold", kills: 0, deaths: 0, exp: 0, adena: 0, level: 20 });
  for (let b = 0; b < 300; b++) many.add({ id: b, name: "M" + b, clsName: "F", cls: 1, t: T0 + 900000, activity: "hunting", zone: "Z", phase: "cold", kills: 3, deaths: 0, exp: 90, adena: 0, level: 20 });
  const mr = many.finish();
  check(mr.interval === 900000 && Math.abs(mr.bots.get(7).cold[0] - 0.25) < 1e-9, "no repeated bot in the first rows: the interval waits for enough gaps (" + mr.interval + ")");
  check(new A.LpHRateAccumulator().finish().none === true, "no rows at all reports that nothing can be measured");
  const chg = new A.LpHRateAccumulator(10);
  for (let k = 0; k < 3000; k++) chg.add({ id: 1, name: "C", clsName: "F", cls: 1, t: T0 + (k < 1200 ? k * 900000 : 1200 * 900000 + (k - 1200) * 1800000), activity: "hunting", zone: "Z", phase: "cold", kills: k, deaths: 0, exp: k, adena: 0, level: 20 });
  const cr = chg.finish();
  check(cr.interval === 1800000 && Math.abs(cr.bots.get(1).cold[0] - (1199 * 0.25 + 1800 * 0.5)) < 5, "a sample interval changed mid-run is followed (" + cr.interval + ", hours " + cr.bots.get(1).cold[0].toFixed(1) + ")");
  const tiny = new A.LpHSampleThinner(5);
  for (let k = 0; k < 3; k++) for (let b = 0; b < 10; b++) tiny.add({ id: b, name: "B" + b, t: T0 + k * 900000, activity: "hunting", zone: "Z", phase: "cold", hasX: false });
  check(tiny.finish().bots.size === 10, "more bots than allowed rows does not hang the thinner");

  // a randomized run over the estimate window (settle() runs at 20,000 rows and 1,000 gaps): the streaming totals equal a brute-force pass
  const rnd = A.lpHRng(77), pick = n => Math.floor(rnd() * n);
  const rrows = [], perBotRows = new Map();
  const st = []; for (let b = 0; b < 40; b++) st.push({ exp: 0, kills: 0, deaths: 0, adena: 0, phase: rnd() < 0.5 ? "hot" : "cold", zone: "Z" + pick(3), act: "hunting" });
  for (let k = 0; k < 700; k++) for (let b = 0; b < 40; b++) {
    const x = st[b];
    if (rnd() < 0.04) x.phase = x.phase === "hot" ? "cold" : "hot";
    if (rnd() < 0.1) x.zone = "Z" + pick(3);
    const r = rnd(); x.act = r < 0.75 ? "hunting" : r < 0.85 ? "in_town" : r < 0.9 ? "dead" : "hunting";
    x.exp += pick(500); x.kills += pick(5); if (x.act === "dead") x.deaths++; x.adena += pick(100) - 20;
    if (rnd() < 0.12) continue; // a skipped tick: a longer gap
    const row = { id: b, name: "R" + b, clsName: "F", cls: 1, t: T0 + k * 900000, activity: x.act, zone: x.zone, phase: x.phase, kills: x.kills, deaths: x.deaths, exp: x.exp, adena: x.adena, level: 20 + (k >> 8) };
    rrows.push(row); if (!perBotRows.has(b)) perBotRows.set(b, []); perBotRows.get(b).push(row);
  }
  const racc = new A.LpHRateAccumulator(); rrows.forEach(r => racc.add(r));
  const rres = racc.finish();
  const brute = side => { const out = new Map(); perBotRows.forEach((rows, id) => { const tot = [0, 0, 0, 0, 0]; spansOf(rows, 900000).forEach(sp => { if (sp.side === side) { const tt = sp.tuple; for (let i = 0; i < 5; i++) tot[i] += tt[i]; } }); out.set(id, tot); }); return out; };
  const bh = brute("hot"), bc = brute("cold");
  let rdiff = 0; rres.bots.forEach((b, id) => { for (let i = 0; i < 5; i++) rdiff = Math.max(rdiff, Math.abs(b.hot[i] - bh.get(id)[i]), Math.abs(b.cold[i] - bc.get(id)[i])); });
  check(rrows.length > 20000 && rres.interval === 900000 && rdiff < 1e-6, "a randomized run over the estimate window matches the brute-force totals (" + rrows.length + " rows, max difference " + rdiff + ")");

  // thinner limits: a bot's last held row stays through compaction, the stride is capped, nothing is infinite
  const lim = new A.LpHSampleThinner(50);
  for (let k = 0; k < 400; k++) lim.add({ id: 1, name: "L", t: T0 + k * 900000, activity: k % 5 ? "hunting" : "in_town", zone: "Z", phase: "cold", hasX: false });
  const lr = lim.finish();
  check(lr.bots.get(1)[lr.bots.get(1).length - 1].t === T0 + 399 * 900000 && lr.rows <= 50 + 2 && Number.isFinite(lr.spanGap) && lr.strideCapped === false, "after many compactions the last row is held and the span gap is finite (stride " + lr.thin + ", " + lr.rows + " rows)");

  console.log("deaths inside a hunting span");
  const dead = (t, act, deaths, exp) => ({ t, activity: act, zone: act === "hunting" ? "Z" : "", phase: "cold", kills: 0, deaths, exp, adena: 0, level: 20 });
  const dsp = spansOf([dead(0, "hunting", 0, 0), dead(900000, "hunting", 0, 100), dead(1800000, "dead", 1, 50), dead(2700000, "hunting", 1, 60)], 900000);
  const dtot = dsp.map(x => x.tuple).reduce((a, x) => a.map((v, i) => v + x[i]), [0, 0, 0, 0, 0]);
  check(dsp.length === 2 && dtot[2] === 1 && dtot[3] === 100, "a hunting -> dead span counts with its death (and no negative exp): deaths " + dtot[2]);
  check(spansOf([dead(0, "dead", 0, 0), dead(900000, "hunting", 1, 5)], 900000).length === 0, "dead -> hunting is not a hunting span");
  const dparity = A.lpHParity({ hasPhase: true, spanGap: 900000, bots: new Map([[1, [Object.assign(dead(0, "hunting", 0, 0), { id: 1, name: "A", cls: 1, clsName: "F", phase: "hot" }), Object.assign(dead(900000, "dead", 1, 0), { id: 1, name: "A", cls: 1, clsName: "F", phase: "hot" })]]]) });
  check(dparity.perZone.length === 0, "a zone row needs both hot and cold time");
  const dhc = (ph, id) => [0, 1, 2, 3, 4, 5, 6, 7].map(k => Object.assign(dead(k * 900000, k === 5 ? "dead" : "hunting", k >= 5 ? 1 : 0, k * 100), { id, name: "N" + id, cls: 1, clsName: "F", phase: ph, kills: k * 2 }));
  const dpar = A.lpHParity({ hasPhase: true, spanGap: 900000, bots: new Map([[1, dhc("hot", 1)], [2, dhc("cold", 2)]]) });
  check(dpar.perZone.length === 1 && dpar.perZone[0].deaths[0] === 1 && dpar.perZone[0].hot[1] > 0, "Hot vs cold shows the death per hunting hour, not always 0 (hot deaths " + (dpar.perZone[0] && dpar.perZone[0].deaths) + ")");

  console.log("decision budget per bot");
  check(A.lpHDecisionsPerBot(6) === 2000 && A.lpHDecisionsPerBot(100) === 800 && A.lpHDecisionsPerBot(5000) === 16 && A.lpHDecisionsPerBot(50000) === 10 && A.lpHDecisionsPerBot(0) === 2000, "per-bot decision cap shrinks with the number of bots and is never under 10");

  console.log("samplers");
  const res = new A.LpHReservoir(3, A.lpHRng(1));
  for (let i = 0; i < 500; i++) res.add(i);
  check(res.first === 0 && res.last === 499 && res.items.length === 3, "the reservoir keeps its size and the first and last item");
  const dec = new A.LpHDecimator(5);
  for (let i = 0; i < 1001; i++) dec.add(i);
  const dr = dec.result();
  check(dr[dr.length - 1] === 1000 && dr.length < 12 && dr[0] === 0, "the decimator keeps the first and the last item and about its size (" + dr.length + ")");
  const keeper = new A.LpHDecisionKeeper(10);
  for (let i = 0; i < 100; i++) keeper.add({ t: i, name: "B", text: "x" + i });
  const kr = keeper.result();
  const ts = kr.byName.get("B").map(d => d.t);
  check(kr.total === 100 && ts[0] === 0 && ts[ts.length - 1] === 99 && ts.length <= 7, "per bot the decisions are bounded and keep their first and last (" + ts.length + " of " + kr.total + ")");
  check(ts.every((t, i) => i === 0 || ts[i - 1] <= t), "the kept decisions are in time order");

  const decFirst = new A.LpHDecimator(5);
  for (let i = 0; i < 30; i++) decFirst.add(i);
  check(decFirst.result()[0] === 0 && decFirst.result().length < 12, "the decimator keeps the first item after halving more than once");
  const keeper2 = new A.LpHDecisionKeeper(10);
  for (let i = 0; i < 100; i++) keeper2.add({ t: i, name: "C", text: "y" + i, considered: (i < 8 || i === 99) ? [{ goal: "g" }] : null });
  const ts2 = keeper2.result().byName.get("C").map(d => d.t);
  check(ts2[0] === 0 && ts2[ts2.length - 1] === 99 && ts2.length <= 12, "a bot whose first and last decisions are planner ones keeps both (" + ts2.length + " kept)");
  const keeper3 = new A.LpHDecisionKeeper(10);
  for (let i = 0; i < 100; i++) keeper3.add({ t: i, name: "D", text: "z" + i, considered: i < 20 ? [{ goal: "g" }] : null });
  const ts3 = keeper3.result().byName.get("D").map(d => d.t);
  check(ts3[0] === 0 && ts3[ts3.length - 1] === 99, "a bot with many planner decisions up front still keeps its last decision");

  console.log("decisions for the Why view");
  const byName = new Map();
  for (let b = 0; b < 3; b++) byName.set("N" + b, Array.from({ length: 20 }, (_, i) => ({ t: 1000 + i, name: "N" + b, text: "t" + i, level: 1 })));
  const why = A.lpHWhy(byName, 60, 7);
  const shown = Object.keys(why.bots).reduce((s, n) => s + why.bots[n].length, 0);
  check(shown <= 7 && why.thinned === 60 - shown, "the decisions stay under the cap (" + shown + " <= 7)");
  const thinList = A.lpHThinDecisions(Array.from({ length: 50 }, (_, i) => ({ t: i, considered: i < 3 ? [{}] : null })), 10);
  check(thinList.length === 10 && thinList[thinList.length - 1].t === 49 && thinList[0].t === 0, "a thinned list keeps its first considered and its last decision");
  const bigText = A.lpHWhy(new Map([["<!--<script>", [{ t: 5, text: "x".repeat(900), level: 1 }]]]), 1, 100);
  check(bigText.bots["<!--<script>"][0][5].length === 400, "a decision text is cut at 400 characters");

  console.log("a whole run in the export format, .1 rotation included");
  const files = writeRun(true, 1);
  const lines = files["LivingPopulation-samples.csv"].split("\n");
  const head = lines[0], body = lines.slice(1).filter(Boolean);
  const rotated = {
    "LivingPopulation-samples.csv.1": [head].concat(body.slice(0, 100)).join("\n") + "\n",
    "LivingPopulation-samples.csv": [head].concat(body.slice(100)).join("\n") + "\n",
    "LivingPopulation-decisions.jsonl": files["LivingPopulation-decisions.jsonl"], "LivingPopulation-economy.jsonl": files["LivingPopulation-economy.jsonl"]
  };
  const loaded = await A.lpHLoadRun(memDir(rotated));
  check(loaded.bots.size === 6 && loaded.rows === 240 && loaded.interval === HOUR / 4, "6 bots, 240 rows and the 15 minute interval across the rotated copy");
  check(loaded.bots.get(0)[0].t === T0 && loaded.bots.get(0).length === 40, "the .1 copy is read first, so a bot's rows are in time order");
  check(loaded.why.hasConsidered && loaded.why.bots.Bot0[0][6][1].blocker === "no money" && loaded.why.bots.Bot0[0][7].goal === "hunt", "decisions carry chosen and considered");
  check(loaded.economy.length === 10, "the economy snapshots are read");
  check((await A.lpHLoadRun(memDir({}))) === null, "a folder without samples gives no run");

  console.log("numbered chunks, oldest first, then the live file");
  const names = ["LivingPopulation-samples.csv", "LivingPopulation-samples.csv.10", "LivingPopulation-samples.csv.2", "LivingPopulation-samples.csv.1", "LivingPopulation-samples.csv.bak",
    "LivingPopulation-decisions.jsonl.1", "LivingPopulation-samples.csv.1x", "notes.txt"];
  check(JSON.stringify(A.lpHOrderFiles(names, "LivingPopulation-samples.csv")) === JSON.stringify(["LivingPopulation-samples.csv.1", "LivingPopulation-samples.csv.2", "LivingPopulation-samples.csv.10", "LivingPopulation-samples.csv"]),
    "chunks sort by number (.2 before .10), the live file is last, other names are ignored");
  check(JSON.stringify(A.lpHOrderFiles(["LivingPopulation-economy.jsonl"], "LivingPopulation-economy.jsonl")) === JSON.stringify(["LivingPopulation-economy.jsonl"]), "a lone live file");
  check(A.lpHOrderFiles([], "x").length === 0, "no files, no list");
  const chunked = { "LivingPopulation-samples.csv.2": [head].concat(body.slice(100, 180)).join("\n") + "\n", "LivingPopulation-samples.csv.1": [head].concat(body.slice(0, 100)).join("\n") + "\n",
    "LivingPopulation-samples.csv": [head].concat(body.slice(180)).join("\n") + "\n", "LivingPopulation-decisions.jsonl": files["LivingPopulation-decisions.jsonl"] };
  const econLines = files["LivingPopulation-economy.jsonl"].split("\n").filter(Boolean);
  chunked["LivingPopulation-economy.jsonl.1"] = econLines.slice(0, 4).join("\n") + "\n";
  chunked["LivingPopulation-economy.jsonl.2"] = econLines.slice(4, 7).join("\n") + "\n";
  chunked["LivingPopulation-economy.jsonl"] = econLines.slice(7).join("\n") + "\n";
  const three = await A.lpHLoadRun(memDir(chunked));
  check(three.rows === 240 && three.bots.get(0).length === 40 && three.bots.get(0)[0].t === T0, "samples in .1, .2 and the live file are one run in time order");
  const threeEcon = three.economy.map(e => e.t);
  check(threeEcon.length === 10 && threeEcon.every((t, i) => i === 0 || threeEcon[i - 1] < t), "the economy file's chunks are read too, in time order (" + threeEcon.length + " snapshots)");
  const manyEcon = A.lpHLoadEconomy;
  const bigEcon = {}; const bigLines = []; for (let i = 0; i < 40; i++) bigLines.push(JSON.stringify({ t: T0 + i * 1000, cold_bots: i }));
  bigEcon["LivingPopulation-economy.jsonl.1"] = bigLines.slice(0, 25).join("\n") + "\n"; bigEcon["LivingPopulation-economy.jsonl"] = bigLines.slice(25).join("\n") + "\n";
  const eco40 = await manyEcon(memDir(bigEcon));
  check(eco40.length === 40 && eco40[0].cold_bots === 0 && eco40[39].cold_bots === 39, "economy chunks .1 then live: first and last snapshot present");

  console.log("replay frames and positions");
  const times = A.lpHFrameTimes(loaded);
  check(times.length === 40 && times[0] === loaded.bots.get(0)[0].t, "one replay step per sample time (" + times.length + ")");
  const bots = A.lpHBotsAt(loaded, times[30], null);
  const byName2 = {}; bots.forEach(b => { byName2[b.name] = b; });
  check(bots.length === 6, "every bot is present at a step in the middle");
  check(byName2.Bot0.hot === true && byName2.Bot4.hot === false, "hot comes from the phase column");
  check(byName2.Bot0.x !== null && byName2.Bot2.x !== null && byName2.Bot4.x === null, "a bot whose position is none has no x, y and no anchors are needed otherwise");
  check(byName2.Bot2.posKind === "zone" && byName2.Bot2.activity === "hunting", "the position kind is kept for the panel");
  check(A.lpHBotsAt(loaded, T0 - 5, null).length === 0, "before the first sample nobody is drawn");
  check(A.lpHBotsAt(loaded, T0 + 40 * HOUR, null).length === 0, "a bot whose last sample is long past is left out");
  const anchors = A.lpHParseAnchors({ querySelectorAll: sel => ({ town: [], zone: [] }[sel] || []) });
  check(anchors && typeof anchors.zones === "object", "an empty zone catalog parses");
  const a2 = { zones: { "Talking Island newbie grounds": [-84000, 244000] }, towns: {} };
  const old = await A.lpHLoadRun(memDir(writeRun(false, 1)));
  const oldBots = A.lpHBotsAt(old, T0 + HOUR, a2);
  check(oldBots.length === 6 && oldBots.every(b => b.posKind === "zone (estimated)" && Math.abs(b.x + 84000) <= 900), "an old run without x, y is placed at its zone, spread out");
  check(A.lpHBotsAt(old, T0 + HOUR, null).every(b => b.x === null), "without a zone catalog an old run has no positions");
  check(old.hasX === false && old.why.hasConsidered === false && old.economy.length === 0, "an old run still loads, just with less to show");

  console.log("hot vs cold");
  const parity = A.lpHParity(loaded);
  check(parity.hasPhase && parity.perZone.length > 0 && parity.botsWithBoth === 3, "zone rows and the three bots with both hot and cold time");
  const zr = parity.perZone[0];
  check(zr.hot[0] > 0 && zr.cold[0] > 0 && zr.hours[0] > 0 && zr.hours[1] > 0, "a zone row has hot and cold rates and hours");
  check(zr.flag === "" || /under 1 h|under 10 kills|1 bot/.test(zr.flag), "the too-small rule gives plain reasons: " + (zr.flag || "none"));

  console.log("A/B compare");
  const same = A.lpHCompare(loaded, await A.lpHLoadRun(memDir(writeRun(true, 2))), 100, 12, 600);
  check(same.shared === 6, "6 shared bots matched by name");
  check(same.bots.every(r => r.m && r.m[0][3] <= 0 && r.m[0][4] >= 0), "two runs of the same model: every interval contains 0");
  const fast = A.lpHCompare(loaded, await A.lpHLoadRun(memDir(writeRun(true, 3, 9.0))), 100, 12, 600);
  check(fast.bots[0].m[0][4] < 0, "a real difference: A is clearly below B, the whole interval is under 0");
  check(same.classes.length === 2 && same.classes.every(c => c.m && c.m[0][3] <= 0 && c.m[0][4] >= 0), "classes with 3 bots in each run get an interval, and it contains 0 for the same model");
  const few = new A.LpHSampleThinner(0); // a class with fewer than 3 bots in a run gets a note, not an interval
  feed(few, HEADER_NEW, [[T0, "x", 1, "Solo", 1, "F", 5, 0, 0, 0, "hunting", "Z", "", 1, 0, 0, 0, 0, 0, 0, "cold", 0, "", "", "", "none"], [T0 + 900000, "x", 1, "Solo", 1, "F", 5, 0, 50, 0, "hunting", "Z", "", 1, 0, 0, 0, 3, 0, 0, "cold", 0, "", "", "", "none"]]);
  const soloRun = few.finish(); soloRun.interval = 900000; soloRun.spanGap = 900000;
  const soloCmp = A.lpHCompare(soloRun, soloRun, 50, 12, 600);
  check(soloCmp.classes.length === 1 && soloCmp.classes[0].m === null && /fewer than 3/.test(soloCmp.classes[0].note) && soloCmp.bots[0].m === null, "a class with under 3 bots, or a bot with under 4 time blocks, says so instead of an interval");

  console.log("recorded interval, fixed time windows, exact Compare");
  const HEADER_IVL = HEADER_NEW + ",interval_ms";
  const gen = (seed, killScale) => {
    const rnd = A.lpHRng(seed), pick = n => Math.floor(rnd() * n);
    const st = []; for (let b = 0; b < 30; b++) st.push({ exp: 0, kills: 0, deaths: 0, adena: 0, phase: rnd() < 0.5 ? "hot" : "cold", zone: "Z" + pick(3), act: "hunting" });
    const rows = [];
    let t = T0;
    for (let k = 0; k < 520; k++) {
      const ivl = k < 260 ? 900000 : 1800000; // the setting changed mid-run
      for (let b = 0; b < 30; b++) {
        const x = st[b];
        if (rnd() < 0.04) x.phase = x.phase === "hot" ? "cold" : "hot";
        if (rnd() < 0.1) x.zone = "Z" + pick(3);
        const r = rnd(); x.act = r < 0.75 ? "hunting" : r < 0.85 ? "in_town" : r < 0.9 ? "dead" : "hunting";
        x.exp += pick(500); x.kills += pick(5) * killScale; if (x.act === "dead") x.deaths++; x.adena += pick(100) - 20;
        if (rnd() < 0.12) continue; // a skipped tick: a longer gap (two skipped ticks are over two intervals and make no span)
        rows.push({ id: b, name: "G" + b, clsName: b % 3 ? "Fighter" : "Mystic", cls: 10 + b % 3, t, activity: x.act, zone: x.zone, phase: x.phase, kills: Math.round(x.kills * 10) / 10, deaths: x.deaths, exp: x.exp, adena: x.adena, level: 20 + (k >> 7), ivl }); // kills as the CSV holds them: one decimal
      }
      t += ivl;
    }
    return rows;
  };
  const csvOf = (rows, withIvl) => [withIvl ? HEADER_IVL : HEADER_NEW].concat(rows.map(r => [r.t, "x", r.id, r.name, r.cls, r.clsName, r.level, 100, r.exp, r.adena, r.activity, r.zone, "", 1, 0, 0, r.deaths, r.kills.toFixed(1), 0, 0, r.phase, 0, "", "", "", "none"].concat(withIvl ? [r.ivl] : []).join(","))).join("\n") + "\n";
  // the reference: every span of every bot, summed into the window its end time is in, straight from the rows
  const reference = rows => {
    const t0 = rows[0].t, t1 = rows[rows.length - 1].t, K = 12, bots = new Map(), last = new Map();
    rows.forEach(r => {
      if (!bots.has(r.id)) bots.set(r.id, { name: r.name, clsName: r.clsName, cls: r.cls, hot: [0, 0, 0, 0, 0], cold: [0, 0, 0, 0, 0], blocks: Array.from({ length: K }, () => [0, 0, 0, 0, 0]) });
      const p = last.get(r.id); last.set(r.id, r);
      if (!p || r.t <= p.t) return;
      const sp = A.lpHSpanOf(p, r);
      if (!sp || sp.gap > 2 * p.ivl) return;
      const w = Math.max(0, Math.min(K - 1, Math.floor(K * (r.t - t0) / (t1 - t0))));
      for (let i = 0; i < 5; i++) { bots.get(r.id)[sp.side][i] += sp.tuple[i]; bots.get(r.id).blocks[w][i] += sp.tuple[i]; }
    });
    return { bots, cells: new Map(), blockCount: K, none: false };
  };
  const rowsA = gen(5, 1), rowsB = gen(9, 1.15);
  const cutAt = Math.floor(rowsA.length / 2);
  const runA = await A.lpHLoadRun(memDir({ "LivingPopulation-samples.csv.1": csvOf(rowsA.slice(0, cutAt), true), "LivingPopulation-samples.csv": csvOf(rowsA.slice(cutAt), true) }), null, 0);
  const runB = await A.lpHLoadRun(memDir({ "LivingPopulation-samples.csv": csvOf(rowsB, true) }), null, 4000); // thinned replay, same rates
  check(runA.rates.recorded === true && runA.rates.t0 === rowsA[0].t && runA.rates.t1 === rowsA[rowsA.length - 1].t, "the recorded interval is used; the time range runs from the first row read to the end of the newest file");
  const refA = reference(rowsA), refB = reference(rowsB);
  let bd = 0; runA.rates.bots.forEach((b, id) => { for (let i = 0; i < 5; i++) { bd = Math.max(bd, Math.abs(b.hot[i] - refA.bots.get(id).hot[i]), Math.abs(b.cold[i] - refA.bots.get(id).cold[i])); for (let w = 0; w < 12; w++) bd = Math.max(bd, Math.abs(b.blocks[w][i] - refA.bots.get(id).blocks[w][i])); } });
  check(runA.rates.bots.size === 30 && bd < 1e-9, "bot totals and every time window equal the brute-force pass over all spans (" + rowsA.length + " rows, max difference " + bd + ")");
  const viaRef = A.lpHCompare({ rates: refA }, { rates: refB }, 100, 12, 600), viaRun = A.lpHCompare(runA, runB, 100, 12, 600);
  check(viaRun.bots.length === 30 && JSON.stringify(viaRef) === JSON.stringify(viaRun), "Compare from the accumulator equals Compare computed from all spans (same numbers and intervals)");
  check(runB.rows < rowsB.length && runB.rates.bots.get(3).hot[0] === refB.bots.get(3).hot[0], "a thinned replay (" + runB.rows + " of " + rowsB.length + " rows) leaves the rates exact");
  // the same run without the column falls back to the estimate and is the same up to the interval switch lag
  const runOld = await A.lpHLoadRun(memDir({ "LivingPopulation-samples.csv": csvOf(rowsA, false) }), null, 0);
  check(runOld.rates.recorded === false && runOld.rates.interval > 0, "a run without interval_ms falls back to the estimate (" + runOld.rates.interval + ")");
  // the end of the range comes from the end of the newest file with rows: a cut last line and a header-only newest file do not move it
  const cutText = csvOf(rowsA.slice(cutAt), true), cutRun = await A.lpHLoadRun(memDir({ "LivingPopulation-samples.csv.1": csvOf(rowsA.slice(0, cutAt), true), "LivingPopulation-samples.csv": cutText.slice(0, cutText.length - 40) }), null, 0);
  check(cutRun.rates.t1 === rowsA[rowsA.length - 2].t && cutRun.rates.t0 === rowsA[0].t, "a cut-off last line is not taken as the end of the run");
  const emptyNewest = await A.lpHLoadRun(memDir({ "LivingPopulation-samples.csv.1": csvOf(rowsA, true), "LivingPopulation-samples.csv": HEADER_IVL + "\n" }), null, 0);
  check(emptyNewest && emptyNewest.rows === rowsA.length && emptyNewest.rates.bots.get(1).blocks.reduce((t, w) => t + w[0], 0) > 0, "a header-only live file after the chunks still loads the run");
  // the launcher's bridge hands over a whole file per getFile(): each file is opened once, only the newest twice (its end is read first, and a bridge reads no less)
  const counting = (files) => { const dir = memDir(files), opens = {}; return { opens, dir: { async getFileHandle(n){ const h = await dir.getFileHandle(n); return { async getFile(){ opens[n] = (opens[n] || 0) + 1; return h.getFile(); } }; }, values: dir.values } }; };
  const one = counting({ "LivingPopulation-samples.csv": csvOf(rowsA, true) });
  const oneRun = await A.lpHLoadRun(one.dir, null, 0);
  check(oneRun && oneRun.rates.t0 === rowsA[0].t && one.opens["LivingPopulation-samples.csv"] === 1, "a run of one file opens it once (" + JSON.stringify(one.opens) + ")");
  const tri = counting({ "LivingPopulation-samples.csv.1": csvOf(rowsA.slice(0, 1000), true), "LivingPopulation-samples.csv.2": csvOf(rowsA.slice(1000, cutAt), true), "LivingPopulation-samples.csv": csvOf(rowsA.slice(cutAt), true) });
  const triRun = await A.lpHLoadRun(tri.dir, null, 0);
  check(triRun && triRun.rates.t0 === rowsA[0].t && triRun.rates.t1 === rowsA[rowsA.length - 1].t && tri.opens["LivingPopulation-samples.csv.1"] === 1 && tri.opens["LivingPopulation-samples.csv.2"] === 1 && tri.opens["LivingPopulation-samples.csv"] === 2,
    "a run of three files opens the older two once and the newest twice (" + JSON.stringify(tri.opens) + ")");
  const lone = counting({ "LivingPopulation-samples.csv.1": csvOf(rowsA, true), "LivingPopulation-samples.csv": HEADER_IVL + "\n" });
  const loneRun = await A.lpHLoadRun(lone.dir, null, 0);
  check(loneRun && loneRun.rows === rowsA.length && lone.opens["LivingPopulation-samples.csv.1"] === 1, "when the only file with rows is the first one read it is opened once (" + JSON.stringify(lone.opens) + ")");
  // rows written after the range was read are left out of the rates instead of all landing in the last Compare window
  const lastOf = new Map(); rowsA.forEach(r => lastOf.set(r.id, r));
  const later = Array.from(lastOf.values()).map(r => Object.assign({}, r, { t: rowsA[rowsA.length - 1].t + r.ivl, exp: r.exp + 100, kills: r.kills + 3, activity: r.activity === "dead" ? "hunting" : r.activity }));
  const laterSpans = Array.from(lastOf.values()).filter((r, i) => { const sp = A.lpHSpanOf(r, later[i]); return sp && sp.gap <= 2 * r.ivl; }).length;
  const grownRun = await A.lpHLoadRun(memDirGrowing({ "LivingPopulation-samples.csv.1": csvOf(rowsA.slice(0, cutAt), true), "LivingPopulation-samples.csv": csvOf(rowsA.slice(cutAt), true) }, "LivingPopulation-samples.csv", csvOf(later, true).split("\n").slice(1).join("\n")), null, 0);
  let gd = 0; grownRun.rates.bots.forEach((b, id) => { for (let i = 0; i < 5; i++) for (let w = 0; w < 12; w++) gd = Math.max(gd, Math.abs(b.blocks[w][i] - refA.bots.get(id).blocks[w][i])); });
  check(laterSpans > 0 && grownRun.rates.t1 === rowsA[rowsA.length - 1].t && gd < 1e-9, "rows appended while the run is read (" + laterSpans + " more hunting spans) leave every Compare window as it was (max difference " + gd + ")");
  check(Math.abs(cutRun.rates.bots.get(2).hot[0] + cutRun.rates.bots.get(2).cold[0] - (refA.bots.get(2).hot[0] + refA.bots.get(2).cold[0])) < 5, "a cut-off last line only loses that row");

  console.log("a decision line with a time no date can hold");
  const badDec = { "LivingPopulation-samples.csv": csvOf(rowsA.slice(0, 300), true),
    "LivingPopulation-decisions.jsonl": [{ t: rowsA[0].t, name: "G1", text: "fine" }, { t: 1e17, name: "G1", text: "damaged" }, { t: "soon", name: "G1", text: "not a number" }, { t: rowsA[1].t, name: "G1", text: "fine too" }].map(d => JSON.stringify(d)).join("\n") + "\n" };
  let badRun = null, badErr = null;
  try { badRun = await A.lpHLoadRun(memDir(badDec), null, 0); } catch (e) { badErr = e; }
  check(badErr === null && badRun && badRun.why.bots.G1 && badRun.why.bots.G1.length === 2 && badRun.why.bots.G1.every(d => /^\d{4}-/.test(d[1])), "the run loads and the lines with a bad time are skipped (" + (badErr ? badErr.name : badRun && badRun.why.bots.G1 && badRun.why.bots.G1.map(d => d[5]).join(", ")) + ")");
  check(A.lpHSimLabel(1e17) === "" && A.lpHSimLabel(NaN) === "" && A.lpHSimLabel(T0) === "2023-11-14 22:13", "only a time a date can hold gets a label");

  console.log("replay detail when storage refuses");
  check(B.lpHReplayRows() === 300000, "with no storage the Replay detail starts at the default");
  B.lpHistChange({ target: { id: "lpHDetail", value: "100000" } });
  check(B.lpHReplayRows() === 100000, "a Replay detail picked while storage refuses to save it is kept for this page (" + B.lpHReplayRows() + ")");
  B.lpHistChange({ target: { id: "lpHDetail", value: "0" } });
  check(B.lpHReplayRows() === 0, "and so is the next pick");

  console.log("economy history");
  const econ = A.lpHEconomy(loaded.economy);
  const titles = econ.charts.map(c => c.title);
  ["Adena held by cold bots", "Adena created vs removed (per sim hour, trailing window)", "Stock value per town", "Prices of top listed items", "Shots wanted vs fired per hour (all towns)", "Shot stock (all towns)"]
    .forEach(w => check(titles.indexOf(w) >= 0, "chart: " + w));
  const created = econ.charts.find(c => c.title.indexOf("Adena created") === 0);
  check(Math.abs(created.series.find(s => s.name === "created").values[1] - 20) < 1e-9, "10 adena in a 30 minute window is 20 per sim hour");
  check(econ.charts.find(c => c.title === "Adena held by cold bots").series[0].values[3] === null, "a null field stays a gap");
  check(A.lpHEconomy([]) === null, "no snapshots, no charts");

  console.log(failures ? failures + " check(s) FAILED" : "all checks passed");
  process.exit(failures ? 1 : 0);
})().catch(e => { console.log("FAIL  " + (e && e.stack || e)); process.exit(1); });
