/* ============================================================
 * Living Population - History page (read-only)
 * ------------------------------------------------------------
 * The History entry of the Living Population section, next to World map and Market. It replays a finished (or running)
 * analysis export on the monitor's own map: the files LivingPopulation-samples.csv, -decisions.jsonl and -economy.jsonl
 * next to the snapshot (and their numbered older copies .1, .2 ...; read oldest first, then the live file), either the
 * current run or one archived in LivingPopulation-runs/<stamp>/. Sub-views:
 *   Replay    a time slider and Play over the bots' sample rows. The page borrows the World map's map (world-map.png,
 *             camera, colours), roster and bot panel, so it looks and behaves like the live monitor
 *   Why       one bot's decisions with the options the planner chose from and weighed
 *   Hot vs cold   live (hot) against modelled (cold) hunting rates, per zone and level band and per bot
 *   Compare   two runs side by side with a 95% bootstrap interval, so noise is not read as a difference
 * The economy file is drawn inside the Market page as "Economy history".
 * Big runs stay responsive because the files are streamed in chunks, one file at a time, and kept bounded while reading:
 *   - rates (Hot vs cold, Compare) are summed from every RAW row while it streams (LpHRateAccumulator): hunting-span totals per
 *     bot, per zone / 5-level band / phase and in 12 fixed time windows of the run per bot (Compare's blocks; a span counts in the
 *     window it ends in; the run's last sample time is read from the end of the newest file first, its first from the first row read). Thinning the replay
 *     never changes them. The "two intervals apart" rule uses the interval_ms the export wrote on each row; a run from before that
 *     column falls back to the median gap of the first 20,000 raw rows.
 *   - replay rows: when a run holds more than the Replay detail setting (default LP_H_MAX_ROWS; kept in localStorage) rows, every stride-th row of a bot is kept, plus rows where its
 *     activity, zone or phase changes, its first row and its last row; the stride doubles whenever the budget is passed.
 *   - decisions: per bot the first considered ones, a seeded reservoir of the rest, and the first and last of those; then at
 *     most LP_H_MAX_DECISIONS are kept in total (first considered, last, the rest evenly spaced).
 *   - economy: an even decimator that always keeps the first and the last snapshot.
 * Nothing is written and nothing is fetched from the network. Every text shown goes through escapeHtml.
 * ============================================================ */
const LP_H_RUNS_DIR = "LivingPopulation-runs";
const LP_H_HOUR = 3600000;
const LP_H_MAX_ROWS = 300000;      // sample rows kept in memory (about 100 MB per run): the default of the Replay detail control
const LP_H_DETAIL = [[100000, "100k rows (about 35 MB per run)"], [300000, "300k rows (about 100 MB per run)"], [1000000, "1M rows (about 330 MB per run)"], [0, "All rows (no limit: a huge run can exhaust the browser's memory)"]];
const LP_H_DETAIL_KEY = "l2admin-lp-replay-rows";
let lpHDetailChoice = null; // the Replay detail picked on this page: it wins over storage, which may refuse to save it (private mode, a full or blocked storage)
function lpHReplayRows(){
  let v = lpHDetailChoice;
  if (v === null){ try{ v = localStorage.getItem(LP_H_DETAIL_KEY); }catch(_){} }
  const n = v === null ? NaN : Number(v);
  return LP_H_DETAIL.some(d => d[0] === n) ? n : LP_H_MAX_ROWS;
}
const LP_H_DEC_PER_BOT = 2000;     // decisions kept per bot while reading
const LP_H_MAX_ECONOMY = 1500;     // economy snapshots kept
const LP_H_MAX_DECISIONS = 40000;  // decisions kept for the Why view
const LP_H_FRAMES = 400;           // most time steps of the replay slider
const LP_H_BOOT = 400, LP_H_BLOCKS = 12, LP_H_MAX_COMPARE_BOTS = 600;
const LP_H_METRICS = ["kills/h", "deaths/h", "exp/h", "adena/h"];
const LP_H_MIN_HOURS = 1, LP_H_MIN_KILLS = 10, LP_H_MIN_BOTS = 2;
const LP_H_PAL = ["#6ea8fe", "#e8c24a", "#6faf6f", "#e0533d", "#76b7b2", "#b07aa1", "#ff9da7", "#9c755f", "#bab0ac", "#17becf", "#f28e2b", "#8c564b"];
const LP_H_FILES = { samples: "LivingPopulation-samples.csv", decisions: "LivingPopulation-decisions.jsonl", economy: "LivingPopulation-economy.jsonl" };
const lpHist = {
  runs: [], runsLoaded: false, runsNote: "", logDir: null, aKey: "", bKey: "", a: null, b: null, sub: "replay", frame: 0, frames: 0, times: [], frameBots: [], optionBots: [],
  playing: false, timer: null, trail: false, anchors: null, anchorsTried: false, tokens: { a: 0, b: 0 }, info: { a: "", b: "" }, eKey: "current", loading: "", error: "", charts: null,
  why: { bot: "", only: false, find: "", shown: 200, focusT: null }, compare: null, econ: null
};

// ---------------------------------------------------------------- small pure helpers (also run by the JS test)
function lpHRng(seed){
  let a = seed >>> 0;
  return function(){
    a = (a + 0x6D2B79F5) >>> 0;
    let t = a;
    t = Math.imul(t ^ (t >>> 15), t | 1);
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}
// Keeps at most `size` of the items it is shown (a seeded uniform sample), and the first and the last one.
class LpHReservoir {
  constructor(size, rng){ this.size = size; this.rng = rng; this.seen = 0; this.items = []; this.first = null; this.last = null; }
  add(item){
    this.seen++;
    if (this.first === null) this.first = item;
    this.last = item;
    if (this.items.length < this.size) this.items.push(item);
    else { const j = Math.floor(this.rng() * this.seen); if (j < this.size) this.items[j] = item; }
  }
}
// Keeps about `size` of a time-ordered stream, evenly: when full every other item goes and the stride doubles. The last item is always kept.
class LpHDecimator {
  constructor(size){ this.size = size; this.stride = 1; this.seen = 0; this.items = []; this.last = null; }
  add(item){
    this.last = item;
    if (this.seen % this.stride === 0){
      this.items.push(item);
      if (this.items.length >= 2 * this.size){ this.items = this.items.filter((_, i) => i % 2 === 0); this.stride *= 2; }
    }
    this.seen++;
  }
  result(){ return (this.last !== null && this.items.indexOf(this.last) < 0) ? this.items.concat([this.last]) : this.items.slice(); }
}
// A bot's decision budget while reading: the Why view keeps at most LP_H_MAX_DECISIONS in total, so with many bots each gets a
// share (twice its share, as the busy ones use more), never under 10 and never over LP_H_DEC_PER_BOT.
function lpHDecisionsPerBot(bots){ return Math.min(LP_H_DEC_PER_BOT, Math.max(10, Math.floor(LP_H_MAX_DECISIONS * 2 / Math.max(1, bots)))); }
// Per bot: the first considered decisions (up to half), a reservoir of the others, and the first and last of those.
class LpHDecisionKeeper {
  constructor(perBot){ this.perBot = perBot || LP_H_DEC_PER_BOT; this.rng = lpHRng(1); this.per = new Map(); }
  add(d){
    if (!d || typeof d !== "object" || Array.isArray(d)) return;
    const name = d.name || "?";
    let kept = this.per.get(name);
    if (!kept){ kept = { considered: [], rest: new LpHReservoir(Math.floor(this.perBot / 2), this.rng) }; this.per.set(name, kept); }
    if (d.considered && kept.considered.length < Math.floor(this.perBot / 2)) kept.considered.push(d);
    else kept.rest.add(d);
  }
  // {byName: Map name -> decisions in time order, total}
  result(){
    const out = new Map();
    let total = 0;
    this.per.forEach((kept, name) => {
      total += kept.considered.length + kept.rest.seen;
      const merged = kept.considered.concat(kept.rest.items);
      [kept.rest.first, kept.rest.last].forEach(extra => { if (extra !== null && merged.indexOf(extra) < 0) merged.push(extra); });
      merged.sort((a, b) => (a.t || 0) - (b.t || 0));
      out.set(name, merged);
    });
    return { byName: out, total };
  }
}
function lpHSimLabel(t){ return new Date(t).toISOString().slice(0, 16).replace("T", " "); }
function lpHCsvFields(line){
  if (line.indexOf('"') < 0) return line.split(",");
  const out = [];
  let cur = "", q = false;
  for (let i = 0; i < line.length; i++){
    const c = line[i];
    if (q){ if (c === '"'){ if (line[i + 1] === '"'){ cur += '"'; i++; } else q = false; } else cur += c; }
    else if (c === '"') q = true;
    else if (c === ","){ out.push(cur); cur = ""; }
    else cur += c;
  }
  out.push(cur);
  return out;
}
// One shared copy of each repeated text (names, zones, activities): a substring of a CSV line would otherwise keep the whole line alive.
const lpHStrings = new Map();
function lpHIntern(s){
  let v = lpHStrings.get(s);
  if (v === undefined){ if (lpHStrings.size > 100000) lpHStrings.clear(); v = (" " + s).slice(1); lpHStrings.set(v, v); }
  return v;
}
const LP_H_INT_COLS = ["id", "class", "level", "exp_into_level", "adena", "gear_tier", "soulshots", "escapes", "deaths", "adena_earned", "items_worth"];
// One sample row from its CSV fields and the header's column index; null for a row that is cut off or lacks a required column.
function lpHSampleRow(f, ix){
  if (ix.__len !== undefined && f.length < ix.__len) return null; // a last line cut off by a crash or a rotation
  const g = k => (ix[k] === undefined || f[ix[k]] === undefined) ? "" : f[ix[k]].trim();
  const need = ["t", "kills"].concat(LP_H_INT_COLS);
  for (let i = 0; i < need.length; i++) if (ix[need[i]] === undefined) return null;
  const int = k => { const s = g(k); if (s === "") return 0; return /^[-+]?\d+$/.test(s) ? parseInt(s, 10) : NaN; };
  const t = /^[-+]?\d+$/.test(g("t")) ? parseInt(g("t"), 10) : NaN;
  if (isNaN(t)) return null;
  const v = {};
  for (let i = 0; i < LP_H_INT_COLS.length; i++){ v[LP_H_INT_COLS[i]] = int(LP_H_INT_COLS[i]); if (isNaN(v[LP_H_INT_COLS[i]])) return null; }
  const kills = g("kills") === "" ? 0 : Number(g("kills"));
  if (isNaN(kills)) return null;
  const expText = g("exp_total");
  let exp = null;
  if (expText !== ""){ if (!/^[-+]?\d+$/.test(expText)) return null; exp = parseInt(expText, 10); }
  const clanText = g("clan_id");
  let clanId = null;
  if (clanText !== ""){ if (!/^[-+]?\d+$/.test(clanText)) return null; clanId = parseInt(clanText, 10); }
  const name = f[ix.name] === undefined ? "" : lpHIntern(f[ix.name]);
  if (!name) return null;
  const xs = g("x"), ys = g("y");
  const x = parseFloat(xs), y = parseFloat(ys);
  const ivlText = g("interval_ms"); // the sample interval the export recorded (absent in runs from before it existed)
  const ivl = /^\d+$/.test(ivlText) ? parseInt(ivlText, 10) : 0;
  return { t, id: v.id, name, cls: v["class"], clsName: lpHIntern(g("class_name")), level: v.level, exp, adena: v.adena, activity: lpHIntern(g("activity")), zone: lpHIntern(g("zone")), town: lpHIntern(g("town")),
    gearTier: v.gear_tier, soulshots: v.soulshots, escapes: v.escapes, deaths: v.deaths, kills, adenaEarned: v.adena_earned, itemsWorth: v.items_worth, phase: lpHIntern(g("phase")), clanId,
    hasX: xs !== "", x: isNaN(x) ? 0 : Math.trunc(x), y: isNaN(y) ? 0 : Math.trunc(y), z: g("z"), kind: lpHIntern(g("pos_kind")), ivl };
}
// Thins the sample rows of a big run while they are read, one at a time, without knowing how many there will be: it keeps
// every `stride`-th row of a bot (stride 1 to begin with) and, besides those, the rows where the bot's activity, zone or phase
// changes (flagged `ch`). When more than maxRows are held the stride doubles and the held rows are thinned to match: regular
// rows to every new-stride-th row, change rows to every other one. So change rows are thinned like the rest, evenly over the
// whole run (a late part of a big run keeps its change rows), and a bot's last row is always kept.
const LP_H_MAX_STRIDE = 1 << 30; // the stride never grows past this (it would take 2^30 rows of one bot)
class LpHSampleThinner {
  constructor(maxRows){
    this.maxRows = maxRows;
    this.stride = 1;
    this.held = 0; this.total = 0; this.dropParity = 0; this.limit = maxRows; this.capped = false;
    this.bots = new Map(); this.seen = new Map(); this.lastState = new Map(); this.skipped = new Map(); this.lastT = new Map(); this.gaps = new Map();
    this.hasX = false; this.hasPhase = false;
  }
  add(row){
    const key = row.id;
    this.total++;
    const lt = this.lastT.get(key);
    if (lt !== undefined && row.t > lt){ const gap = row.t - lt; this.gaps.set(gap, (this.gaps.get(gap) || 0) + 1); }
    this.lastT.set(key, row.t);
    this.hasX = this.hasX || row.hasX;
    this.hasPhase = this.hasPhase || row.phase !== "";
    const state = row.activity + "\u0001" + row.zone + "\u0001" + row.phase;
    const n = (this.seen.get(key) || 0) + 1;
    this.seen.set(key, n);
    const regular = n % this.stride === 0;
    const changed = this.lastState.get(key) !== state;
    this.lastState.set(key, state);
    if (!regular && !changed){ this.skipped.set(key, row); return; } // dropped unless it turns out to be the bot's last row
    row.n = n; row.ch = !regular; row.first = (n === 1); // a bot's first row is never thinned: the replay starts where the run does
    this.skipped.delete(key);
    let list = this.bots.get(key);
    if (!list){ list = []; this.bots.set(key, list); }
    list.push(row);
    this.held++;
    if (this.maxRows && this.held > this.limit){
      // thin to 3/4 of the budget, not just under it, so the next compaction is a while away; go on only while a pass made real progress
      let before = this.held;
      this.compact();
      while (this.held > this.maxRows * 0.75 && this.held <= before * 0.75){ before = this.held; this.compact(); }
      // what cannot be dropped (each bot keeps its first and last row) makes the budget unreachable: wait for the rows to grow by half
      this.limit = this.held > this.maxRows * 0.9 ? Math.floor(this.held * 1.5) : this.maxRows;
      this.capped = this.stride >= LP_H_MAX_STRIDE;
    }
  }
  compact(){
    this.stride = Math.min(this.stride * 2, LP_H_MAX_STRIDE);
    let held = 0;
    this.bots.forEach((list, key) => {
      const kept = list.filter((r, idx) => {
        if (idx === list.length - 1) return true; // a bot's last held row stays
        if (r.first || r.n % this.stride === 0){ r.ch = false; return true; }
        if (!r.ch) return false;
        this.dropParity ^= 1; // every other change row stays
        return this.dropParity === 0;
      });
      this.bots.set(key, kept);
      held += kept.length;
    });
    this.held = held;
  }
  finish(){
    this.skipped.forEach((row, key) => { let list = this.bots.get(key); if (!list){ list = []; this.bots.set(key, list); } list.push(row); });
    let rows = 0;
    this.bots.forEach(list => { list.sort((a, b) => a.t - b.t); rows += list.length; });
    let interval = 0, sum = 0;
    this.gaps.forEach(c => { sum += c; });
    if (sum){
      const half = Math.floor(sum / 2);
      let counted = 0;
      const gaps = Array.from(this.gaps.keys()).sort((a, b) => a - b);
      for (let i = 0; i < gaps.length; i++){ counted += this.gaps.get(gaps[i]); if (counted > half){ interval = gaps[i]; break; } }
    }
    return { bots: this.bots, interval, spanGap: Math.min(interval * this.stride, 1e15), thin: this.stride, strideCapped: this.capped, rows, totalRows: this.total, hasX: this.hasX, hasPhase: this.hasPhase };
  }
}

// ---------------------------------------------------------------- rates, parity, compare
// The [prev, cur, hours] spans of one bot's rows that count for rates: both samples hunting, in the same zone (and phase), at most
// two intervals apart, exp known at both ends. A span that starts hunting and ends with the bot dead counts too, with its death
// (the zone is then the one it was hunting in, and a loss of exp is not counted as negative exp): a bot that dies stops hunting, so
// without this no death would ever fall inside a hunting span.
function lpHHuntingSpans(rows, interval, samePhase){
  const out = [];
  for (let i = 1; i < rows.length; i++){
    const prev = rows[i - 1], cur = rows[i];
    const hunting = a => a === "" || a === "hunting";
    if (!hunting(prev.activity)) continue;
    if (cur.activity !== "dead" && (prev.activity !== cur.activity || prev.zone !== cur.zone || !hunting(cur.activity))) continue;
    if (samePhase !== false && prev.phase !== cur.phase) continue;
    if (cur.t - prev.t > 2 * interval || prev.exp === null || cur.exp === null) continue;
    out.push([prev, cur, (cur.t - prev.t) / LP_H_HOUR]);
  }
  return out;
}
// [hours, kills, deaths, exp, adena] per span
function lpHSpanTuple(prev, cur, hours){
  const dead = cur.activity === "dead";
  return [hours, Math.max(0, cur.kills - prev.kills), Math.max(0, cur.deaths - prev.deaths), dead ? Math.max(0, cur.exp - prev.exp) : cur.exp - prev.exp, dead ? Math.max(0, cur.adena - prev.adena) : cur.adena - prev.adena];
}
function lpHAdd(total, span){ for (let i = 0; i < 5; i++) total[i] += span[i]; }
function lpHRates(total){ const h = total[0]; return [1, 2, 3, 4].map(i => h > 0 ? total[i] / h : null); }
// The rule: a side is too small to judge under 1 hunting bot-hour (sim), under 10 kills, or (zone and level band rows) with fewer than 2 bots.
function lpHTooSmall(total, bots){
  const reasons = [];
  if (total[0] < LP_H_MIN_HOURS) reasons.push("under 1 h");
  if (total[1] < LP_H_MIN_KILLS) reasons.push("under 10 kills");
  if (bots !== null && bots !== undefined && bots < LP_H_MIN_BOTS) reasons.push("1 bot");
  return reasons;
}
// Hunting-span totals gathered from the RAW rows while they stream, so the rates never depend on how the replay rows were thinned
// (a dropped row would let one long span swallow a trip to town). The totals are exact. Kept per bot (hot and cold totals, and
// LP_H_BLOCKS fixed TIME WINDOWS over the run for Compare: the run's first to last sample time cut in equal windows, and a span
// belongs to the window its end time is in; so Compare's blocks are exact at any run size) and per zone, 5-level band and phase.
// Memory is bots x LP_H_BLOCKS x 5 numbers plus the zones.
// Assumes each bot's rows arrive in time order (the export writes them so, and the numbered copies are read oldest first); a row not
// later than its bot's previous one makes no span.
// The "two intervals apart" rule uses the interval the export recorded on the earlier row (`interval_ms`): exact, also when the setting
// changed mid-run. A run from before that column falls back to an estimate, the median gap of the first rows: it settles once at least
// LP_H_ESTIMATE rows were read AND LP_H_MIN_GAPS gaps were tallied (spans seen before that wait in a list, at most one per row read until it
// settles). Afterwards every LP_H_RECHECK gaps are checked and the estimate follows a change (a median more than 1.5 times off, and two
// batches in a row agreeing; only spans after the switch use the new value, so up to about a thousand gaps are still judged by the old one).
// With no bot having two rows there is no gap and no span: `rates.none` is set.
const LP_H_ESTIMATE = 20000, LP_H_MIN_GAPS = 1000, LP_H_RECHECK = 500;
class LpHRateAccumulator {
  // range {t0, t1}: the run's first and last sample time (for the Compare windows; t0 null: the first row added); blocks: how many windows
  constructor(estimateRows, range, blocks){
    this.estimateRows = estimateRows || LP_H_ESTIMATE;
    this.t0 = range ? range.t0 : 0; this.t1 = range ? range.t1 : 0; this.blockCount = blocks || LP_H_BLOCKS;
    this.prev = new Map(); this.bots = new Map(); this.cells = new Map(); this.pending = [];
    this.gapCounts = new Map(); this.gapTotal = 0; this.interval = null; this.rows = 0; this.batch = []; this.candidate = null; this.sawGap = false; this.recorded = false;
  }
  add(row){
    if (this.t0 === null) this.t0 = row.t;
    this.rows++;
    const prev = this.prev.get(row.id);
    let b = this.bots.get(row.id);
    if (!b){ b = { name: "", clsName: "", cls: 0, hot: new Float64Array(5), cold: new Float64Array(5), buf: new Float64Array(5 * this.blockCount) }; this.bots.set(row.id, b); }
    b.name = row.name; b.clsName = row.clsName; b.cls = row.cls;
    if (prev && row.t > prev.t){
      this.sawGap = true;
      const span = lpHSpanOf(prev, row);
      if (prev.ivl > 0){ this.recorded = true; if (span) this.record(row.id, span, prev.ivl); }
      else {
        const gap = row.t - prev.t;
        if (this.interval === null){ this.gapCounts.set(gap, (this.gapCounts.get(gap) || 0) + 1); this.gapTotal++; }
        else this.watch(gap);
        if (span){ if (this.interval === null) this.pending.push([row.id, span]); else this.record(row.id, span, this.interval); }
      }
    }
    this.prev.set(row.id, row);
    if (this.interval === null && this.rows >= this.estimateRows && this.gapTotal >= LP_H_MIN_GAPS) this.settle();
  }
  // Estimate only: follow a change of the sample interval.
  watch(gap){
    this.batch.push(gap);
    if (this.batch.length < LP_H_RECHECK) return;
    this.batch.sort((a, c) => a - c);
    const med = this.batch[this.batch.length >> 1];
    const off = m => this.interval > 0 && (m > 1.5 * this.interval || m < this.interval / 1.5);
    // switch only when two batches in a row agree on the new value (a noisy stretch does not flip it back and forth)
    if (!off(med)) this.candidate = null;
    else if (this.candidate && !(med > 1.5 * this.candidate || med < this.candidate / 1.5)){ this.interval = med; this.candidate = null; }
    else this.candidate = med;
    this.batch = [];
  }
  settle(){
    this.interval = 0;
    if (this.gapTotal){
      let counted = 0;
      const gaps = Array.from(this.gapCounts.keys()).sort((a, c) => a - c);
      for (let i = 0; i < gaps.length; i++){ counted += this.gapCounts.get(gaps[i]); if (counted > Math.floor(this.gapTotal / 2)){ this.interval = gaps[i]; break; } }
    }
    this.pending.forEach(p => this.record(p[0], p[1], this.interval));
    this.pending = []; this.gapCounts = new Map();
  }
  // The window of Compare a time falls in.
  windowOf(t){
    if (!(this.t1 > this.t0)) return 0;
    return Math.max(0, Math.min(this.blockCount - 1, Math.floor(this.blockCount * (t - this.t0) / (this.t1 - this.t0))));
  }
  record(id, span, limit){
    if (span.gap > 2 * limit) return;
    const b = this.bots.get(id);
    lpHAdd(b[span.side], span.tuple);
    const w = 5 * this.windowOf(span.t);
    for (let i = 0; i < 5; i++) b.buf[w + i] += span.tuple[i];
    const ck = span.zone + "\u0001" + span.band;
    let cell = this.cells.get(ck);
    if (!cell){ cell = { zone: span.zone, band: span.band, hot: [0, 0, 0, 0, 0], cold: [0, 0, 0, 0, 0], hotBots: new Set(), coldBots: new Set() }; this.cells.set(ck, cell); }
    lpHAdd(cell[span.side], span.tuple);
    cell[span.side + "Bots"].add(id);
  }
  finish(){
    if (this.interval === null) this.settle();
    this.bots.forEach(b => { b.blocks = []; for (let i = 0; i < this.blockCount; i++) b.blocks.push(b.buf.subarray(5 * i, 5 * i + 5)); });
    return { interval: this.interval, recorded: this.recorded, t0: this.t0, t1: this.t1, bots: this.bots, cells: this.cells, blockCount: this.blockCount, none: !this.sawGap };
  }
}
// The rates of rows held in memory (tests, and a run that was not read through the loader).
function lpHRatesOf(bots, blocks){
  let t0 = Infinity, t1 = -Infinity;
  bots.forEach(rows => rows.forEach(r => { if (r.t < t0) t0 = r.t; if (r.t > t1) t1 = r.t; }));
  const acc = new LpHRateAccumulator(Infinity, { t0, t1 }, blocks);
  bots.forEach(rows => rows.forEach(r => acc.add(r)));
  return acc.finish();
}
// One hunting span between two consecutive raw rows of a bot, or null: the rule of lpHHuntingSpans, with the gap left to the caller.
function lpHSpanOf(prev, cur){
  const hunting = a => a === "" || a === "hunting";
  if (!hunting(prev.activity)) return null;
  const dead = cur.activity === "dead";
  if (!dead && (prev.activity !== cur.activity || prev.zone !== cur.zone || !hunting(cur.activity))) return null;
  if (prev.phase !== cur.phase || prev.exp === null || cur.exp === null) return null;
  const at = dead ? prev : cur; // a span ending in death belongs to the zone it was hunting in
  return { t: cur.t, gap: cur.t - prev.t, tuple: lpHSpanTuple(prev, cur, (cur.t - prev.t) / LP_H_HOUR), side: prev.phase === "hot" ? "hot" : "cold", zone: at.zone || "-", band: Math.floor(at.level / 5) * 5 };
}
function lpHParityRow(name, group, hot, cold, hotBots, coldBots){
  const flag = Array.from(new Set(lpHTooSmall(hot, hotBots).concat(lpHTooSmall(cold, coldBots)))).sort();
  return { name, group, hot: lpHRates(hot), cold: lpHRates(cold), hours: [Math.round(hot[0] * 100) / 100, Math.round(cold[0] * 100) / 100], kills: [Math.round(hot[1]), Math.round(cold[1])],
    deaths: [hot[2], cold[2]], bots: [hotBots, coldBots], flag: flag.join(", ") };
}
function lpHParity(run){
  const R = run.rates || lpHRatesOf(run.bots); // from the raw rows, whatever was thinned for the replay
  const perBot = [];
  R.bots.forEach(b => { if (b.hot[0] > 0 && b.cold[0] > 0) perBot.push(lpHParityRow(b.name, b.clsName || "-", b.hot, b.cold, null, null)); });
  const cells = R.cells;
  const perZone = [];
  cells.forEach(cell => { if (cell.hot[0] > 0 && cell.cold[0] > 0) perZone.push(lpHParityRow(cell.zone, cell.band + "-" + (cell.band + 4), cell.hot, cell.cold, cell.hotBots.size, cell.coldBots.size)); });
  const order = (a, b) => ((a.flag ? 1 : 0) - (b.flag ? 1 : 0)) || (-Math.min(a.hours[0], a.hours[1]) + Math.min(b.hours[0], b.hours[1]));
  perBot.sort(order); perZone.sort(order);
  return { hasPhase: run.hasPhase, perZone, perBot: perBot.slice(0, 400), botsWithBoth: perBot.length,
    rule: "too small to judge when either side (hot or cold) has under " + LP_H_MIN_HOURS + " hunting bot-hour of sim time, under " + LP_H_MIN_KILLS + " kills, or (zone and level band rows) fewer than " + LP_H_MIN_BOTS + " bots" };
}
// Difference of pooled rates (A minus B) with its 95% bootstrap interval, resampling units (time blocks of a bot, or bots) separately in A and B.
function lpHBootstrap(aUnits, bUnits, rng, draws){
  const colSums = units => { const t = [0, 0, 0, 0, 0]; units.forEach(u => { for (let i = 0; i < 5; i++) t[i] += u[i]; }); return t; };
  const pooled = units => { const t = [0, 0, 0, 0, 0]; for (let k = 0; k < units.length; k++){ const u = units[Math.floor(rng() * units.length)]; for (let i = 0; i < 5; i++) t[i] += u[i]; } return lpHRates(t); };
  const baseA = lpHRates(colSums(aUnits)), baseB = lpHRates(colSums(bUnits));
  const diffs = [[], [], [], []];
  for (let n = 0; n < draws; n++){
    const ra = pooled(aUnits), rb = pooled(bUnits);
    for (let i = 0; i < 4; i++) if (ra[i] !== null && rb[i] !== null) diffs[i].push(ra[i] - rb[i]);
  }
  const out = [];
  for (let i = 0; i < 4; i++){
    const d = diffs[i].sort((a, b) => a - b);
    if (d.length < Math.floor(draws / 2) || baseA[i] === null || baseB[i] === null){ out.push([baseA[i], baseB[i], null, null, null]); continue; }
    out.push([baseA[i], baseB[i], baseA[i] - baseB[i], d[Math.floor(0.025 * d.length)], d[Math.min(d.length - 1, Math.floor(0.975 * d.length))]]);
  }
  return out;
}
function lpHCompare(a, b, draws, blockCount, maxBots){
  const rng = lpHRng(20260101);
  const perBot = run => {
    const out = new Map();
    const R = run.rates || lpHRatesOf(run.bots, blockCount); // from the raw rows, whatever was thinned for the replay
    blocks = R.blockCount;
    R.bots.forEach(b => { if (b.blocks.some(w => w[0] > 0)) out.set(b.name, [b.clsName || String(b.cls), b.blocks]); });
    return out;
  };
  let blocks = blockCount;
  const pa = perBot(a), pb = perBot(b);
  const hoursOf = spans => spans.reduce((s, x) => s + x[0], 0);
  const shared = Array.from(pa.keys()).filter(n => pb.has(n)).sort((x, y) => -Math.min(hoursOf(pa.get(x)[1]), hoursOf(pb.get(x)[1])) + Math.min(hoursOf(pa.get(y)[1]), hoursOf(pb.get(y)[1])));
  const bots = [];
  shared.slice(0, maxBots).forEach(name => {
    const ba = pa.get(name)[1], bb = pb.get(name)[1]; // the bot's fixed time windows in each run, exact sums of its spans
    const row = { name, group: pa.get(name)[0], hours: [Math.round(ba.reduce((s, x) => s + x[0], 0) * 100) / 100, Math.round(bb.reduce((s, x) => s + x[0], 0) * 100) / 100] };
    if (ba.filter(w => w[0] > 0).length >= 4 && bb.filter(w => w[0] > 0).length >= 4) row.m = lpHBootstrap(ba, bb, rng, draws);
    else { row.m = null; row.note = "too little data (hunting in under 4 of the " + blocks + " time windows)"; }
    bots.push(row);
  });
  const classesA = new Map(), classesB = new Map();
  [[pa, classesA], [pb, classesB]].forEach(([map, target]) => map.forEach(([cls, spans]) => {
    const tot = [0, 1, 2, 3, 4].map(i => spans.reduce((s, x) => s + x[i], 0));
    if (!target.has(cls)) target.set(cls, []);
    target.get(cls).push(tot);
  }));
  const classes = [];
  Array.from(new Set(Array.from(classesA.keys()).concat(Array.from(classesB.keys())))).sort().forEach(cls => {
    const ua = classesA.get(cls) || [], ub = classesB.get(cls) || [];
    const row = { name: cls, group: ua.length + " / " + ub.length + " bots", hours: [Math.round(ua.reduce((s, u) => s + u[0], 0) * 10) / 10, Math.round(ub.reduce((s, u) => s + u[0], 0) * 10) / 10] };
    if (ua.length >= 3 && ub.length >= 3) row.m = lpHBootstrap(ua, ub, rng, draws);
    else { row.m = null; row.note = "fewer than 3 bots in a run"; }
    classes.push(row);
  });
  return { bots, classes, shared: shared.length, onlyA: Array.from(pa.keys()).filter(n => !pb.has(n)).length, onlyB: Array.from(pb.keys()).filter(n => !pa.has(n)).length, draws, blocks, shownBots: bots.length };
}

// ---------------------------------------------------------------- why (decisions)
// At most cap decisions, time order kept: the first considered ones (up to half), the last one, the rest evenly spaced.
function lpHThinDecisions(decisions, cap){
  if (decisions.length <= cap) return decisions;
  const last = decisions.length - 1;
  const taken = new Set();
  if (cap > 0) taken.add(last);
  let n = 0;
  for (let i = 0; i < last && n < Math.floor(cap / 2); i++) if (decisions[i].considered){ taken.add(i); n++; }
  const rest = [];
  for (let i = 0; i < last; i++) if (!taken.has(i)) rest.push(i);
  const room = cap - taken.size;
  if (room > 0 && rest.length){ const take = Math.min(room, rest.length); for (let k = 0; k < take; k++) taken.add(rest[Math.floor(k * rest.length / room)]); }
  return Array.from(taken).sort((a, b) => a - b).map(i => decisions[i]);
}
function lpHConsidered(items){
  if (!Array.isArray(items)) return null;
  return items.filter(c => c && typeof c === "object").map(c => ({ goal: String(c.goal), priority: c.priority, reason: c.reason, blocker: c.blocker }));
}
// {bots: {name: [[t, label, level, activity, place, text, considered, chosen]]}, total, thinned, hasConsidered}
function lpHWhy(byName, decisionsTotal, maxDecisions){
  let held = 0;
  byName.forEach(v => { held += v.length; });
  let names = Array.from(byName.keys()).sort((a, b) => byName.get(b).length - byName.get(a).length);
  let cap = Math.floor(maxDecisions / Math.max(1, names.length));
  if (cap < 1){ names = names.slice(0, Math.max(0, maxDecisions)); cap = 1; }
  const out = {};
  let shown = 0, hasConsidered = false;
  names.forEach(name => {
    const list = held > maxDecisions ? lpHThinDecisions(byName.get(name), cap) : byName.get(name);
    shown += list.length;
    out[name] = list.map(d => [d.t || 0, d.t ? lpHSimLabel(d.t) : (d.sim || ""), d.level, d.activity || "", d.zone || d.town || "", String(d.text || "").slice(0, 400), lpHConsidered(d.considered), d.chosen || null]);
  });
  byName.forEach(v => { if (!hasConsidered && v.some(d => d.considered)) hasConsidered = true; });
  return { bots: out, total: decisionsTotal, thinned: decisionsTotal - shown, hasConsidered };
}

// ---------------------------------------------------------------- economy
function lpHNum(v){ return (typeof v === "number" && isFinite(v)) ? v : null; }
// Charts from economy.jsonl snapshots (any field may be null). null when there are none.
function lpHEconomy(snaps){
  if (!snaps || !snaps.length) return null;
  const n = snaps.length;
  const t0 = snaps[0].t || 0;
  const xs = snaps.map(s => Math.round((((s.t || t0) - t0) / LP_H_HOUR) * 1000) / 1000);
  const series = {};
  const slot = (chart, name) => { const c = series[chart] || (series[chart] = {}); return c[name] || (c[name] = new Array(n).fill(null)); };
  const acc = (chart, name, i, value) => { value = lpHNum(value); if (value !== null){ const s = slot(chart, name); s[i] = (s[i] || 0) + value; } };
  snaps.forEach((s, i) => {
    slot("Adena held by cold bots", "adena")[i] = lpHNum(s.cold_adena);
    slot("Cold bots", "bots")[i] = lpHNum(s.cold_bots);
    const window = lpHNum(s.window_ms);
    if (window){ // sums over the trailing window, so shown per sim hour to be comparable between samples
      ["adena_created", "adena_removed"].forEach(key => { const v = lpHNum(s[key]); slot("Adena created vs removed (per sim hour, trailing window)", key.split("_")[1])[i] = v === null ? null : v * LP_H_HOUR / window; });
    }
    (Array.isArray(s.towns) ? s.towns : []).forEach(town => {
      if (!town || typeof town !== "object") return;
      const name = String(town.town);
      slot("Stock value per town", name)[i] = lpHNum(town.stock_value);
      slot("Stock count per town", name)[i] = lpHNum(town.stock_count);
      (Array.isArray(town.top) ? town.top : []).forEach(e => { if (e && typeof e === "object" && e.item !== null && e.item !== undefined) slot("Prices of top listed items", "item " + e.item + " (" + name + ")")[i] = lpHNum(e.price); });
      (Array.isArray(town.shots) ? town.shots : []).forEach(shot => {
        if (!shot || typeof shot !== "object") return;
        const grade = String(shot.grade);
        acc("Shots wanted vs fired per hour (all towns)", grade + " wanted", i, shot.wanted_per_hour);
        acc("Shots wanted vs fired per hour (all towns)", grade + " fired", i, shot.fired_per_hour);
        acc("Shot stock (all towns)", grade + " stock", i, shot.stock);
      });
    });
  });
  const charts = [];
  ["Adena held by cold bots", "Cold bots", "Adena created vs removed (per sim hour, trailing window)", "Stock value per town", "Stock count per town", "Prices of top listed items",
    "Shots wanted vs fired per hour (all towns)", "Shot stock (all towns)"].forEach(title => {
    const data = series[title] || {};
    const peak = k => data[k].reduce((m, v) => (v !== null && v > m) ? v : m, 0);
    const names = Object.keys(data).sort((a, b) => peak(b) - peak(a)).slice(0, title === "Prices of top listed items" ? 10 : 12).filter(k => data[k].some(v => v !== null));
    if (names.length) charts.push({ title, series: names.map(k => ({ name: k, values: data[k] })) });
  });
  return { x: xs, charts, snapshots: n };
}

// ---------------------------------------------------------------- positions and replay frames
function lpHJitter(botId, radius){
  const h = Math.imul(botId | 0, 2654435761 | 0) >>> 0;
  return [((h & 0xFFFF) / 65535 - 0.5) * 2 * radius, ((h >>> 16) / 65535 - 0.5) * 2 * radius];
}
// {x, y, kind} for a sample row: its own x, y when the export has them, else the zone or town it is at (estimated), else null.
function lpHPosition(row, anchors){
  const kind = row.kind || "";
  if ((row.x || row.y) && kind !== "none"){
    let x = row.x, y = row.y;
    if (kind === "zone" || kind === "town"){ const j = lpHJitter(row.id, 150); x = Math.trunc(x + j[0]); y = Math.trunc(y + j[1]); } // one shared point for many bots: spread them a little
    return { x, y, kind: kind || "exact" };
  }
  if (anchors){
    const zone = anchors.zones[row.zone || ""];
    if (zone){ const j = lpHJitter(row.id, 900); return { x: Math.trunc(zone[0] + j[0]), y: Math.trunc(zone[1] + j[1]), kind: "zone (estimated)" }; }
    const town = anchors.towns[row.town || ""] || anchors.towns[row.zone || ""];
    if (town){ const j = lpHJitter(row.id, 500); return { x: Math.trunc(town[0] + j[0]), y: Math.trunc(town[1] + j[1]), kind: "town (estimated)" }; }
  }
  return null;
}
// Index of the last row with t <= time, -1 when there is none.
function lpHRowAt(rows, t){
  let lo = 0, hi = rows.length - 1, ans = -1;
  while (lo <= hi){ const mid = (lo + hi) >> 1; if (rows[mid].t <= t){ ans = mid; lo = mid + 1; } else hi = mid - 1; }
  return ans;
}
function lpHFrameTimes(run){
  let t0 = Infinity, t1 = -Infinity;
  run.bots.forEach(rows => { t0 = Math.min(t0, rows[0].t); t1 = Math.max(t1, rows[rows.length - 1].t); });
  if (t0 > t1) return [];
  const frames = Math.max(2, Math.min(LP_H_FRAMES, Math.floor((t1 - t0) / Math.max(1, run.interval)) + 1));
  const times = [];
  for (let k = 0; k < frames; k++) times.push(t0 + Math.floor((t1 - t0) * k / (frames - 1)));
  return times;
}
// The bot object the monitor's map, roster and bot panel read, from a sample row.
function lpHBotFromRow(r, anchors){
  const pos = lpHPosition(r, anchors);
  const townish = LP_TOWN_ACTIVITIES.indexOf(r.activity) >= 0 || r.activity === "dead";
  return { id: String(r.id), name: r.name, level: r.level, classId: r.cls, race: null, activity: r.activity || "hunting", hot: r.phase === "hot", zone: townish ? "" : r.zone, town: townish ? (r.town || r.zone) : "",
    x: pos ? pos.x : null, y: pos ? pos.y : null, z: r.z === "" ? null : r.z, posKind: pos ? pos.kind : "none known", phase: r.phase, adena: r.adena, kills: r.kills, deaths: r.deaths,
    adenaEarned: r.adenaEarned, soulshots: r.soulshots, escapes: r.escapes, gearTier: r.gearTier, itemsWorth: r.itemsWorth, clanId: r.clanId || 0, histT: r.t };
}
// Every bot as of sim time ft: its latest sample at or before it; a bot whose last sample is long past (retired) is left out.
function lpHBotsAt(run, ft, anchors){
  const simGap = 3 * Math.max(run.spanGap, 1);
  const out = [];
  run.bots.forEach(rows => {
    const i = lpHRowAt(rows, ft);
    if (i < 0) return;
    const r = rows[i];
    if (ft - r.t > simGap && i === rows.length - 1) return;
    out.push(lpHBotFromRow(r, anchors));
  });
  return out;
}

// ---------------------------------------------------------------- reading the files
// The names of one export file in reading order: its numbered copies .1, .2 ... by number (oldest first; a faster sim
// run keeps every full file as the next number), then the live file.
function lpHOrderFiles(names, base){
  const chunks = [];
  names.forEach(n => {
    if (n.indexOf(base + ".") !== 0) return;
    const rest = n.slice(base.length + 1);
    if (/^[0-9]+$/.test(rest)) chunks.push([parseInt(rest, 10), n]);
  });
  chunks.sort((a, b) => a[0] - b[0]);
  const out = chunks.map(c => c[1]);
  if (names.indexOf(base) >= 0) out.push(base);
  return out;
}
// The handles of one export file's copies in reading order. The files themselves are opened one at a time (lpHEachFile): the
// desktop launcher's bridge holds a whole file in memory per getFile().
async function lpHFiles(dir, name){
  const names = [];
  for await (const e of dir.values()) if (e.kind === "file") names.push(e.name);
  const out = [];
  for (const n of lpHOrderFiles(names, name)) out.push(await dir.getFileHandle(n));
  return out;
}
// Calls fn(file, index) for each handle in turn and lets go of the file before opening the next. first: the first handle's file when it is already open.
async function lpHEachFile(handles, fn, first){
  for (let i = 0; i < handles.length; i++){
    let file = (i === 0 && first) ? first : await handles[i].getFile();
    await fn(file, i);
    file = null;
  }
}
const LP_H_CHUNK = 4 * 1024 * 1024;
// Calls onLine for each line of a file read in chunks. With csv, a line with an open quote is joined to the next one (a field may hold a line break).
async function lpHReadLines(file, onLine, opts){
  opts = opts || {};
  const decoder = new TextDecoder("utf-8");
  let carry = "", pending = null;
  const quotes = s => s.split('"').length - 1;
  const feed = line => {
    if (opts.csv){
      if (pending !== null){ pending += "\n" + line; if (quotes(pending) % 2 === 0){ const l = pending; pending = null; onLine(l); } return; }
      if (quotes(line) % 2 === 1){ pending = line; return; }
    }
    onLine(line);
  };
  for (let off = 0; off < file.size; off += LP_H_CHUNK){
    const end = Math.min(file.size, off + LP_H_CHUNK);
    carry += decoder.decode(new Uint8Array(await file.slice(off, end).arrayBuffer()), { stream: end < file.size });
    const parts = carry.split("\n");
    carry = parts.pop();
    for (let i = 0; i < parts.length; i++) feed(parts[i].endsWith("\r") ? parts[i].slice(0, -1) : parts[i]);
    if (opts.progress) opts.progress(end / file.size);
  }
  if (carry) feed(carry.endsWith("\r") ? carry.slice(0, -1) : carry);
}
async function lpHStreamJson(handles, onItem, progress){
  await lpHEachFile(handles, file => lpHReadLines(file, line => {
    if (!line.trim()) return;
    try{ onItem(JSON.parse(line)); }catch(_){}
  }, { progress }));
}
const LP_H_EDGE = 256 * 1024;
// The t of the first and of the last complete sample row of one file, reading only its two ends; null for a file without rows.
async function lpHFileEdges(file){
  if (!file.size) return null;
  const text = async (a, b) => new TextDecoder("utf-8").decode(new Uint8Array(await file.slice(a, b).arrayBuffer()));
  const head = (await text(0, Math.min(file.size, LP_H_EDGE))).split("\n").map(l => l.endsWith("\r") ? l.slice(0, -1) : l);
  const header = lpHCsvFields(head[0]);
  const tOf = line => {
    const f = lpHCsvFields(line);
    return (f.length >= header.length && /^[-+]?\d+$/.test(f[0].trim())) ? parseInt(f[0].trim(), 10) : null;
  };
  if (header[0].trim() !== "t") return null;
  const first = head.length > 2 || file.size <= LP_H_EDGE ? tOf(head[1] || "") : null; // a first row cut by the read size is not trusted
  if (first === null) return null;
  const start = Math.max(0, file.size - LP_H_EDGE);
  const tail = (await text(start, file.size)).split("\n").map(l => l.endsWith("\r") ? l.slice(0, -1) : l);
  if (start > 0) tail.shift(); // the first line of the tail is probably cut
  for (let i = tail.length - 1; i >= 0; i--){ const t = tail[i] ? tOf(tail[i]) : null; if (t !== null) return { first, last: t }; }
  return { first, last: first };
}
// {t1, file, index}: the last row of the newest file that has rows (rows are written in time order) and that file; null when no file has rows.
// Only the end of the file is read, but the desktop launcher's bridge hands over a whole file per getFile(), so the file is
// returned too: when it is also the first one read (a run of one file), the loader reads it from here instead of again.
async function lpHLastTime(handles){
  for (let i = handles.length - 1; i >= 0; i--){
    const file = await handles[i].getFile();
    const e = await lpHFileEdges(file);
    if (e) return { t1: e.last, file, index: i };
  }
  return null;
}
// Loads one run folder: {bots: Map id -> rows, interval, spanGap, thin, rows, totalRows, hasX, hasPhase, why, economy, decisionsTotal, t0, t1}. null when it has no samples.
async function lpHLoadRun(dir, progress, maxRows){
  const files = await lpHFiles(dir, LP_H_FILES.samples);
  if (!files.length) return null;
  const say = p => { if (progress) progress(p); };
  const last = await lpHLastTime(files); // the run's last sample time, from the end of the newest file; the first comes with the first row read
  if (!last) return null;
  const range = { t0: null, t1: last.t1 };
  const reuse = last.index === 0 ? last.file : null; // one file at a time: any other file is let go and opened again in turn
  last.file = null;
  const thinner = new LpHSampleThinner(maxRows === undefined ? LP_H_MAX_ROWS : maxRows);
  const rates = new LpHRateAccumulator(undefined, range);
  await lpHEachFile(files, (file, n) => {
    let ix = null;
    return lpHReadLines(file, line => {
      const f = lpHCsvFields(line);
      if (!ix){ ix = { __len: f.length }; f.forEach((h, i) => { ix[h.trim()] = i; }); return; }
      const row = lpHSampleRow(f, ix);
      if (row){
        if (row.t <= range.t1) rates.add(row); // a row the server wrote after the range was read would all land in the last Compare window
        thinner.add(row);
      }
    }, { csv: true, progress: p => say("Reading samples, file " + (n + 1) + " of " + files.length + ", " + Math.round(p * 100) + "%") });
  }, reuse);
  const run = thinner.finish();
  if (!run.bots.size) return null;
  run.rates = rates.finish();
  say("Reading decisions...");
  const keeper = new LpHDecisionKeeper(lpHDecisionsPerBot(run.bots.size));
  await lpHStreamJson(await lpHFiles(dir, LP_H_FILES.decisions), d => keeper.add(d));
  const kept = keeper.result();
  run.why = lpHWhy(kept.byName, kept.total, LP_H_MAX_DECISIONS);
  run.decisionsTotal = kept.total;
  run.economy = await lpHLoadEconomy(dir);
  let t0 = Infinity, t1 = -Infinity;
  run.nameToId = new Map();
  run.bots.forEach((rows, id) => { t0 = Math.min(t0, rows[0].t); t1 = Math.max(t1, rows[rows.length - 1].t); run.nameToId.set(rows[rows.length - 1].name, String(id)); });
  run.t0 = t0; run.t1 = t1;
  return run;
}
async function lpHLoadEconomy(dir){
  const dec = new LpHDecimator(LP_H_MAX_ECONOMY);
  await lpHStreamJson(await lpHFiles(dir, LP_H_FILES.economy), s => { if (s && typeof s === "object" && !Array.isArray(s)) dec.add(s); });
  return dec.result().sort((a, b) => (a.t || 0) - (b.t || 0));
}

// ---------------------------------------------------------------- where the run folders are
// The folder next to the snapshot (game/log): the one the monitor found, else look for it under the remembered game folder.
async function lpHLogDir(){
  if (lpState.logDir) return lpState.logDir;
  if (typeof rememberedDir === "undefined" || !rememberedDir) return null;
  for (const hop of [["log"], ["game", "log"], []]){
    try{
      let d = rememberedDir;
      for (const h of hop) d = await d.getDirectoryHandle(h);
      await d.getFileHandle("LivingPopulation.json");
      return d;
    }catch(_){}
  }
  return null;
}
async function lpHEnsureRuns(force){
  if (lpHist.runsLoaded && !force) return;
  lpHist.runs = []; lpHist.runsNote = "";
  const dir = await lpHLogDir();
  lpHist.logDir = dir;
  if (!dir){
    lpHist.runsNote = "History reads the analysis export next to the snapshot. Open your game folder (top of the page) instead of loading a single file.";
  } else {
    try{
      const rd = await dir.getDirectoryHandle(LP_H_RUNS_DIR);
      for await (const e of rd.values()) if (e.kind === "directory") lpHist.runs.push({ key: e.name, dir: e });
      lpHist.runs.sort((a, b) => a.key < b.key ? 1 : a.key > b.key ? -1 : 0);
    }catch(_){}
  }
  lpHist.runsLoaded = true;
}
function lpHRunDir(key){
  if (!key || key === "current") return lpHist.logDir || null;
  const r = lpHist.runs.find(x => x.key === key);
  return r ? r.dir : null;
}
function lpHRunOptionsHtml(selected, noneLabel){
  return (noneLabel ? '<option value="">' + escapeHtml(noneLabel) + '</option>' : '') + '<option value="current"' + (selected === "current" ? " selected" : "") + '>Current run (live files)</option>' +
    lpHist.runs.map(r => '<option value="' + escapeHtml(r.key) + '"' + (selected === r.key ? " selected" : "") + '>' + escapeHtml(r.key) + '</option>').join("");
}
// Zone and town points of the Living Population catalog (zones.xml), to place old runs that have no x, y columns.
async function lpHLoadAnchors(){
  if (lpHist.anchorsTried) return;
  lpHist.anchorsTried = true;
  if (typeof rememberedDir === "undefined" || !rememberedDir || typeof DOMParser === "undefined") return;
  for (const hop of [["modules", "living-population", "data", "zones.xml"], ["game", "modules", "living-population", "data", "zones.xml"]]){
    try{
      let d = rememberedDir;
      for (let i = 0; i < hop.length - 1; i++) d = await d.getDirectoryHandle(hop[i]);
      const text = await (await (await d.getFileHandle(hop[hop.length - 1])).getFile()).text();
      lpHist.anchors = lpHParseAnchors(new DOMParser().parseFromString(text, "text/xml"));
      return;
    }catch(_){}
  }
}
// ({zone: [x, y]}, {town: [x, y]}) from the catalog: a zone's point is the middle of its hunting spots; a zone with a "ground" uses that ground's.
function lpHParseAnchors(doc){
  const zones = {}, towns = {}, grounds = {};
  Array.from(doc.querySelectorAll("town")).forEach(t => { const x = parseInt(t.getAttribute("x"), 10), y = parseInt(t.getAttribute("y"), 10); if (!isNaN(x) && !isNaN(y)) towns[t.getAttribute("name")] = [x, y]; });
  const all = Array.from(doc.querySelectorAll("zone"));
  all.forEach(z => {
    const spots = Array.from(z.querySelectorAll("spot")).map(s => [parseInt(s.getAttribute("x"), 10), parseInt(s.getAttribute("y"), 10)]).filter(p => !isNaN(p[0]) && !isNaN(p[1]));
    if (spots.length) grounds[z.getAttribute("name")] = [Math.trunc(spots.reduce((s, p) => s + p[0], 0) / spots.length), Math.trunc(spots.reduce((s, p) => s + p[1], 0) / spots.length)];
  });
  all.forEach(z => { const name = z.getAttribute("name"); if (grounds[name]) zones[name] = grounds[name]; else if (grounds[z.getAttribute("ground")]) zones[name] = grounds[z.getAttribute("ground")]; });
  return { zones, towns };
}

// ---------------------------------------------------------------- the History page
function lpHEl(id){ return document.getElementById(id); }
function lpHActive(){ return state.activeTab === "__lp_hist"; }
// Bots to fill the class (and race) filters from: the whole run, not just the bots of one frame.
function lpOptionBots(){ return lpHActive() ? lpHist.optionBots : lpBots(); }
function lpHSetStatus(msg, warn){
  const el = lpHEl("lpHStatus");
  if (el){ el.textContent = msg || ""; el.classList.toggle("warn", !!warn); }
}
// The page: the section's usual header, a bar to pick the run(s) and the sub-view, the replay's time bar and filters, the
// host the World map's map is moved into for the replay, and the body of the other sub-views.
function lpBuildHistoryPanel(){
  const sec = lpPanel("__lp_hist",
    '<div class="lp-bar">' +
      '<div class="lp-title"><span class="lp-eyebrow">Living Population</span><strong>History</strong></div>' +
      '<div class="lp-stats"></div>' +
    '</div>' +
    '<div class="lp-hbar">' +
      '<label>Run <select id="lpHRunA"></select></label>' +
      '<label>Compare with <select id="lpHRunB"></select></label>' +
      '<div id="lpHSub" class="lp-seg" role="group" aria-label="History view"><button type="button" data-lp-hsub="replay" class="active">Replay</button><button type="button" data-lp-hsub="why">Why</button><button type="button" data-lp-hsub="parity">Hot vs cold</button><button type="button" data-lp-hsub="compare">Compare</button></div>' +
      '<label title="How many sample rows the Replay keeps in memory per run. Hot vs cold and Compare always use every row.">Replay detail <select id="lpHDetail">' + LP_H_DETAIL.map(d => '<option value="' + d[0] + '">' + d[1] + '</option>').join("") + '</select></label>' +
      '<button type="button" id="lpHReload" class="btn btn-ghost lp-btn" title="Read the run folders and files again">Reload runs</button>' +
      '<span id="lpHStatus" class="lp-hstatus"></span>' +
    '</div>' +
    '<div id="lpHTime" class="lp-htime">' +
      '<button type="button" id="lpHPlay" class="btn btn-ghost lp-btn">Play</button>' +
      '<label>Speed <select id="lpHSpeed"><option>1</option><option>2</option><option selected>4</option><option>8</option></select></label>' +
      '<input type="range" id="lpHSlider" min="0" max="0" value="0" aria-label="Sim time">' +
      '<b id="lpHClock"></b>' +
      '<label><input type="checkbox" id="lpHTrail"> Trail of the selected bot</label>' +
    '</div>' +
    '<div class="lp-filters" data-lp-filters></div>' +
    '<div id="lpHReplay" class="lp-hreplay"></div>' +
    '<div id="lpHistory" class="lp-hbody" hidden></div>', "lp-full");
  sec.firstChild.id = "lpHRoot";
  return sec;
}
// Opening the page: borrow the map, then load the run(s).
async function lpHistOpen(){
  lpMapInit();
  const main0 = lpHEl("lpMain"), host0 = lpHEl("lpHReplay");
  if (main0 && host0 && main0.parentNode !== host0){ lpHist.worldSel = lpState.selected; lpHist.worldCluster = lpState.cluster; lpState.cluster = null; } // the World map's selection waits until the map goes home
  if (lpHist.sel !== undefined){ lpState.selected = lpHist.sel; lpHist.sel = undefined; } else if (main0 && host0 && main0.parentNode !== host0) lpState.selected = null;
  const main = lpHEl("lpMain"), host = lpHEl("lpHReplay");
  if (main && host && main.parentNode !== host) host.appendChild(main);
  lpHistApply();
  await lpHistEnter();
}
// Give the map back to the World map page (the page the other pages and the next visit expect it on).
function lpHMapHome(){
  lpHStopPlay();
  const main = lpHEl("lpMain"), home = lpHEl("lpRoot");
  if (main && home && main.parentNode !== home){
    home.appendChild(main);
    lpHist.sel = lpState.selected; // the replay's selection comes back with the page
    lpState.selected = lpHist.worldSel === undefined ? null : lpHist.worldSel; // and the World map gets its own back
    lpState.cluster = lpHist.worldCluster === undefined ? null : lpHist.worldCluster;
    lpHist.worldSel = undefined; lpHist.worldCluster = undefined;
  }
}
async function lpHistEnter(){
  await lpHEnsureRuns();
  lpHFillRunSelects();
  if (!lpHist.aKey){
    // the current run, or when it has no samples (the run just ended) the newest archived one
    let key = "current";
    const cur = lpHist.logDir && await lpHFiles(lpHist.logDir, LP_H_FILES.samples);
    if ((!cur || !cur.length) && lpHist.runs.length) key = lpHist.runs[0].key;
    lpHist.aKey = key;
    lpHFillRunSelects();
  }
  // the current run is still being written: read it again when it is a while old
  const stale = r => r && r.key === "current" && Date.now() - r.loadedAt > 60000;
  if (!lpHist.a || lpHist.a.key !== lpHist.aKey || stale(lpHist.a)) await lpHLoadSlot("a", lpHist.aKey);
  else lpHistRefresh();
  if (lpHist.bKey && (!lpHist.b || lpHist.b.key !== lpHist.bKey || stale(lpHist.b))) await lpHLoadSlot("b", lpHist.bKey);
}
function lpHFillRunSelects(){
  const a = lpHEl("lpHRunA"), b = lpHEl("lpHRunB"), d = lpHEl("lpHDetail");
  if (d) d.value = String(lpHReplayRows());
  if (a) a.innerHTML = lpHRunOptionsHtml(lpHist.aKey, "");
  if (b) b.innerHTML = lpHRunOptionsHtml(lpHist.bKey, "none");
  if (a && !lpHist.aKey) a.value = "";
}
async function lpHSelectRun(slot, key){
  if (slot === "a") lpHist.aKey = key; else lpHist.bKey = key;
  if (slot === "b" && !key){ lpHist.b = null; lpHist.compare = null; lpHistRefresh(); return; }
  if (slot === "a" && !key) return;
  await lpHLoadSlot(slot, key);
}
async function lpHReloadAll(){
  lpHist.runsLoaded = false;
  await lpHEnsureRuns(true);
  lpHFillRunSelects();
  lpHist.econ = null;
  if (lpHist.aKey) await lpHLoadSlot("a", lpHist.aKey);
  if (lpHist.bKey) await lpHLoadSlot("b", lpHist.bKey);
}
// Clicks, changes and typing of this page and of the economy history in the Market page. Each returns true when it took the event.
function lpHistClick(ev){
  const t = ev.target;
  const sub = t.closest("button[data-lp-hsub]");
  if (sub){ lpHSetSub(sub.dataset.lpHsub); return true; }
  if (t.closest("#lpHReload")){ lpHReloadAll(); return true; }
  if (t.closest("#lpHPlay")){ lpHTogglePlay(); return true; }
  if (t.closest("#lpHWhyMore")){ lpHist.why.shown += 200; lpHRenderWhyList(); return true; }
  const onMap = t.closest("button[data-lp-honmap]");
  if (onMap){ lpHShowOnMap(Number(onMap.dataset.lpHonmap), onMap.dataset.lpHname); return true; }
  const go = t.closest("[data-lp-hsub-go]");
  if (go){ lpHSetSub(go.dataset.lpHsubGo); return true; }
  if (t.closest("#lpMkRunReload")){ lpHist.runsLoaded = false; lpHEnsureEconomy(true); return true; }
  return false;
}
function lpHistChange(ev){
  const t = ev.target;
  if (t.id === "lpHRunA") lpHSelectRun("a", t.value);
  else if (t.id === "lpHRunB") lpHSelectRun("b", t.value);
  else if (t.id === "lpMkRun"){ lpHist.eKey = t.value; lpHEnsureEconomy(); }
  else if (t.id === "lpHDetail"){
    lpHDetailChoice = t.value;
    try{ localStorage.setItem(LP_H_DETAIL_KEY, t.value); }catch(_){}
    if (lpHist.aKey || lpHist.bKey) lpHReloadAll(); // the rows kept are decided while reading, so read the runs again
  }
  else if (t.id === "lpHTrail"){ lpHist.trail = t.checked; lpMapDraw(); }
}
function lpHistInput(ev){
  const t = ev.target, id = t.id;
  if (id === "lpHSlider"){ lpHist.frame = Number(t.value) || 0; lpHistShowFrame(); return true; }
  if (id === "lpHWhyOpts" || id === "lpHWhyFind"){ lpHist.why.only = lpHEl("lpHWhyOpts").checked; lpHist.why.find = lpHEl("lpHWhyFind").value.toLowerCase(); lpHist.why.shown = 200; lpHRenderWhyList(); return true; }
  if (id === "lpHWhyBot"){ lpHist.why.bot = t.value; lpHist.why.shown = 200; lpHist.why.focusT = null; lpHRenderWhyList(); return true; }
  if (t.name === "lpHMetric"){ lpHRenderCompare(); return true; }
  return false;
}
async function lpHLoadSlot(slot, key){
  const token = ++lpHist.tokens[slot]; // a slot only cancels its own earlier load
  const dir = lpHRunDir(key);
  lpHist.error = "";
  const name = slot === "a" ? "A" : "B";
  if (!dir){ lpHist.error = "That run folder could not be found."; lpHSetStatus(lpHist.error, true); lpHistRefresh(); return; }
  lpHStopPlay();
  // read again the run that is already shown: keep the replay time and the selected bot
  const keep = (slot === "a" && lpHist.a && lpHist.a.key === key && lpHist.times.length) ? { t: lpHist.times[lpHist.frame], sel: lpState.selected, why: lpHist.why.bot } : null;
  try{
    await lpHLoadAnchors();
    const run = await lpHLoadRun(dir, msg => { if (token === lpHist.tokens[slot]) lpHSetStatus("Run " + name + ": " + msg, false); }, lpHReplayRows());
    if (token !== lpHist.tokens[slot]) return;
    if (!run){
      lpHist[slot] = null; lpHist.info[slot] = "";
      lpHist.error = "No samples in " + (key === "current" ? "the current run" : key) + " (run " + name + "). Is AnalysisExport = True in module.ini, and has the server run for a sample interval?";
      lpHSetStatus(lpHist.error, true);
    } else {
      run.key = key; run.loadedAt = Date.now();
      lpHist[slot] = run;
      lpHist.info[slot] = lpHInfoText(run);
      lpHSetStatus(lpHStatusText(), false);
    }
  }catch(err){
    if (token !== lpHist.tokens[slot]) return;
    lpHist[slot] = null; lpHist.info[slot] = "";
    lpHist.error = "Run " + name + " could not be read (" + ((err && err.message) || err) + ").";
    lpHSetStatus(lpHist.error, true);
  }
  lpHist.compare = null;
  if (slot === "a") lpHSetupReplay(keep);
  lpHistRefresh();
}
// The status line names each run's counts: "Run A: ..." and, when a second run is picked, "Run B: ...".
function lpHStatusText(){
  return (lpHist.info.a ? "Run A: " + lpHist.info.a : "") + (lpHist.info.b ? " Run B: " + lpHist.info.b : "");
}
function lpHInfoText(run){
  let t = run.bots.size.toLocaleString() + " bots, " + run.rows.toLocaleString() + " sample rows";
  if (run.strideCapped) t += " (the replay hit its thinning limit and no longer thins further: it holds more rows than the budget)";
  if (run.thin > 1) t += " (the replay keeps about 1 in " + run.thin + " of the " + run.totalRows.toLocaleString() + " rows, plus changes of activity, zone or phase; the rates use every row; Replay detail keeps more)";
  t += ", " + run.decisionsTotal.toLocaleString() + " decisions, " + run.economy.length.toLocaleString() + " economy snapshots.";
  if (!run.hasX) t += " This run has no x/y columns: bots are placed at their zone or town" + (lpHist.anchors ? "." : " (the zone catalog was not found, so most have no position).");
  return t;
}
// A run was loaded as A: set up the time slider and the filters, and frame the bots.
function lpHSetupReplay(keep){
  const run = lpHist.a;
  lpHist.times = run ? lpHFrameTimes(run) : [];
  lpHist.frames = lpHist.times.length;
  lpHist.frame = 0;
  if (keep){ while (lpHist.frame < lpHist.frames - 1 && lpHist.times[lpHist.frame + 1] <= keep.t) lpHist.frame++; }
  lpHist.optionBots = run ? Array.from(run.bots.values()).map(rows => ({ race: null, classId: rows[rows.length - 1].cls })) : [];
  lpHist.why.focusT = null; lpHist.why.shown = 200;
  if (keep){
    lpHist.why.bot = (run && run.why.bots[keep.why]) ? keep.why : "";
    if (!(run && keep.sel !== null && run.bots.has(Number(keep.sel)))) lpState.selected = null;
  } else { lpHist.why.bot = ""; lpState.selected = null; lpState.cluster = null; }
  const slider = lpHEl("lpHSlider");
  if (slider){ slider.max = String(Math.max(0, lpHist.frames - 1)); slider.value = "0"; }
  const bar = document.querySelector("#lpHRoot [data-lp-filters]");
  if (bar) bar.innerHTML = ""; // lpRenderFilters draws it again from the new run's classes
  lpHistShowFrame();
  if (!keep && lpHist.frameBots.length){ lpMapFitBots(); lpMapDraw(); }
}
function lpHistRefresh(){
  lpHFillRunSelects();
  lpHistApply();
}
// Show what the sub-view needs and hide the rest, then draw it.
function lpHistApply(){
  const replay = lpHist.sub === "replay";
  document.querySelectorAll("#lpHSub button").forEach(b => b.classList.toggle("active", b.dataset.lpHsub === lpHist.sub));
  const el = lpHEl("lpHReplay"), body = lpHEl("lpHistory"), time = lpHEl("lpHTime"), filters = document.querySelector("#lpHRoot [data-lp-filters]");
  if (el) el.hidden = !replay;
  if (time) time.hidden = !replay;
  if (filters) filters.hidden = !replay;
  if (body) body.hidden = replay;
  if (replay){ lpFitHeight(); lpHistShowFrame(); } else lpHistRenderSub();
}
function lpHSetSub(sub){
  lpHist.sub = sub;
  lpHStopPlay();
  lpHistApply();
}
function lpHistShowFrame(){
  const run = lpHist.a;
  const clock = lpHEl("lpHClock"), slider = lpHEl("lpHSlider");
  if (!run || !lpHist.times.length){
    lpHist.frameBots = [];
    if (clock) clock.textContent = "";
  } else {
    lpHist.frame = Math.max(0, Math.min(lpHist.frames - 1, lpHist.frame));
    const t = lpHist.times[lpHist.frame];
    lpHist.frameBots = lpHBotsAt(run, t, lpHist.anchors);
    if (clock) clock.textContent = lpHSimLabel(t) + " sim, UTC  (step " + (lpHist.frame + 1) + " of " + lpHist.frames + ")";
    if (slider) slider.value = String(lpHist.frame);
  }
  if (lpHActive()) lpRenderView();
}
// What lpRenderView draws for this page after the header and filters: the replay's map and side panel.
function lpHistRenderView(){
  if (lpHist.sub !== "replay") return;
  const rc = lpHEl("lpRosterCount");
  if (rc) rc.textContent = lpState.cluster ? String(lpState.cluster.length) : String(lpFiltered().length);
  lpMapDraw();
  lpRenderSide();
}
function lpHTogglePlay(){ if (lpHist.playing) lpHStopPlay(); else lpHStartPlay(); }
function lpHStartPlay(){
  if (!lpHist.frames) return;
  lpHist.playing = true;
  const btn = lpHEl("lpHPlay"); if (btn) btn.textContent = "Pause";
  lpHist.timer = setInterval(() => {
    if (!lpHActive()){ lpHStopPlay(); return; }
    const step = Number((lpHEl("lpHSpeed") || {}).value) || 4;
    lpHist.frame += step;
    if (lpHist.frame >= lpHist.frames) lpHist.frame = 0;
    lpHistShowFrame();
  }, 120);
}
function lpHStopPlay(){
  lpHist.playing = false;
  if (lpHist.timer){ clearInterval(lpHist.timer); lpHist.timer = null; }
  const btn = lpHEl("lpHPlay"); if (btn) btn.textContent = "Play";
}
// A decision's "on map" button: replay at that moment with the bot selected.
function lpHShowOnMap(t, name){
  const run = lpHist.a;
  if (!run) return;
  let k = 0;
  while (k < lpHist.frames - 1 && lpHist.times[k + 1] <= t) k++;
  lpHist.frame = k;
  lpState.selected = run.nameToId.get(name) || null;
  lpState.side = "bot";
  lpHSetSub("replay");
}
// The bot panel's "Why" button: that bot's decisions, around the replay's current time.
function lpHistOpenWhy(name){
  lpHist.why.bot = name;
  lpHist.why.shown = 200;
  lpHist.why.focusT = lpHist.times[lpHist.frame];
  lpHSetSub("why");
}
// The bot panel's extras while History is shown: its latest decisions up to the frame time.
function lpHistDecorate(b){
  if (!lpHist.a || b.decisions) return;
  const list = (lpHist.a.why.bots[b.name] || []).filter(d => d[0] <= lpHist.times[lpHist.frame]).slice(-20).reverse();
  b.decisions = list.map(d => ({ t: d[0], sim: d[1], m: d[5] + (d[7] && d[7].goal ? "  [chosen: " + d[7].goal + "]" : "") }));
}
// The selected bot's path over the last 60 steps, drawn over the monitor's map.
function lpHistDrawTrail(ctx){
  if (!lpHActive() || !lpHist.trail || lpHist.sub !== "replay" || !lpHist.a || lpState.selected == null) return;
  const rows = lpHist.a.bots.get(Number(lpState.selected));
  if (!rows) return;
  ctx.beginPath();
  let pen = false;
  for (let f = Math.max(0, lpHist.frame - 60); f <= lpHist.frame; f++){
    const i = lpHRowAt(rows, lpHist.times[f]);
    const pos = i < 0 ? null : lpHPosition(rows[i], lpHist.anchors);
    if (!pos){ pen = false; continue; }
    const [sx, sy] = lpW2S(pos.x, pos.y);
    if (pen) ctx.lineTo(sx, sy); else ctx.moveTo(sx, sy);
    pen = true;
  }
  ctx.lineWidth = 2; ctx.strokeStyle = "#ffffff"; ctx.stroke();
}

// ---------------------------------------------------------------- sub-views other than the replay
function lpHEmptyHtml(title, text){
  return '<div class="lp-empty lp-empty-big"><div class="lp-empty-glyph">&#8987;</div><strong>' + escapeHtml(title) + '</strong>' + escapeHtml(text) + '</div>';
}
function lpHistRenderSub(){
  const el = lpHEl("lpHistory");
  if (!el || el.hidden) return;
  if (!lpHist.a){
    el.innerHTML = lpHEmptyHtml("No run loaded", lpHist.error || lpHist.runsNote || (lpHist.loading || "Pick a run above. The run files sit next to the snapshot when AnalysisExport = True."));
    return;
  }
  if (lpHist.sub === "why") lpHRenderWhy();
  else if (lpHist.sub === "parity") lpHRenderParity();
  else lpHRenderCompare();
}
// ---- sortable table ----
function lpHFmt(v, d){
  if (v === null || v === undefined || Number.isNaN(v)) return "-";
  const a = Math.abs(v);
  return a >= 100 ? Math.round(v).toLocaleString() : v.toFixed(d === undefined ? 2 : d).replace(/^-(0\.?0*)$/, "$1");
}
// cols: {h, f(row) -> text, s(row) -> sort value, n: right aligned, c(row) -> class, t: title}
function lpHMkTable(host, cols, rows, opts){
  opts = opts || {};
  const st = { sort: opts.sort === undefined ? -1 : opts.sort, asc: true, filter: "" };
  const max = opts.max || 1000;
  host.innerHTML = "";
  if (opts.filter){
    const f = document.createElement("input");
    f.type = "search"; f.placeholder = "Filter by name"; f.className = "lp-hfilter";
    f.oninput = () => { st.filter = f.value.toLowerCase(); draw(); };
    host.appendChild(f);
  }
  const box = document.createElement("div");
  box.className = "lp-mk-scroll";
  host.appendChild(box);
  function draw(){
    let rs = rows.filter(r => !st.filter || String(r.name).toLowerCase().indexOf(st.filter) >= 0);
    if (st.sort >= 0){
      const c = cols[st.sort];
      const val = r => c.s ? c.s(r) : c.f(r);
      rs = rs.slice().sort((a, b) => { const x = val(a), y = val(b); if (x === null || x === undefined) return 1; if (y === null || y === undefined) return -1; return (x < y ? -1 : x > y ? 1 : 0) * (st.asc ? 1 : -1); });
    }
    let h = '<table class="lp-mk-table"><thead><tr>' + cols.map((c, i) => '<th data-i="' + i + '" class="lp-hsortable' + (c.n ? " n" : "") + '" title="' + escapeHtml(c.t || "") + '">' + escapeHtml(c.h) + (i === st.sort ? (st.asc ? " &#9650;" : " &#9660;") : "") + '</th>').join("") + '</tr></thead><tbody>';
    h += rs.slice(0, max).map(r => '<tr class="' + (opts.dim && opts.dim(r) ? "lp-hdim" : "") + '">' + cols.map(c => '<td class="' + (c.n ? "n " : "") + (c.c ? c.c(r) : "") + '">' + escapeHtml(String(c.f(r))) + '</td>').join("") + '</tr>').join("");
    box.innerHTML = h + '</tbody></table>' + (rs.length > max ? '<p class="lp-muted">First ' + max + ' of ' + rs.length + ' rows; use the filter.</p>' : "");
    box.querySelectorAll("th").forEach(th => { th.onclick = () => { const i = Number(th.dataset.i); if (st.sort === i) st.asc = !st.asc; else { st.sort = i; st.asc = true; } draw(); }; });
  }
  draw();
}
// ---- Why ----
function lpHRenderWhy(){
  const el = lpHEl("lpHistory"), why = lpHist.a.why;
  const names = Object.keys(why.bots).sort();
  el.innerHTML =
    '<div class="lp-hrow"><input id="lpHWhyBot" list="lpHBotList" placeholder="Bot name" autocomplete="off" value="' + escapeHtml(lpHist.why.bot) + '">' +
      '<datalist id="lpHBotList">' + names.map(n => '<option value="' + escapeHtml(n) + '">').join("") + '</datalist>' +
      '<label><input type="checkbox" id="lpHWhyOpts"' + (lpHist.why.only ? " checked" : "") + '> only decisions that show their options</label>' +
      '<input id="lpHWhyFind" type="search" placeholder="Filter text" value="' + escapeHtml(lpHist.why.find) + '"></div>' +
    '<p id="lpHWhyNote" class="lp-muted"></p><div id="lpHWhyList"></div>';
  lpHRenderWhyList();
}
function lpHRenderWhyList(){
  const note = lpHEl("lpHWhyNote"), host = lpHEl("lpHWhyList");
  if (!note || !host || !lpHist.a) return;
  const why = lpHist.a.why, w = lpHist.why;
  const name = w.bot;
  const list = why.bots[name] || [];
  const rows = list.filter(d => (!w.only || (d[6] && d[6].length)) && (!w.find || (d[5] + " " + d[3] + " " + d[4]).toLowerCase().indexOf(w.find) >= 0));
  let text = name ? (list.length ? escapeHtml(name) + ": " + rows.length + " of " + list.length + " decisions shown" : "No decisions kept for " + escapeHtml(name) + ".") : "Pick a bot (or open one from the Replay's bot panel).";
  if (name && why.thinned > 0) text += ' <span class="lp-hwarn">(this view keeps about ' + (why.total - why.thinned).toLocaleString() + ' of the run\'s ' + why.total.toLocaleString() + ' decisions; busy bots are thinned evenly)</span>';
  if (name && !why.hasConsidered) text += '. <span class="lp-hwarn">This run has no options per decision (older export): only the decision text is shown.</span>';
  note.innerHTML = text;
  let start = 0;
  if (w.focusT !== null){ const k = rows.findIndex(d => d[0] >= w.focusT); start = Math.max(0, (k < 0 ? rows.length : k) - Math.floor(w.shown / 2)); }
  const part = rows.slice(start, start + w.shown);
  host.innerHTML = (start > 0 ? '<p class="lp-muted">Earlier decisions are hidden.</p>' : "") + part.map(d => {
    const chosen = d[7] && d[7].goal;
    let h = '<div class="lp-hdec"><b>' + escapeHtml(d[1]) + '</b> &nbsp; L' + escapeHtml(String(d[2] === undefined ? "" : d[2])) + ' ' + escapeHtml(d[3]) + (d[4] ? ' @ ' + escapeHtml(d[4]) : "") +
      ' &nbsp; <button class="btn btn-ghost lp-btn" data-lp-honmap="' + escapeHtml(String(d[0])) + '" data-lp-hname="' + escapeHtml(name) + '">On map</button><div>' + escapeHtml(d[5]) + '</div>';
    if (chosen) h += '<div class="lp-mk-good">chosen: ' + escapeHtml(String(chosen)) + '</div>';
    if (d[6] && d[6].length){
      h += '<table class="lp-mk-table"><thead><tr><th>Goal</th><th class="n">Priority</th><th>Reason</th><th>Blocker</th></tr></thead><tbody>' + d[6].map(c =>
        '<tr class="' + (c.goal === chosen ? "lp-hchosen" : "") + '"><td>' + escapeHtml(c.goal) + '</td><td class="n">' + escapeHtml(String(c.priority === null || c.priority === undefined ? "" : c.priority)) + '</td><td>' + escapeHtml(String(c.reason === null || c.reason === undefined ? "" : c.reason)) +
        '</td><td class="' + (c.blocker ? "lp-mk-bad" : "") + '">' + escapeHtml(String(c.blocker === null || c.blocker === undefined ? "" : c.blocker)) + '</td></tr>').join("") + '</tbody></table>';
    }
    return h + '</div>';
  }).join("") + (start + w.shown < rows.length ? '<p><button id="lpHWhyMore" class="btn btn-ghost lp-btn">Show ' + Math.min(200, rows.length - start - w.shown) + ' more</button></p>' : "");
}
// ---- Hot vs cold ----
function lpHRenderParity(){
  const el = lpHEl("lpHistory"), run = lpHist.a;
  if (!run.parity) run.parity = lpHParity(run);
  const P = run.parity;
  el.innerHTML = (run.rates && run.rates.none ? '<p class="lp-hwarn">No bot has two samples in this run, so there are no rates to measure.</p>' : '') +
    '<p class="lp-muted">' + (P.hasPhase ? "" : '<span class="lp-hwarn">These samples have no phase column, so every bot counts as cold and there is nothing to compare.</span> ') +
      'Rates are per hunting sim-hour, from counter changes between samples of one bot in one zone. Hot = live character, cold = the model. Rule: ' + escapeHtml(P.rule) + '; those rows are greyed and flagged.</p>' +
    '<div class="lp-section"><h4>Per zone and 5-level band</h4><div id="lpHParZone"></div></div>' +
    '<div class="lp-section"><h4>Per bot (bots with both hot and cold hunting time)</h4><div id="lpHParBot"></div></div>';
  const ratio = r => (r.hot[0] !== null && r.cold[0]) ? r.hot[0] / r.cold[0] : null;
  const cols = g => [{ h: g, f: r => r.name }, { h: g === "zone" ? "levels" : "class", f: r => r.group }]
    .concat(LP_H_METRICS.reduce((acc, m, k) => acc.concat([{ h: "hot " + m, n: 1, f: r => lpHFmt(r.hot[k]), s: r => r.hot[k] }, { h: "cold " + m, n: 1, f: r => lpHFmt(r.cold[k]), s: r => r.cold[k] }]), []))
    .concat([{ h: "kill rate ratio (hot / cold)", n: 1, f: r => lpHFmt(ratio(r)), s: ratio }, { h: "bot-hours hot / cold", n: 1, f: r => r.hours.join(" / "), s: r => Math.min(r.hours[0], r.hours[1]) },
      { h: "kills (hot / cold)", n: 1, f: r => r.kills.join(" / ") }, { h: "deaths (hot / cold)", n: 1, f: r => r.deaths.join(" / ") },
      { h: "bots hot / cold", n: 1, f: r => r.bots[0] === null ? "-" : r.bots.join(" / ") }, { h: "sample", f: r => r.flag ? "too small: " + r.flag : "ok", c: r => r.flag ? "lp-hwarn" : "lp-mk-good" }]);
  if (!P.perZone.length) lpHEl("lpHParZone").innerHTML = '<p class="lp-muted">No zone and level band has both hot and cold hunting time yet. Hot time comes from live characters (a player near, or bots kept live).</p>';
  else lpHMkTable(lpHEl("lpHParZone"), cols("zone"), P.perZone, { dim: r => r.flag, filter: true });
  if (!P.perBot.length) lpHEl("lpHParBot").innerHTML = '<p class="lp-muted">No bot has both hot and cold hunting time.</p>';
  else {
    lpHMkTable(lpHEl("lpHParBot"), cols("bot"), P.perBot, { dim: r => r.flag, filter: true });
    if (P.botsWithBoth > P.perBot.length) lpHEl("lpHParBot").insertAdjacentHTML("beforeend", '<p class="lp-muted">' + P.perBot.length + " of " + P.botsWithBoth + " bots shown (the ones with most data first).</p>");
  }
}
// ---- Compare ----
async function lpHRenderCompare(){
  const el = lpHEl("lpHistory");
  const a = lpHist.a, b = lpHist.b;
  if (!b){
    el.innerHTML = lpHEmptyHtml("Pick a second run", "Choose a run in Compare with (top of the page). The run on the left is A and the one you pick is B; both come from the same game folder.");
    return;
  }
  let cmp = lpHist.compare;
  if (!cmp || cmp.a !== a || cmp.b !== b){
    el.innerHTML = lpHEmptyHtml("Comparing...", "Resampling the runs for the 95% intervals.");
    await new Promise(r => setTimeout(r, 20)); // let the message show before the computation
    cmp = lpHist.compare = { a, b, result: lpHCompare(a, b, LP_H_BOOT, LP_H_BLOCKS, LP_H_MAX_COMPARE_BOTS) };
    if (lpHist.sub !== "compare" || lpHist.a !== a || lpHist.b !== b) return;
  }
  const C = cmp.result;
  const noRates = ((a.rates && a.rates.none) || (b.rates && b.rates.none)) ? '<p class="lp-hwarn">No bot has two samples in one of the runs, so there are no rates to measure there.</p>' : '';
  const metric = (document.querySelector('input[name="lpHMetric"]:checked') || { value: "0" }).value;
  const k = Number(metric) || 0;
  el.innerHTML = noRates +
    '<p class="lp-muted">A = ' + escapeHtml(a.key === "current" ? "the current run" : a.key) + ', B = ' + escapeHtml(b.key === "current" ? "the current run" : b.key) + '. ' + C.shared + ' bots are in both runs (matched by name); ' + C.onlyA + ' only in A, ' + C.onlyB +
      ' only in B. Rates are per hunting sim-hour. The difference is A minus B with a 95% bootstrap interval (' + C.draws + ' draws; per bot the resampling units are the ' + C.blocks + ' equal time windows of the run, a span counted in the window it ends in; per class they are the bots). ' +
      'If the interval contains 0 the row says "not distinguishable from noise". Per-bot intervals show timing noise within the runs only; a bot in two runs can differ for reasons the intervals do not capture.</p>' +
    '<div class="lp-hrow">' + LP_H_METRICS.map((m, i) => '<label><input type="radio" name="lpHMetric" value="' + i + '"' + (i === k ? " checked" : "") + '> ' + escapeHtml(m) + '</label>').join(" ") + '</div>' +
    '<div class="lp-section"><h4>Per class</h4><div id="lpHCmpClass"></div></div><div class="lp-section"><h4>Per bot</h4><div id="lpHCmpBot"></div></div>';
  const verdict = r => { if (!r.m) return r.note; const m = r.m[k]; if (m[2] === null) return "no rate (no hunting time)"; return (m[3] <= 0 && m[4] >= 0) ? "not distinguishable from noise" : (m[2] > 0 ? "A higher" : "B higher"); };
  const cols = g => [{ h: g, f: r => r.name }, { h: g === "class" ? "bots A / B" : "class", f: r => r.group }, { h: "hours A / B", n: 1, f: r => r.hours.join(" / "), s: r => Math.min(r.hours[0], r.hours[1]) },
    { h: "A", n: 1, f: r => r.m ? lpHFmt(r.m[k][0]) : "-", s: r => r.m ? r.m[k][0] : null }, { h: "B", n: 1, f: r => r.m ? lpHFmt(r.m[k][1]) : "-", s: r => r.m ? r.m[k][1] : null },
    { h: "A - B", n: 1, f: r => (r.m && r.m[k][2] !== null) ? lpHFmt(r.m[k][2]) : "-", s: r => r.m ? r.m[k][2] : null },
    { h: "95% interval", n: 1, f: r => (r.m && r.m[k][3] !== null) ? lpHFmt(r.m[k][3]) + " to " + lpHFmt(r.m[k][4]) : "-" },
    { h: "verdict", f: verdict, c: r => { const v = verdict(r); return (v === "A higher" || v === "B higher") ? "lp-mk-bad" : "lp-hmuted"; }, t: "red = a real difference" }];
  lpHMkTable(lpHEl("lpHCmpClass"), cols("class"), C.classes, { filter: true });
  lpHMkTable(lpHEl("lpHCmpBot"), cols("bot"), C.bots, { filter: true });
  if (C.shownBots < C.shared) lpHEl("lpHCmpBot").insertAdjacentHTML("beforeend", '<p class="lp-muted">' + C.shownBots + " of " + C.shared + " shared bots shown (most hunting time first).</p>");
}

// ---------------------------------------------------------------- economy history inside the Market view
// Loads (or reuses) the economy snapshots of the run picked in History (the current run by default) and redraws the Market view.
async function lpHEnsureEconomy(force){
  const key = lpHist.eKey || "current"; // the Market page picks its own run, apart from History's Run A
  if (!force && lpHist.econ && lpHist.econ.key === key) return;
  const token = lpHist.econ = { key, state: "loading", data: null };
  lpHRedrawMarket();
  try{
    await lpHEnsureRuns();
    let snaps;
    if (lpHist.a && lpHist.a.key === key && !force) snaps = lpHist.a.economy;
    else {
      const dir = lpHRunDir(key);
      snaps = dir ? await lpHLoadEconomy(dir) : [];
    }
    if (lpHist.econ !== token) return;
    const data = lpHEconomy(snaps);
    token.state = data && data.charts.length ? "ready" : "none";
    token.data = data;
  }catch(err){
    if (lpHist.econ !== token) return;
    token.state = "error";
  }
  lpHRedrawMarket();
}
// Draw the Market page again (when it is the open page) after the economy file was read.
function lpHRedrawMarket(){
  if (state.activeTab !== "__lp_market") return;
  const body = document.querySelector('.panel[data-panel="__lp_market"] [data-lp-body]');
  if (body) lpRenderMarket(body);
}
// The economy file grows while the server runs: forget what was read so the next visit to the Market page reads it again.
function lpHEconomyStale(){ lpHist.econ = null; }
// The Market page shows the economy history block when it has market data, or the economy file has data, or a run was picked in it.
function lpHEconShown(hasMarket){
  const e = lpHist.econ;
  return !!hasMarket || (e && (e.state === "ready" || e.state === "error")) || lpHist.runs.length > 0 || (lpHist.eKey || "current") !== "current";
}
function lpHEconHtml(){
  const e = lpHist.econ;
  let h = '<div class="lp-section"><h4>Economy history</h4><div class="lp-mk-head"><label class="lp-hlabel">Run <select id="lpMkRun">' + lpHRunOptionsHtml(lpHist.eKey || "current", "") + '</select></label>' +
    '<button id="lpMkRunReload" class="btn btn-ghost lp-btn">Reload</button></div>';
  if (!e || e.state === "loading") h += '<p class="lp-muted">Reading the economy file...</p>';
  else if (e.state === "error") h += '<p class="lp-muted">The economy file could not be read.</p>';
  else if (e.state === "none") h += '<p class="lp-muted">No economy data in this run: there is no LivingPopulation-economy.jsonl (a run from before the economy export, or the analysis export is off), or its fields were all empty.</p>';
  else {
    const E = e.data;
    lpHist.charts = E;
    h += '<p class="lp-muted">' + E.snapshots + ' snapshots over sim time (hours since the first). Move the mouse over a chart for the values; a gap is a snapshot where the field was empty.</p>' + E.charts.map((ch, ci) => lpHChartHtml(E, ch, ci)).join("");
  }
  return h + '</div>';
}
const LP_H_CW = 900, LP_H_CH = 280, LP_H_CL = 90, LP_H_CB = 30, LP_H_CT = 12, LP_H_CR = 30;
function lpHChartScale(E, ch){
  let xmax = 0;
  E.x.forEach(x => { if (x > xmax) xmax = x; });
  xmax = xmax || 1;
  let ymin = Infinity, ymax = -Infinity;
  ch.series.forEach(s => s.values.forEach(v => { if (v !== null){ ymin = Math.min(ymin, v); ymax = Math.max(ymax, v); } }));
  if (ymin > 0 && ymin < ymax * 0.5) ymin = 0;
  if (ymax <= ymin) ymax = ymin + 1;
  return { xmax, ymin, ymax, sx: x => LP_H_CL + (LP_H_CW - LP_H_CL - LP_H_CR) * x / xmax, sy: y => LP_H_CT + (LP_H_CH - LP_H_CT - LP_H_CB) * (1 - (y - ymin) / (ymax - ymin)) };
}
function lpHChartHtml(E, ch, ci){
  const sc = lpHChartScale(E, ch);
  let svg = '<svg class="lp-hsvg" data-lp-hchart="' + ci + '" viewBox="0 0 ' + LP_H_CW + ' ' + LP_H_CH + '">';
  for (let i = 0; i <= 4; i++){
    const y = sc.ymin + (sc.ymax - sc.ymin) * i / 4;
    svg += '<line class="lp-hgrid" x1="' + LP_H_CL + '" x2="' + (LP_H_CW - LP_H_CR) + '" y1="' + sc.sy(y).toFixed(1) + '" y2="' + sc.sy(y).toFixed(1) + '"/><text class="lp-htick" x="' + (LP_H_CL - 6) + '" y="' + (sc.sy(y) + 4).toFixed(1) + '" text-anchor="end">' + escapeHtml(lpHFmt(y, 1)) + '</text>';
    svg += '<text class="lp-htick" x="' + sc.sx(sc.xmax * i / 4).toFixed(1) + '" y="' + (LP_H_CH - 8) + '" text-anchor="middle">' + (sc.xmax * i / 4).toFixed(1) + 'h</text>';
  }
  ch.series.forEach((s, si) => {
    const color = LP_H_PAL[si % LP_H_PAL.length];
    let seg = [];
    const flush = () => {
      if (seg.length > 1) svg += '<polyline fill="none" stroke="' + color + '" stroke-width="2" points="' + seg.join(" ") + '"/>';
      else if (seg.length === 1){ const p = seg[0].split(","); svg += '<circle cx="' + p[0] + '" cy="' + p[1] + '" r="2" fill="' + color + '"/>'; }
      seg = [];
    };
    s.values.forEach((v, i) => { if (v === null) flush(); else seg.push(sc.sx(E.x[i]).toFixed(1) + "," + sc.sy(v).toFixed(1)); });
    flush();
  });
  svg += '<line class="lp-hgrid lp-hcursor" id="lpHCx' + ci + '" y1="' + LP_H_CT + '" y2="' + (LP_H_CH - LP_H_CB) + '" x1="0" x2="0" stroke-dasharray="3"/></svg>';
  return '<figure class="lp-hfig"><figcaption>' + escapeHtml(ch.title) + '</figcaption>' + svg +
    '<div class="lp-hlegend">' + ch.series.map((s, si) => '<span><i style="background:' + LP_H_PAL[si % LP_H_PAL.length] + '"></i>' + escapeHtml(s.name) + '</span>').join("") + '</div><div class="lp-hreadout" id="lpHRo' + ci + '">&nbsp;</div></figure>';
}
function lpHChartHover(ev){
  const svg = ev.target.closest && ev.target.closest("svg[data-lp-hchart]");
  const E = lpHist.charts;
  if (!svg || !E) return;
  const ci = Number(svg.dataset.lpHchart), ch = E.charts[ci];
  if (!ch) return;
  const sc = lpHChartScale(E, ch);
  const r = svg.getBoundingClientRect();
  const x = (ev.clientX - r.left) / Math.max(1, r.width) * LP_H_CW;
  let best = 0, bd = Infinity;
  E.x.forEach((v, i) => { const d = Math.abs(sc.sx(v) - x); if (d < bd){ bd = d; best = i; } });
  const line = lpHEl("lpHCx" + ci), ro = lpHEl("lpHRo" + ci);
  if (line){ line.setAttribute("x1", sc.sx(E.x[best])); line.setAttribute("x2", sc.sx(E.x[best])); }
  if (ro) ro.textContent = E.x[best].toFixed(2) + "h: " + ch.series.map(s => s.name + " " + lpHFmt(s.values[best])).join(" | ");
}
