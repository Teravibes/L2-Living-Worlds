/* ============================================================
 * PHANTOM PLAYSTYLES - visual editor for data/PhantomPlaystyles.xml
 *
 * The file decides how every recruited phantom fights, and DOCUMENT ORDER IS PRIORITY: the engine
 * casts the first listed entry whose conditions pass. That ordering is invisible in a text editor,
 * which is the main reason this panel exists.
 *
 * Saving is deliberately line-oriented rather than DOM-based: the file's header and per-lineage
 * rationale comments are most of its value, and an XMLSerializer round trip throws them away. Every
 * line keeps its ORIGINAL text and is only re-rendered when actually edited, so an untouched file
 * round-trips byte for byte (verified on load - see psRoundTripOk).
 * ============================================================ */

const PS_FILE = "PhantomPlaystyles.xml";
const ICON_SUBDIR = "skill icons"; // icons ship next to the datapack at game/data/skill icons
const PS_USES = ["OPENER","ROTATION","AOE","DEBUFF","CONTROL","PANIC","LIMIT","PULL","STANCE"];
const PS_ROLES = ["TANK","WARRIOR","ARCHER","DAGGER","MONK","SINGER","DANCER","NUKER"];

// Condition -> the numeric attribute it pairs with (null = the condition takes no parameter).
// The row editor is generated from this map, so an unpaired condition/parameter can't be written.
const PS_CONDS = {
  ALWAYS:null, TARGET_HP_BELOW:"hpBelow", TARGET_HP_ABOVE:"hpAbove", SELF_HP_BELOW:"selfHpBelow",
  MP_ABOVE:"mpAbove", MOBS_NEAR:"mobsAtLeast", MOBS_UNSPOILED:"mobsAtLeast", REAR:null, CHARGES:"chargesAtLeast",
  CHARGES_BELOW:"chargesBelow", DEBUFF_MISSING:null, SELF_ABNORMAL_FREE:null, NOT_SPOILED:null,
  DURABLE_TARGET:null, HEALER_READY:null, ONCE_PER_TARGET:null, UNDER_ATTACK:null, PVP:null, FOCUS_ON_ME:null, TARGET_FIGHTER:null, SHIELD:null,
  SELF_HP_ABOVE:"selfHpAbove", RANGE_MIN:"minRange", RANGE_MAX:"maxRange", ENEMIES_NEAR:"mobsAtLeast", SAFE_CONTROL_PACK:"mobsAtLeast",
  TARGET_CASTING:null, NOT_RAID:null, SELF_ROOTED:null, TARGET_HAS_CP:null, TARGET_SERVITOR:null, TARGET_BLUFFED:null, NOT_BEHIND:null,
  TARGET_BUFFED:null, DISPELLABLE_BUFF:null, PARTY_UNDER_ATTACK:null, TARGET_MAGE:null, SERVITOR_READY:null, TARGET_UNDEAD:null,
  FRENZY_OR_GUTS:null, NO_FRENZY_OR_GUTS:null, BISON_BONUS:null
};
// Which fights an entry is for (the skill's mode attribute; empty = both).
const PS_MODES = ["BOTH","PVE","PVP"];
const PS_COND_TEXT = {
  ALWAYS:"always", TARGET_HP_BELOW:"target below {v}% HP", TARGET_HP_ABOVE:"target above {v}% HP",
  SELF_HP_BELOW:"below {v}% own HP", MP_ABOVE:"above {v}% own MP", MOBS_NEAR:"{v}+ mobs near",
  MOBS_UNSPOILED:"{v}+ unspoiled mobs", REAR:"from behind", CHARGES:"{v}+ charges banked", CHARGES_BELOW:"under {v} charges",
  DEBUFF_MISSING:"its slot is free", SELF_ABNORMAL_FREE:"own slot is free", NOT_SPOILED:"target not spoiled",
  DURABLE_TARGET:"target is durable", HEALER_READY:"a healer is ready",
  ONCE_PER_TARGET:"once per target", UNDER_ATTACK:"while under attack",
  PVP:"against a player", FOCUS_ON_ME:"target has us selected", TARGET_FIGHTER:"target is a fighter class", SHIELD:"a shield is equipped",
  SELF_HP_ABOVE:"above {v}% own HP", RANGE_MIN:"at least {v} away", RANGE_MAX:"at most {v} away", ENEMIES_NEAR:"{v}+ enemies in the area",
  SAFE_CONTROL_PACK:"{v}+ enemies, no bystanders", TARGET_CASTING:"target is casting", NOT_RAID:"target is not a raid",
  SELF_ROOTED:"while rooted", TARGET_HAS_CP:"target has CP", TARGET_SERVITOR:"target is a servitor", TARGET_BLUFFED:"target is bluffed",
  NOT_BEHIND:"not from behind", TARGET_BUFFED:"target has a buff to cancel", DISPELLABLE_BUFF:"target has a buff this skill removes",
  PARTY_UNDER_ATTACK:"target attacks a party mate", TARGET_MAGE:"target is a mage class", SERVITOR_READY:"own servitor is out",
  TARGET_UNDEAD:"target is undead", FRENZY_OR_GUTS:"Frenzy or Guts is up", NO_FRENZY_OR_GUTS:"knows no Frenzy or Guts",
  BISON_BONUS:"Spirit of Bison at 60% HP or less"
};

// Skills the party manager casts with its own threat/survival/CC/support logic. Listing one here
// would have the playstyle engine fight the manager for it. Mirrors validate_playstyles.py.
const PS_MANAGER_OWNED = {
  110:"Ultimate Defense (manager survival logic)", 28:"Aggression (manager threat logic)",
  18:"Aura of Hate (manager threat logic)", 1069:"Sleep (manager nuker CC)",
  1201:"Dryad Root (manager nuker CC)", 1016:"Resurrection (manager support logic)"
};

// House attribute order, matching the hand-written file.
const PS_ATTR_ORDER = ["id","name","use","when","hpBelow","hpAbove","selfHpBelow","selfHpAbove","mpAbove",
  "mobsAtLeast","chargesAtLeast","chargesBelow","minRange","maxRange","minLevel","maxLevel","paceMs","attackAfterMs","mode"];
// Auto Attack window bounds (attackAfterMs), matching PhantomPlaystyleData and the XSD.
const PS_AA_MIN = 250, PS_AA_MAX = 10000, PS_AA_DEFAULT = 2000;
// Roles the engine never gives an Auto Attack window (casters would stand idle or walk into melee).
const PS_AA_CASTER_ROLES = new Set(["NUKER","SINGER","DANCER"]);

// Levels a recruited member realistically exists at (the validator's coverage gate).
const PS_COVERAGE_LEVELS = [20,30,40,52,62,76];

// Schema version of the cached datapack index. The cache key is a fingerprint of the DATAPACK, so a
// change to what we extract (or what a field means) would otherwise keep serving a stale shape from
// IndexedDB forever. BUMP THIS whenever psIndexSkills/psIndexTrees change their output.
const PS_INDEX_VERSION = 2;

// The engine never calls the playstyle picker for these - supportTick plays the class instead, so a
// playstyle written for one is dead data. Allowed, but labelled.
const PS_SUPPORT_CLASSES = new Set([15,16,97, 17,98, 29,30,105, 42,43,112, 51,115, 52,116]);
// No entry today (servitor control is a later phase), but one WOULD be used by the engine.
const PS_SUMMONER_CLASSES = new Set([14,96, 28,104, 41,111]);

const psState = {
  dataDir: null,      // FileSystemDirectoryHandle for game/data
  rememberedDir: null,// last-used data folder, restored from IndexedDB
  rememberedOk: false,// ...and its write permission survived the reload (so it can self-open)
  iconDir: null,      // optional folder of extracted client icons
  iconFiles: null,    // lowercased basename -> file handle, indexed once when the folder is chosen
  iconCache: {},      // "skill0056" -> object URL | null
  fileHandle: null,
  doc: null,          // parsed line model
  original: "",       // text as loaded, for dirty + round-trip checks
  idx: null,          // { skills:{}, trees:{} } datapack index
  learnCache: {},
  sel: 0,             // selected playstyle index
  level: 80,          // level scrubber
  openRow: -1,        // which row has its editor expanded
  safe: true,         // round-trip verified -> editing allowed
  built: false,
  loading: false
};

/* ---------- line model: parse ---------- */
const PS_OPEN_RE  = /^(\s*)<playstyle\b([^>]*)>\s*$/;
const PS_SKILL_RE = /^(\s*)<skill\b([\s\S]*?)\/>\s*$/;
const PS_CLOSE_RE = /^(\s*)<\/playstyle>\s*$/;

function psAttrs(s){
  const out = {};
  const re = /([A-Za-z_][\w.:-]*)\s*=\s*"([^"]*)"/g;
  let m; while ((m = re.exec(s))) out[m[1]] = m[2];
  return out;
}
function psEsc(v){ return String(v).replace(/&/g,"&amp;").replace(/</g,"&lt;").replace(/"/g,"&quot;"); }

// Pull the comment block sitting directly above a tag (no blank line between) off the pending raw
// lines, so it travels with the thing it documents when that thing is moved or deleted.
function psTakeLead(pending){
  let k = pending.length;
  while (k > 0 && pending[k-1].trim() !== "") k--;
  const run = pending.slice(k);
  if (run.length && run[0].trim().startsWith("<!--") && run[run.length-1].trim().endsWith("-->")){
    pending.length = k;
    return run;
  }
  return [];
}

function psParse(text){
  const eol = text.indexOf("\r\n") >= 0 ? "\r\n" : "\n";
  const raw = text.split(/\r?\n/);
  const doc = { eol, items: [] };
  const pending = [];
  const flush = () => { pending.forEach(t => doc.items.push({ t:"raw", text:t })); pending.length = 0; };
  let cur = null;

  for (const line of raw){
    let m;
    if (!cur && (m = PS_OPEN_RE.exec(line))){
      const lead = psTakeLead(pending);
      flush();
      cur = { t:"ps", lead, indent:m[1], openRaw:line, attrs:psAttrs(m[2]),
              edited:false, entries:[], trail:[], closeRaw:null };
      continue;
    }
    if (cur && (m = PS_SKILL_RE.exec(line))){
      const lead = psTakeLead(pending);
      cur.trail.push(...pending); pending.length = 0;
      cur.entries.push({ lead, indent:m[1], raw:line, attrs:psAttrs(m[2]), edited:false });
      continue;
    }
    if (cur && (m = PS_CLOSE_RE.exec(line))){
      cur.trail.push(...pending); pending.length = 0;
      cur.closeRaw = line;
      doc.items.push(cur);
      cur = null;
      continue;
    }
    pending.push(line);
  }
  if (cur){ cur.trail.push(...pending); pending.length = 0; doc.items.push(cur); } // unclosed - guard will fail
  flush();
  return doc;
}

/* ---------- line model: serialize ---------- */
function psSkillLine(indent, attrs){
  const parts = [];
  PS_ATTR_ORDER.forEach(k => {
    const v = attrs[k];
    if (v != null && String(v).trim() !== "") parts.push(k + '="' + psEsc(v) + '"');
  });
  Object.keys(attrs).forEach(k => {           // keep anything we don't know about
    if (PS_ATTR_ORDER.indexOf(k) < 0 && String(attrs[k]).trim() !== "") parts.push(k + '="' + psEsc(attrs[k]) + '"');
  });
  return indent + "<skill " + parts.join(" ") + " />";
}
function psOpenLine(indent, attrs){
  const parts = ['name="' + psEsc(attrs.name || "") + '"', 'classIds="' + psEsc(attrs.classIds || "") + '"'];
  if (attrs.role) parts.push('role="' + psEsc(attrs.role) + '"');
  return indent + "<playstyle " + parts.join(" ") + ">";
}
function psSerialize(doc){
  const out = [];
  doc.items.forEach(it => {
    if (it.t === "raw"){ out.push(it.text); return; }
    out.push(...it.lead);
    out.push(it.edited ? psOpenLine(it.indent, it.attrs) : it.openRaw);
    it.entries.forEach(e => { out.push(...e.lead); out.push(e.edited ? psSkillLine(e.indent, e.attrs) : e.raw); });
    out.push(...it.trail);
    out.push(it.closeRaw != null ? it.closeRaw : (it.indent + "</playstyle>"));
  });
  return out.join(doc.eol);
}
function psList(){ return psState.doc ? psState.doc.items.filter(i => i.t === "ps") : []; }
function psDirty(){ return psState.safe && !!psState.doc && psSerialize(psState.doc) !== psState.original; }

// The safety gate: if we can't reproduce the file we loaded, we must not be allowed to rewrite it.
function psRoundTripOk(){
  return psSerialize(psState.doc) === psState.original;
}

/* ============================================================
 * Datapack index (skills + skill trees), cached in IndexedDB
 * ============================================================ */
async function psGetDir(dir, ...path){
  let d = dir;
  for (const p of path) d = await d.getDirectoryHandle(p);
  return d;
}

// Accept game/data, game, or the pack root and walk down to the data folder.
async function psResolveDataDir(dir){
  const probe = async (d) => { try{ await d.getFileHandle(PS_FILE); return true; }catch(_){ return false; } };
  if (await probe(dir)) return dir;
  for (const hop of [["data"],["game","data"]]){
    try{
      const d = await psGetDir(dir, ...hop);
      if (await probe(d)) return d;
    }catch(_){}
  }
  return null;
}

function psText(el, tag){
  const n = el.querySelector(tag);
  return n ? n.textContent.trim() : null;
}
// Resolve "#tableName" against the skill's <table> children; returns [first, last].
function psTableRange(el, value){
  if (value == null) return null;
  if (value.charAt(0) !== "#") return [value, value];
  const t = Array.from(el.querySelectorAll("table")).find(x => x.getAttribute("name") === value);
  if (!t) return null;
  const parts = t.textContent.trim().split(/\s+/);
  return parts.length ? [parts[0], parts[parts.length-1]] : null;
}

async function psIndexSkills(dir, onProgress){
  const skills = {};
  const files = [];
  for await (const e of dir.values()) if (e.kind === "file" && e.name.toLowerCase().endsWith(".xml")) files.push(e);
  files.sort((a,b) => a.name.localeCompare(b.name));
  let n = 0;
  for (const entry of files){
    const text = await (await entry.getFile()).text();
    const dom = new DOMParser().parseFromString(text, "text/xml");
    for (const s of dom.querySelectorAll("skill")){
      const id = parseInt(s.getAttribute("id"), 10);
      if (!id) continue;
      // The first "<!-- Level 1: ... -->" child is a ready-made description.
      let desc = "";
      for (const c of s.childNodes){
        if (c.nodeType === 8){ desc = c.nodeValue.replace(/^\s*Level\s+\d+:\s*/i, "").trim(); break; }
      }
      const mp = psTableRange(s, psText(s, "mpConsume"));
      const kinds = Array.from(s.querySelectorAll("conditions using")).map(u => u.getAttribute("kind")).filter(Boolean);
      // A handful of skills (mastery lines) give a per-LEVEL icon via a "#icons" table rather than a
      // plain name, so the icon goes through the same table resolution as mpConsume. Take level 1's.
      const icon = psTableRange(s, psText(s, "icon"));
      skills[id] = {
        name: s.getAttribute("name") || "",
        icon: icon ? icon[0] : "",
        op:   psText(s, "operateType") || "",
        tgt:  psText(s, "targetType") || "",
        range: parseInt(psText(s, "castRange") || "0", 10) || 0,
        // affectRange is the AoE radius and is what the engine's MOBS_NEAR pack count uses. NOT
        // effectRange, which is just how far the skill stays effective and is set on single-target
        // skills too (Stun Attack is targetType ONE with effectRange 400).
        area:  parseInt(psText(s, "affectRange") || "0", 10) || 0,
        reuse: parseInt(psText(s, "reuseDelay") || "0", 10) || 0,
        mp: mp ? mp.join("-") : "",
        weapon: kinds.join("/"),
        desc
      };
    }
    if (onProgress) onProgress(++n, files.length, "skills");
  }
  return skills;
}

async function psIndexTrees(dir, onProgress){
  const trees = {};
  const files = [];
  const walk = async (d, prefix) => {
    for await (const e of d.values()){
      if (e.kind === "file" && e.name.toLowerCase().endsWith(".xml")) files.push({ entry:e, tier:prefix });
      else if (e.kind === "directory") await walk(e, e.name);
    }
  };
  await walk(dir, "");
  let n = 0;
  for (const f of files){
    const text = await (await f.entry.getFile()).text();
    const dom = new DOMParser().parseFromString(text, "text/xml");
    for (const t of dom.querySelectorAll("skillTree")){
      if ((t.getAttribute("type") || "") !== "classSkillTree") continue;
      const cid = parseInt(t.getAttribute("classId"), 10);
      if (isNaN(cid)) continue;
      const pAttr = t.getAttribute("parentClassId");
      const rec = trees[cid] || (trees[cid] = {
        name: f.entry.name.replace(/\.xml$/i, ""), tier: f.tier,
        parent: (pAttr == null || pAttr === "" || parseInt(pAttr,10) < 0) ? null : parseInt(pAttr,10),
        skills: {}
      });
      for (const s of t.querySelectorAll("skill")){
        const sid = parseInt(s.getAttribute("skillId"), 10);
        const lv = parseInt(s.getAttribute("getLevel"), 10);
        if (!sid || isNaN(lv)) continue;
        if (rec.skills[sid] == null || lv < rec.skills[sid]) rec.skills[sid] = lv;
      }
    }
    if (onProgress) onProgress(++n, files.length, "skill trees");
  }
  return trees;
}

// A cheap fingerprint (file count + total bytes + newest mtime) so the parse only reruns when the
// datapack actually changed. Metadata is fast; reading the ~7 MB of text is what we're avoiding.
async function psFingerprint(dataDir){
  let count = 0, bytes = 0, newest = 0;
  const visit = async (d) => {
    for await (const e of d.values()){
      if (e.kind === "file" && e.name.toLowerCase().endsWith(".xml")){
        const f = await e.getFile();
        count++; bytes += f.size; newest = Math.max(newest, f.lastModified || 0);
      } else if (e.kind === "directory") await visit(e);
    }
  };
  await visit(await psGetDir(dataDir, "stats", "skills"));
  await visit(await psGetDir(dataDir, "stats", "players", "skillTrees"));
  return "v" + PS_INDEX_VERSION + ":" + count + ":" + bytes + ":" + newest;
}

async function psBuildIndex(dataDir, onProgress){
  const fp = await psFingerprint(dataDir);
  const cached = await idbGet("datapack-index");
  if (cached && cached.fp === fp) return { skills:cached.skills, trees:cached.trees };
  const skills = await psIndexSkills(await psGetDir(dataDir, "stats", "skills"), onProgress);
  const trees  = await psIndexTrees(await psGetDir(dataDir, "stats", "players", "skillTrees"), onProgress);
  try{ await idbSet("datapack-index", { fp, skills, trees }); }catch(_){}
  return { skills, trees };
}

/* ---------- lineage helpers (derived from parentClassId, never hardcoded) ---------- */
function psChain(classId){
  const out = [];
  let c = classId, guard = 0;
  while (c != null && guard++ < 12 && psState.idx.trees[c]){ out.push(c); c = psState.idx.trees[c].parent; }
  return out;
}
function psDepth(classId){ return Math.max(0, psChain(classId).length - 1); }
// skillId -> earliest level this lineage can have learned it.
function psLearnLevels(classId){
  const hit = psState.learnCache[classId];
  if (hit) return hit;
  const out = {};
  psChain(classId).forEach(c => {
    const own = psState.idx.trees[c].skills;
    for (const sid in own) if (out[sid] == null || own[sid] < out[sid]) out[sid] = own[sid];
  });
  psState.learnCache[classId] = out;
  return out;
}
// Earliest level ANY of the playstyle's classes learns this skill (null = nobody does).
function psEarliest(ps, skillId){
  let best = null;
  psClassIds(ps).forEach(cid => {
    const lv = psLearnLevels(cid)[skillId];
    if (lv != null && (best == null || lv < best)) best = lv;
  });
  return best;
}
function psClassIds(ps){
  return String(ps.attrs.classIds || "").split(",").map(s => s.trim()).filter(s => s !== "")
    .map(s => parseInt(s,10)).filter(n => !isNaN(n));
}
function psClassName(cid){
  const t = psState.idx && psState.idx.trees[cid];
  if (!t) return "class " + cid;
  return t.name.replace(/([a-z'])([A-Z])/g, "$1 $2");
}
function psTierForLevel(lv){ return lv < 20 ? 0 : lv < 40 ? 1 : lv < 76 ? 2 : 3; }

/* ============================================================
 * Validation - the same rule set as research/validate_playstyles.py, shown inline
 * ============================================================ */
function psValidate(ps){
  const out = [];
  const add = (msg, bad, row) => out.push({ msg, bad:!!bad, row: row == null ? -1 : row });
  if (!psState.idx) return out;

  const role = (ps.attrs.role || "").trim().toUpperCase();
  if (role && PS_ROLES.indexOf(role) < 0) add("Unknown role '" + role + "'.", true);

  const ids = psClassIds(ps);
  if (!ids.length) add("No class ids - this playstyle can never be selected.", true);
  ids.forEach(cid => { if (!psState.idx.trees[cid]) add("Class id " + cid + " is not in the datapack.", true); });

  // Claim conflicts, resolved the way the engine actually resolves them: a role-specific entry wins,
  // otherwise the FIRST role-agnostic entry wins (PhantomPlaystyleData.getPlaystyle).
  const all = psList();
  const self = all.indexOf(ps);
  ids.forEach(cid => {
    for (let i = 0; i < self; i++){
      const other = all[i];
      const orole = (other.attrs.role || "").trim().toUpperCase();
      if (psClassIds(other).indexOf(cid) < 0) continue;
      if (orole === role){
        add("Class " + psClassName(cid) + " (" + (role || "any role") + ") is already claimed by '" +
            (other.attrs.name || "?") + "' - this entry is dead code.", true);
      }
    }
  });

  const support = ids.filter(c => PS_SUPPORT_CLASSES.has(c));
  if (support.length){
    add("The engine never uses a playstyle for " + support.map(psClassName).join(", ") +
        " - supportTick plays those classes (heals, buffs, cleanse, res). Anything written here is ignored.", false);
  }
  const summoner = ids.filter(c => PS_SUMMONER_CLASSES.has(c));
  if (summoner.length){
    add("Summoner lineage (" + summoner.map(psClassName).join(", ") +
        "): the engine WILL use this, but servitor control is not implemented - only the caster's own skills fire.", false);
  }

  // Per-entry checks.
  ps.entries.forEach((e, i) => {
    const id = parseInt(e.attrs.id, 10);
    const def = psState.idx.skills[id];
    const label = "Row " + (i+1) + " (" + (e.attrs.name || id) + "): ";
    if (PS_MANAGER_OWNED[id]) add(label + "skill " + id + " is manager-owned - " + PS_MANAGER_OWNED[id] + ". Never list it.", true, i);
    if (!def) add(label + "skill id " + id + " is not defined in the datapack.", true, i);
    else if (e.attrs.name && def.name && e.attrs.name !== def.name)
      add(label + "name doesn't match the datapack ('" + def.name + "').", false, i);
    if (def && ids.length && psEarliest(ps, id) == null)
      add(label + "no class in this lineage ever learns it.", true, i);
    if (PS_USES.indexOf(e.attrs.use) < 0) add(label + "unknown use '" + (e.attrs.use || "") + "'.", true, i);
    if (e.attrs.mode && PS_MODES.indexOf(String(e.attrs.mode).toUpperCase()) < 0) add(label + "unknown mode '" + e.attrs.mode + "' (BOTH, PVE or PVP).", true, i);
    (e.attrs.when || "ALWAYS").split(",").forEach(tok => {
      const t = tok.trim().toUpperCase();
      if (t && !(t in PS_CONDS)) add(label + "unknown condition '" + tok.trim() + "'.", true, i);
    });
    const lo = parseInt(e.attrs.minLevel || "1", 10), hi = parseInt(e.attrs.maxLevel || "100", 10);
    if (lo > hi) add(label + "minLevel " + lo + " is above maxLevel " + hi + " - it can never fire.", true, i);
    if (e.attrs.attackAfterMs != null){
      const aa = parseInt(e.attrs.attackAfterMs, 10);
      if ((e.attrs.use || "ROTATION") !== "ROTATION")
        add(label + "Auto Attack only works after a ROTATION skill - the server ignores it on " + e.attrs.use + ".", true, i);
      else if (!(aa >= PS_AA_MIN && aa <= PS_AA_MAX))
        add(label + "Auto Attack time must be " + (PS_AA_MIN/1000) + " to " + (PS_AA_MAX/1000) + " seconds.", true, i);
      else if (PS_AA_CASTER_ROLES.has(role))
        add(label + "Auto Attack is ignored for " + role + " playstyles - casters never get a weapon window.", false, i);
    }
  });

  // Coverage gate: at every level where a member IS one of these classes, something must be castable.
  // Otherwise parking empties AutoUse and the member fights with nothing (the engine's fail-safe
  // catches it at runtime, but the data is still wrong).
  ids.forEach(cid => {
    if (!psState.idx.trees[cid] || PS_SUPPORT_CLASSES.has(cid)) return;
    PS_COVERAGE_LEVELS.forEach(lv => {
      if (psDepth(cid) !== psTierForLevel(lv)) return;
      const learn = psLearnLevels(cid);
      const ok = ps.entries.some(e => {
        const id = parseInt(e.attrs.id, 10);
        const at = learn[id];
        const lo = parseInt(e.attrs.minLevel || "1", 10), hi = parseInt(e.attrs.maxLevel || "100", 10);
        return at != null && at <= lv && lv >= lo && lv <= hi;
      });
      if (!ok) add("Coverage: " + psClassName(cid) + " has nothing castable at level " + lv + ".", true);
    });
  });
  return out;
}

/* ============================================================
 * Panel
 * ============================================================ */
function psBuildPanel(){
  const sec = document.createElement("section");
  sec.className = "panel"; sec.dataset.panel = "__ps";
  sec.innerHTML = '<div class="panel-head"><h2>Phantom Playstyles</h2>' +
    '<p>Class tactics for party members, field hunters and Olympiad nobles. With the combat controller on, action types set tactical priority and ordinary attacks compete with the learned-skill baseline. ' +
    'Conditions and level limits still apply; row order breaks tactical ties. With the controller off, the first eligible row wins. <span class="muted">&middot; data/PhantomPlaystyles.xml</span></p></div>' +
    '<div id="psBody"></div>';
  return sec;
}

function psRender(){
  const body = document.getElementById("psBody");
  if (!body) return;
  if (psState.loading) return;                       // progress text owns the pane
  if (!psState.doc){
    // A remembered folder that kept its permission loads itself the first time the tab is opened.
    if (psState.rememberedOk && psState.rememberedDir){
      psState.rememberedOk = false;                  // one shot, so a failure falls back to the button
      psProgress("Reopening " + psState.rememberedDir.name + "...");
      psLoadData(psState.rememberedDir);
      return;
    }
    psRenderEmpty(body);
    return;
  }
  body.innerHTML = "";

  // toolbar
  const bar = document.createElement("div");
  bar.className = "ps-toolbar";
  bar.innerHTML = '<button class="btn btn-ghost btn-sm" onclick="psNewPlaystyle()">+ New playstyle</button>' +
    '<button class="btn btn-ghost btn-sm" onclick="psClonePlaystyle()">Clone selected</button>' +
    '<button class="btn btn-ghost btn-sm" onclick="psDeletePlaystyle()">Delete selected</button>' +
    '<span class="spacer"></span>' +
    '<button class="btn btn-ghost btn-sm" onclick="psSelfTest()">Self-test</button>';
  body.appendChild(bar);
  body.appendChild(psFallbackSwitch());

  if (!psState.safe){
    const n = document.createElement("div");
    n.className = "ps-note bad";
    n.innerHTML = "<div><b>Editing disabled for this file.</b> The panel could not reproduce it byte for byte, " +
      "which means saving could reformat parts you didn't touch. Nothing here will be written. " +
      "Run <code class=\"inl\">Self-test</code> for the first differing line.</div>";
    body.appendChild(n);
  }

  // level scrubber
  const scrub = document.createElement("div");
  scrub.className = "ps-scrub";
  scrub.innerHTML = '<label for="psLv">Preview at level</label>' +
    '<span class="lv" id="psLvOut">' + psState.level + '</span>' +
    '<input id="psLv" type="range" min="1" max="80" value="' + psState.level + '">' +
    '<span class="hint">Rows the member can\'t use at this level are dimmed.</span>';
  body.appendChild(scrub);
  const slider = scrub.querySelector("#psLv");
  slider.oninput = () => {
    psState.level = parseInt(slider.value, 10);
    document.getElementById("psLvOut").textContent = psState.level;
    psRenderRows();
  };

  const layout = document.createElement("div");
  layout.className = "ps-layout";
  layout.innerHTML = '<div class="ps-side" id="psSide"></div><div class="ps-main" id="psMain"></div>';
  body.appendChild(layout);
  psRenderSide();
  psRenderMain();
}

// The fallback switch is FakePlayers.ini PhantomSkillFallback, the same key as "Use unlisted attack skills" on the
// Phantoms page, so both places show the same value and it saves with the other settings through the save bar.
function psFallbackSwitch(){
  const box = document.createElement("div");
  box.className = "ps-scrub";
  const loaded = !!(state.files && state.files["FakePlayers.ini"]);
  const on = /^true$/i.test(getVal("FakePlayers.ini", "PhantomSkillFallback") || "True");
  const mode = (getVal("FakePlayers.ini", "PhantomSkillFallbackMode") || "MISSING_ONLY").toUpperCase();
  box.innerHTML = '<label style="white-space:nowrap"><input id="psFallbackOn" type="checkbox" style="width:auto"' +
    (loaded ? "" : " disabled") + (loaded && on ? " checked" : "") + '> Fill in missing skills (fallback)</label>' +
    '<span class="hint" id="psFallbackHint"></span>';
  const hint = box.querySelector("#psFallbackHint");
  const explain = (checked) => {
    if (!loaded){ hint.textContent = "Pick the server folder to change this."; return; }
    if (!checked){ hint.textContent = "Off: bots use only the skills listed here. A class with no playstyle uses the game's own auto skills."; return; }
    hint.textContent = (mode === "HYBRID")
      ? "On (hybrid): bots also use learned attack skills that are not listed here, to fill gaps between listed skills."
      : "On: a class with no playstyle here, or no attack skill in it that it can use at its level, still fights with its learned attack skills. Classes with a playstyle stick to their list.";
  };
  explain(loaded && on);
  const input = box.querySelector("#psFallbackOn");
  input.onchange = () => {
    setVal("FakePlayers.ini", "PhantomSkillFallback", input.checked ? "True" : "False");
    explain(input.checked);
    hint.textContent += " Save, then restart the server (or use //reload config) to apply.";
  };
  return box;
}

function psRenderEmpty(body){
  body.innerHTML = "";
  const box = document.createElement("div");
  box.className = "ps-empty";
  const remembered = psState.rememberedDir;
  box.innerHTML = '<h3>Open your <code class="inl">game/data</code> folder</h3>' +
    '<p>The playstyle editor reads <code class="inl">PhantomPlaystyles.xml</code> plus the skill and skill-tree ' +
    'data next to it, so it can show real skill names, costs and the level each class learns them at. ' +
    'If you opened your server\'s <code class="inl">game</code> folder, this loads automatically; otherwise pick <code class="inl">game/data</code> here.</p>' +
    (!FS_OK
      ? '<p class="ps-progress">This browser can\'t open folders directly - use Chrome, Edge or Brave for the playstyle editor.</p>'
      : (remembered
          ? '<button class="btn btn-primary" onclick="psReopenRemembered()">Reopen ' + escapeHtml(remembered.name) + '</button> ' +
            '<button class="btn btn-ghost" onclick="psPickDataFolder()">Pick a different folder</button>'
          : '<button class="btn btn-primary" onclick="psPickDataFolder()">Open data folder</button>'));
  body.appendChild(box);
}

function psRenderSide(){
  const side = document.getElementById("psSide");
  if (!side) return;
  side.innerHTML = "";
  psList().forEach((ps, i) => {
    const findings = psValidate(ps);
    const el = document.createElement("div");
    el.className = "ps-item" + (i === psState.sel ? " sel" : "");
    const ids = psClassIds(ps);
    el.innerHTML = '<div class="nm">' + escapeHtml(ps.attrs.name || "(unnamed)") +
      (findings.some(f => f.bad) ? '<span class="warn-dot"></span>' : '') + '</div>' +
      '<div class="sub">' + escapeHtml((ps.attrs.role ? ps.attrs.role + " · " : "") +
      ids.map(psClassName).join(", ")) + '</div>';
    el.onclick = () => { psState.sel = i; psState.openRow = -1; psRenderSide(); psRenderMain(); };
    side.appendChild(el);
  });
}

function psRenderMain(){
  const main = document.getElementById("psMain");
  if (!main) return;
  const all = psList();
  const ps = all[psState.sel];
  main.innerHTML = "";
  if (!ps){ main.innerHTML = '<p class="muted">No playstyles in this file yet.</p>'; return; }

  const head = document.createElement("div");
  head.className = "ps-head";
  head.innerHTML = '<div style="min-width:0"><h3>' + escapeHtml(ps.attrs.name || "(unnamed)") + '</h3>' +
    '<div class="sub">' + (ps.attrs.role ? '<span class="ps-chip role">' + escapeHtml(ps.attrs.role) + '</span>' : '') +
    psClassIds(ps).map(c => '<span class="ps-chip">' + escapeHtml(psClassName(c)) + ' · ' + c + '</span>').join("") +
    '</div></div>';
  const editBtn = document.createElement("button");
  editBtn.className = "btn btn-ghost btn-sm";
  editBtn.style.marginLeft = "auto";
  editBtn.textContent = "Edit lineage";
  editBtn.onclick = () => psEditPlaystyleMeta();
  head.appendChild(editBtn);
  main.appendChild(head);

  psValidate(ps).forEach(f => {
    const n = document.createElement("div");
    n.className = "ps-note" + (f.bad ? " bad" : " info");
    n.innerHTML = "<div>" + escapeHtml(f.msg) + "</div>";
    main.appendChild(n);
  });

  const rows = document.createElement("div");
  rows.className = "ps-rows";
  rows.id = "psRows";
  main.appendChild(rows);

  const add = document.createElement("div");
  add.className = "ps-toolbar";
  add.style.marginTop = "14px";
  add.innerHTML = '<button class="btn btn-ghost btn-sm" onclick="psAddSkill()">+ Add skill</button>';
  main.appendChild(add);

  psRenderRows();
}

function psMech(def){
  if (!def) return "";
  const bits = [];
  if (def.mp) bits.push(def.mp + " MP");
  if (def.reuse) bits.push(Math.round(def.reuse/1000) + "s reuse");
  if (def.range) bits.push(def.range + " range");
  if (def.area) bits.push(def.area + " AoE radius");   // only real area skills carry affectRange
  if (def.weapon) bits.push("needs " + def.weapon);
  return bits.join(" · ");
}
function psWhenText(attrs){
  const toks = (attrs.when || "ALWAYS").split(",").map(s => s.trim().toUpperCase()).filter(Boolean);
  return toks.map(t => {
    const tpl = PS_COND_TEXT[t] || t;
    const param = PS_CONDS[t];
    return tpl.replace("{v}", param ? (attrs[param] != null ? attrs[param] : "?") : "");
  }).join(", ") + ({PVE:" (monsters only)", PVP:" (players only)"}[String(attrs.mode || "").toUpperCase()] || "");
}

function psRenderRows(){
  const rows = document.getElementById("psRows");
  if (!rows) return;
  const ps = psList()[psState.sel];
  if (!ps) return;
  rows.innerHTML = "";
  if (!ps.entries.length){
    rows.innerHTML = '<div style="padding:22px 14px" class="muted">No skills listed. The member keeps stock auto-use behaviour.</div>';
    return;
  }
  ps.entries.forEach((e, i) => rows.appendChild(psRow(ps, e, i)));
}

function psRow(ps, e, i){
  const id = parseInt(e.attrs.id, 10);
  const def = psState.idx ? psState.idx.skills[id] : null;
  const at = psEarliest(ps, id);
  const lo = parseInt(e.attrs.minLevel || "1", 10), hi = parseInt(e.attrs.maxLevel || "100", 10);
  const live = at != null && at <= psState.level && psState.level >= lo && psState.level <= hi;

  const row = document.createElement("div");
  row.className = "ps-row" + (live ? "" : " dim");
  row.draggable = psState.safe;
  row.dataset.i = i;

  const grip = document.createElement("div");
  grip.className = "ps-grip";
  grip.innerHTML = '☰<div class="prio">' + (i+1) + '</div>';
  grip.style.flexDirection = "column";
  row.appendChild(grip);

  const icon = document.createElement("div");
  icon.className = "ps-icon u-" + (e.attrs.use || "ROTATION");
  icon.textContent = (e.attrs.use || "?").slice(0,3);
  if (def && def.icon) psApplyIcon(icon, def.icon);
  row.appendChild(icon);

  const bodyEl = document.createElement("div");
  bodyEl.className = "ps-body";
  const flags = [];
  if (PS_MANAGER_OWNED[id]) flags.push('<span class="ps-flag bad">manager-owned</span>');
  if (!def) flags.push('<span class="ps-flag bad">unknown id</span>');
  else if (at == null) flags.push('<span class="ps-flag bad">never learned</span>');
  else if (!live) flags.push('<span class="ps-flag">' + (at > psState.level ? "learned at " + at : "retired") + '</span>');
  bodyEl.innerHTML =
    '<div class="ps-name">' + escapeHtml((def && def.name) || e.attrs.name || ("skill " + id)) +
      '<span class="id">#' + id + '</span>' + flags.join("") + '</div>' +
    '<div class="ps-when"><b>' + escapeHtml(e.attrs.use || "?") + '</b> - ' + escapeHtml(psWhenText(e.attrs)) +
      (e.attrs.paceMs ? ", at most every " + (parseInt(e.attrs.paceMs,10)/1000) + "s" : "") +
      (e.attrs.minLevel || e.attrs.maxLevel ? ' <span class="muted">(levels ' + lo + "–" + (hi === 100 ? "80" : hi) + ')</span>' : '') +
    '</div>' +
    (def ? '<div class="ps-mech">' + escapeHtml(psMech(def)) + '</div>' : '');
  if (def && def.desc) bodyEl.title = def.desc;
  row.appendChild(bodyEl);

  const acts = document.createElement("div");
  acts.className = "ps-acts";
  const mk = (label, title, fn, cls) => {
    const b = document.createElement("button");
    b.className = "ps-x" + (cls ? " " + cls : "");
    b.innerHTML = label; b.title = title;
    b.onclick = (ev) => { ev.stopPropagation(); fn(); };
    b.disabled = !psState.safe;
    return b;
  };
  acts.appendChild(mk("↑", "Move up", () => psMove(i, -1)));
  acts.appendChild(mk("↓", "Move down", () => psMove(i, +1)));
  acts.appendChild(mk("✎", "Edit conditions", () => { psState.openRow = (psState.openRow === i ? -1 : i); psRenderRows(); }));
  if ((e.attrs.use || "ROTATION") === "ROTATION" && e.attrs.attackAfterMs == null)
    acts.appendChild(mk("⚔", "Add Auto Attack after this skill", () => { psState.openRow = i; psSetAttr(ps, i, "attackAfterMs", String(PS_AA_DEFAULT)); }));
  acts.appendChild(mk("✕", "Remove", () => psRemoveRow(i), "del"));
  row.appendChild(acts);

  // The Auto Attack row belongs to this skill (attackAfterMs on its line), so it moves and deletes with it.
  if (e.attrs.attackAfterMs != null){
    const aa = document.createElement("div");
    aa.className = "ps-aa";
    const secs = (parseInt(e.attrs.attackAfterMs, 10) || 0) / 1000;
    aa.innerHTML = '<span class="sw">⚔</span><span><b>AUTO ATTACK</b> - after ' +
      escapeHtml((def && def.name) || e.attrs.name || ("skill " + id)) + ' · ' + secs + ' seconds</span>';
    aa.title = "After this skill is released, ordinary attack skills wait this long so the weapon keeps swinging. " +
      "Released means the cast finished, even if it then missed or was resisted. " +
      "It does not pick the next skill. Openers, stances, stuns, debuffs, area skills and emergency skills are not held. " +
      "A refused or interrupted cast does not start it, and a new target ends it. Casters ignore it.";
    aa.appendChild(mk("✕", "Remove the Auto Attack", () => psSetAttr(ps, i, "attackAfterMs", ""), "del"));
    row.appendChild(aa);
  }

  if (psState.openRow === i) row.appendChild(psRowEditor(ps, e, i));

  // drag to reorder - document order IS priority, so this is the main interaction
  row.addEventListener("dragstart", (ev) => {
    ev.dataTransfer.setData("text/plain", String(i));
    ev.dataTransfer.effectAllowed = "move";
    row.classList.add("drag");
  });
  row.addEventListener("dragend", () => row.classList.remove("drag"));
  row.addEventListener("dragover", (ev) => { ev.preventDefault(); row.classList.add("over"); });
  row.addEventListener("dragleave", () => row.classList.remove("over"));
  row.addEventListener("drop", (ev) => {
    ev.preventDefault();
    row.classList.remove("over");
    const from = parseInt(ev.dataTransfer.getData("text/plain"), 10);
    if (!isNaN(from) && from !== i) psReorder(from, i);
  });
  return row;
}

function psRowEditor(ps, e, i){
  const wrap = document.createElement("div");
  wrap.className = "ps-edit";

  const useSel = '<div class="ps-f"><label>Use</label><select id="psUse">' +
    PS_USES.map(u => '<option' + (u === e.attrs.use ? " selected" : "") + '>' + u + '</option>').join("") +
    '</select></div>';
  const num = (key, label, ph) => '<div class="ps-f"><label>' + label + '</label>' +
    '<input type="number" data-k="' + key + '" value="' + escapeHtml(e.attrs[key] || "") + '" placeholder="' + (ph||"") + '"></div>';

  const modeSel = '<div class="ps-f"><label>Fights</label><select id="psMode">' +
    PS_MODES.map(m => '<option' + (m === ((e.attrs.mode || "BOTH").toUpperCase()) ? " selected" : "") + '>' + m + '</option>').join("") +
    '</select></div>';
  wrap.innerHTML = '<div class="ps-grid">' + useSel + modeSel + num("minLevel","Min level","1") +
    num("maxLevel","Max level","80") + num("paceMs","Skill repeat floor (ms)","default") +
    ((e.attrs.use || "ROTATION") === "ROTATION"
      ? '<div class="ps-f"><label>Auto Attack after (seconds)</label><input type="number" id="psAA" min="' + (PS_AA_MIN/1000) +
        '" max="' + (PS_AA_MAX/1000) + '" step="0.1" value="' + (e.attrs.attackAfterMs ? (parseInt(e.attrs.attackAfterMs,10)/1000) : "") +
        '" placeholder="none" title="After this skill is released (even if it then misses), keep weapon attacking this long before another ordinary attack skill. Empty: none."></div>'
      : '') + '</div>' +
    '<div style="margin-top:14px"><label style="display:block;font-size:11px;letter-spacing:.05em;' +
    'text-transform:uppercase;color:var(--stone);margin-bottom:6px">Conditions (all must hold)</label>' +
    '<div class="ps-conds" id="psConds"></div></div>' +
    '<div class="ps-grid" id="psCondParams" style="margin-top:12px"></div>';

  const active = new Set((e.attrs.when || "ALWAYS").split(",").map(s => s.trim().toUpperCase()).filter(Boolean));
  const conds = wrap.querySelector("#psConds");
  Object.keys(PS_CONDS).forEach(c => {
    const chip = document.createElement("button");
    chip.className = "ps-cond" + (active.has(c) ? " on" : "");
    chip.textContent = c;
    chip.onclick = () => {
      if (active.has(c)) active.delete(c); else active.add(c);
      if (!active.size) active.add("ALWAYS");
      psSetWhen(ps, i, active);
    };
    conds.appendChild(chip);
  });

  // Only the parameters the chosen conditions actually take.
  const params = wrap.querySelector("#psCondParams");
  active.forEach(c => {
    const key = PS_CONDS[c];
    if (!key) return;
    const f = document.createElement("div");
    f.className = "ps-f";
    f.innerHTML = '<label>' + key + ' <span class="muted">(' + c + ')</span></label>' +
      '<input type="number" data-k="' + key + '" value="' + escapeHtml(e.attrs[key] || "") + '">';
    params.appendChild(f);
  });

  wrap.querySelector("#psUse").onchange = (ev) => {
    if (ev.target.value !== "ROTATION") delete e.attrs.attackAfterMs; // the window only exists after ROTATION skills
    psSetAttr(ps, i, "use", ev.target.value);
  };
  wrap.querySelector("#psMode").onchange = (ev) => psSetAttr(ps, i, "mode", ev.target.value === "BOTH" ? "" : ev.target.value);
  const aaIn = wrap.querySelector("#psAA");
  if (aaIn) aaIn.onchange = () => {
    const v = aaIn.value.trim();
    psSetAttr(ps, i, "attackAfterMs", v === "" ? "" : String(Math.round(parseFloat(v) * 1000)));
  };
  wrap.querySelectorAll("input[data-k]").forEach(inp => {
    inp.onchange = () => psSetAttr(ps, i, inp.dataset.k, inp.value.trim());
  });
  return wrap;
}

/* ---------- icons (optional, from a user-supplied extracted folder) ----------
 * Extraction tools lay their output out differently - flat, or in a subfolder named after the
 * package ("Icon/skill0056.png"), with varying case. So rather than guess a path per skill, index
 * every image under the chosen folder once by lowercased basename and look up from that. It is
 * layout-agnostic, case-insensitive, and avoids a burst of failed getFileHandle calls per row. */
async function psIndexIcons(dir){
  const map = {};
  const walk = async (d, depth) => {
    for await (const e of d.values()){
      if (e.kind === "file"){
        const m = /^(.*)\.(png|jpe?g|webp|gif|bmp)$/i.exec(e.name);
        if (m){
          const key = m[1].toLowerCase();
          if (!map[key]) map[key] = e;            // first match wins
        }
      } else if (e.kind === "directory" && depth < 2){
        try{ await walk(e, depth + 1); }catch(_){}
      }
    }
  };
  await walk(dir, 0);
  return map;
}

async function psApplyIcon(el, iconName){
  // "icon.skill0056" -> package "icon", texture "skill0056". Match on the texture name.
  const base = String(iconName).replace(/^[^.]*\./, "").trim().toLowerCase();
  if (!base || !psState.iconFiles) return;
  if (psState.iconCache[base] === null) return;
  if (psState.iconCache[base]){ el.innerHTML = '<img alt="" src="' + psState.iconCache[base] + '">'; return; }
  const entry = psState.iconFiles[base];
  if (!entry){ psState.iconCache[base] = null; return; }
  try{
    const url = URL.createObjectURL(await entry.getFile());
    psState.iconCache[base] = url;
    el.innerHTML = '<img alt="" src="' + url + '">';
  }catch(_){ psState.iconCache[base] = null; }
}

async function psAutoLoadIcons(dataDir){
  // The icon set ships next to the datapack at game/data/skill icons, so it is resolved straight from
  // the already-granted game/data handle - a child directory inherits the folder's permission, so no
  // separate pick (and no button) is needed. Absent on some installs, which is fine: rows just keep
  // their text badge.
  try{
    const dir = await dataDir.getDirectoryHandle(ICON_SUBDIR);
    await psUseIconFolder(dir, false);
  }catch(_){ /* no "skill icons" folder next to the datapack - leave rows on their text badges */ }
}

async function psUseIconFolder(dir, announce){
  psState.iconDir = dir;
  psState.iconCache = {};
  psState.iconFiles = await psIndexIcons(dir);
  const found = Object.keys(psState.iconFiles).length;
  psRender();
  if (!announce) return;
  if (!found){
    toast("No images found in " + dir.name + ". Point this at a folder of extracted client icons " +
          "(PNG files named like skill0056.png) - the server files contain no artwork.", true);
  } else {
    // Say how many of the icons this file actually needs were matched, so a wrong folder is obvious.
    let want = 0, have = 0;
    psList().forEach(ps => ps.entries.forEach(e => {
      const def = psState.idx && psState.idx.skills[parseInt(e.attrs.id,10)];
      if (!def || !def.icon) return;
      want++;
      if (psState.iconFiles[def.icon.replace(/^[^.]*\./, "").toLowerCase()]) have++;
    }));
    toast("Indexed " + found + " images - matched " + have + " of the " + want + " skill icons in this file.");
  }
}

/* ============================================================
 * Edit actions
 * ============================================================ */
function psTouch(){ psState.learnCache = {}; refreshDirtyUI(); }

function psSetAttr(ps, i, key, value){
  const e = ps.entries[i];
  if (value === "" || value == null) delete e.attrs[key]; else e.attrs[key] = String(value);
  e.edited = true;
  psTouch();
  psRenderRows();
}
function psSetWhen(ps, i, activeSet){
  const e = ps.entries[i];
  const list = Object.keys(PS_CONDS).filter(c => activeSet.has(c));   // keep the canonical order
  e.attrs.when = list.join(",");
  // Drop parameters whose condition is no longer selected, so no orphan attributes are written.
  Object.keys(PS_CONDS).forEach(c => {
    const key = PS_CONDS[c];
    if (key && !activeSet.has(c) && !list.some(l => PS_CONDS[l] === key)) delete e.attrs[key];
  });
  e.edited = true;
  psTouch();
  psRenderRows();
}
function psMove(i, delta){
  const ps = psList()[psState.sel];
  const j = i + delta;
  if (!ps || j < 0 || j >= ps.entries.length) return;
  psReorder(i, j);
}
function psReorder(from, to){
  const ps = psList()[psState.sel];
  if (!ps) return;
  const [moved] = ps.entries.splice(from, 1);
  ps.entries.splice(to, 0, moved);
  psState.openRow = -1;
  psTouch();
  psRenderMain();
}
function psRemoveRow(i){
  const ps = psList()[psState.sel];
  if (!ps) return;
  const e = ps.entries[i];
  if (!confirm("Remove " + (e.attrs.name || ("skill " + e.attrs.id)) + " from " + ps.attrs.name + "?")) return;
  ps.entries.splice(i, 1);
  psState.openRow = -1;
  psTouch();
  psRenderMain();
}

/* ---------- modal helper ---------- */
function psModal(title, bodyHtml, onMount, onOk, okLabel){
  const mask = document.createElement("div");
  mask.className = "ps-mask";
  mask.innerHTML = '<div class="ps-modal"><h3>' + escapeHtml(title) + '</h3>' +
    '<div class="mbody">' + bodyHtml + '</div>' +
    '<div class="mfoot"><button class="btn btn-ghost btn-sm" data-x>Cancel</button>' +
    (onOk ? '<button class="btn btn-primary btn-sm" data-ok>' + escapeHtml(okLabel || "Add") + '</button>' : '') +
    '</div></div>';
  document.body.appendChild(mask);
  const close = () => mask.remove();
  mask.querySelector("[data-x]").onclick = close;
  mask.onclick = (ev) => { if (ev.target === mask) close(); };
  const okBtn = mask.querySelector("[data-ok]");
  if (okBtn) okBtn.onclick = () => { if (onOk(mask) !== false) close(); };
  if (onMount) onMount(mask, close);
  return mask;
}

/* ---------- add a skill (filtered to what the lineage actually learns) ---------- */
function psAddSkill(){
  const ps = psList()[psState.sel];
  if (!ps || !psState.safe) return;
  const ids = psClassIds(ps);
  if (!ids.length){ toast("Give this playstyle a class id first.", true); return; }

  // Union of everything the lineage learns, with the earliest learn level.
  const learnable = {};
  ids.forEach(cid => {
    const lv = psLearnLevels(cid);
    for (const sid in lv) if (learnable[sid] == null || lv[sid] < learnable[sid]) learnable[sid] = lv[sid];
  });
  const already = new Set(ps.entries.map(e => String(parseInt(e.attrs.id,10))));
  const rows = Object.keys(learnable)
    .map(sid => ({ id:parseInt(sid,10), at:learnable[sid], def:psState.idx.skills[sid] }))
    .filter(r => r.def && r.def.name)
    .sort((a,b) => a.at - b.at || a.def.name.localeCompare(b.def.name));

  psModal("Add a skill to " + (ps.attrs.name || ""),
    '<input type="search" id="psQ" placeholder="Filter by name or id..." autocomplete="off">' +
    '<p class="muted" style="font-size:12.5px;margin:10px 0 4px">Only skills this lineage actually learns are listed. ' +
    'Manager-owned skills are blocked - the party manager casts those with its own logic.</p>' +
    '<div id="psPick" style="max-height:46vh;overflow:auto;margin-top:6px"></div>',
    (mask, close) => {
      const list = mask.querySelector("#psPick");
      const draw = (q) => {
        list.innerHTML = "";
        const ql = q.trim().toLowerCase();
        rows.filter(r => !ql || r.def.name.toLowerCase().includes(ql) || String(r.id) === ql)
            .slice(0, 400).forEach(r => {
          const owned = PS_MANAGER_OWNED[r.id];
          const dup = already.has(String(r.id));
          const el = document.createElement("div");
          el.className = "ps-pick" + (owned ? " off" : "");
          el.innerHTML = '<div class="ps-icon u-ROTATION" style="width:28px;height:28px;font-size:8px">' +
              escapeHtml(String(r.id)).slice(0,4) + '</div>' +
            '<div style="min-width:0"><div style="font-size:13.5px">' + escapeHtml(r.def.name) +
              (dup ? ' <span class="ps-flag">already listed</span>' : '') +
              (owned ? ' <span class="ps-flag bad">manager-owned</span>' : '') + '</div>' +
            '<div class="ps-mech">' + escapeHtml(psMech(r.def)) + '</div></div>' +
            '<div class="lv">learned at ' + r.at + '</div>';
          if (owned){ el.title = owned; }
          else el.onclick = () => {
            psInsertRow(ps, r.id, r.def.name);
            close();
          };
          list.appendChild(el);
        });
        if (!list.children.length) list.innerHTML = '<p class="muted" style="padding:14px">Nothing matches.</p>';
      };
      draw("");
      const q = mask.querySelector("#psQ");
      q.oninput = () => draw(q.value);
      q.focus();
    });
}

function psInsertRow(ps, id, name){
  const indent = (ps.entries[0] && ps.entries[0].indent) || (ps.indent + "\t");
  ps.entries.push({ lead:[], indent, raw:"", edited:true,
    attrs:{ id:String(id), name:name || "", use:"ROTATION", when:"ALWAYS" } });
  psState.openRow = ps.entries.length - 1;
  psTouch();
  psRenderMain();
}

/* ---------- create / clone / delete / edit a playstyle ---------- */
function psClassPickerHtml(selected){
  const ids = Object.keys(psState.idx.trees).map(n => parseInt(n,10)).sort((a,b) => a-b);
  return ids.map(cid =>
    '<label class="ps-chip" style="cursor:pointer"><input type="checkbox" value="' + cid + '"' +
    (selected.indexOf(cid) >= 0 ? " checked" : "") + ' style="margin-right:5px;width:auto"> ' +
    escapeHtml(psClassName(cid)) + " · " + cid + '</label>').join("");
}

function psMetaModal(title, initial, onOk){
  psModal(title,
    '<div class="ps-f" style="margin-bottom:12px"><label>Name</label>' +
      '<input type="text" id="psName" value="' + escapeHtml(initial.name || "") + '" placeholder="e.g. Storm Screamer"></div>' +
    '<div class="ps-f" style="margin-bottom:12px"><label>Role (only needed when one class id is shared by two archetypes)</label>' +
      '<select id="psRole" style="width:100%"><option value="">(any role)</option>' +
      PS_ROLES.map(r => '<option' + (initial.role === r ? " selected" : "") + '>' + r + '</option>').join("") +
      '</select></div>' +
    '<div class="ps-f"><label>Classes this covers</label><div class="ps-classes" id="psCls">' +
      psClassPickerHtml(initial.classIds || []) + '</div></div>',
    null,
    (mask) => {
      const name = mask.querySelector("#psName").value.trim();
      const role = mask.querySelector("#psRole").value;
      const cls = Array.from(mask.querySelectorAll("#psCls input:checked")).map(i => i.value);
      if (!name){ toast("Give it a name.", true); return false; }
      if (!cls.length){ toast("Pick at least one class.", true); return false; }
      onOk({ name, role, classIds: cls.join(",") });
    }, "Save");
}

function psInsertPlaystyle(attrs, entries){
  const doc = psState.doc;
  // Land it just before the closing </list>, after any trailing blank lines.
  let at = doc.items.length;
  for (let i = doc.items.length - 1; i >= 0; i--){
    if (doc.items[i].t === "raw" && doc.items[i].text.indexOf("</list>") >= 0){ at = i; break; }
  }
  while (at > 0 && doc.items[at-1].t === "raw" && doc.items[at-1].text.trim() === "") at--;
  const indent = "\t";
  const ps = {
    t:"ps",
    lead:["", indent + "<!-- " + attrs.name + ". Added with the control panel. -->"],
    indent, openRaw:"", attrs, edited:true,
    entries: (entries || []).map(e => ({ lead:[], indent: indent + "\t", raw:"", edited:true, attrs:Object.assign({}, e.attrs) })),
    trail:[], closeRaw:null
  };
  doc.items.splice(at, 0, ps);
  psState.sel = psList().indexOf(ps);
  psState.openRow = -1;
  psTouch();
  psRender();
}

function psNewPlaystyle(){
  if (!psState.safe || !psState.idx) return;
  psMetaModal("New playstyle", {}, (attrs) => psInsertPlaystyle(attrs, []));
}
function psClonePlaystyle(){
  const src = psList()[psState.sel];
  if (!src || !psState.safe) return;
  psMetaModal("Clone '" + (src.attrs.name || "") + "'",
    { name:(src.attrs.name || "") + " copy", role:src.attrs.role || "", classIds:[] },
    (attrs) => psInsertPlaystyle(attrs, src.entries));
}
function psEditPlaystyleMeta(){
  const ps = psList()[psState.sel];
  if (!ps || !psState.safe) return;
  psMetaModal("Edit lineage", { name:ps.attrs.name, role:ps.attrs.role || "", classIds:psClassIds(ps) },
    (attrs) => {
      ps.attrs.name = attrs.name;
      ps.attrs.classIds = attrs.classIds;
      if (attrs.role) ps.attrs.role = attrs.role; else delete ps.attrs.role;
      ps.edited = true;
      psTouch();
      psRender();
    });
}
function psDeletePlaystyle(){
  const ps = psList()[psState.sel];
  if (!ps || !psState.safe) return;
  const names = psClassIds(ps).map(psClassName).join(", ");
  if (!confirm("Delete '" + (ps.attrs.name || "") + "'?\n\n" + (names || "Those classes") +
    " would lose their playstyle and fall back to stock auto-use behaviour.")) return;
  const doc = psState.doc;
  doc.items.splice(doc.items.indexOf(ps), 1);
  psState.sel = Math.max(0, psState.sel - 1);
  psState.openRow = -1;
  psTouch();
  psRender();
}

/* ---------- self-test: prove we can reproduce the file we loaded ---------- */
function psSelfTest(){
  if (!psState.doc){ toast("Nothing loaded.", true); return; }
  const serialized = psSerialize(psParse(psState.original));
  if (serialized === psState.original){
    toast("Round-trip clean: " + psState.original.split(/\r?\n/).length + " lines reproduced exactly.");
    return;
  }
  const before = psState.original.split(/\r?\n/);
  const after = serialized.split(/\r?\n/);
  for (let i = 0; i < Math.max(before.length, after.length); i++){
    if (before[i] !== after[i]){
      console.warn("round-trip differs at line " + (i+1) + "\nfile: " + before[i] + "\nours: " + after[i]);
      toast("Round-trip differs at line " + (i+1) + " - see the browser console.", true);
      return;
    }
  }
  let offset = 0;
  while (offset < psState.original.length && psState.original[offset] === serialized[offset]) offset++;
  const line = psState.original.slice(0, offset).split(/\r?\n/).length;
  console.warn("round-trip differs in line endings at line " + line);
  toast("Round-trip differs in line endings at line " + line + " - editing remains disabled.", true);
}

/* ============================================================
 * Loading
 * ============================================================ */
async function psPickDataFolder(){
  if (!FS_OK) return;
  try{
    const dir = await window.showDirectoryPicker({ id:"l2admin-data", mode:"readwrite" });
    await psLoadData(dir);
  }catch(err){
    if (err && err.name === "AbortError") return;
    console.error(err);
    toast("Couldn't open that folder.", true);
  }
}

function psProgress(msg){
  const body = document.getElementById("psBody");
  if (body) body.innerHTML = '<div class="ps-empty"><h3>Reading the datapack</h3>' +
    '<p class="ps-progress">' + escapeHtml(msg) + '</p></div>';
}

async function psLoadData(dir){
  const data = await psResolveDataDir(dir);
  if (!data){
    toast("No " + PS_FILE + " in that folder - pick your server's game/data directory.", true);
    return;
  }
  psState.loading = true;
  psProgress("Looking for " + PS_FILE + "...");
  try{
    psState.dataDir = data;
    psState.fileHandle = await data.getFileHandle(PS_FILE);
    const text = await (await psState.fileHandle.getFile()).text();
    psState.original = text;
    psState.doc = psParse(text);
    psState.safe = psRoundTripOk();

    psState.idx = await psBuildIndex(data, (n, total, what) =>
      psProgress("Indexing " + what + " - " + n + " / " + total + " files"));
    psState.learnCache = {};
    psState.sel = 0;
    try{ await idbSet("data-dir", dir); }catch(_){}
    await psAutoLoadIcons(data);
    if (!psState.safe) toast("This file has formatting the editor can't reproduce - editing is disabled.", true);
  }catch(err){
    console.error(err);
    toast("Couldn't read the datapack: " + (err && err.message || err), true);
    psState.doc = null;
  }finally{
    psState.loading = false;
    psRender();
    refreshDirtyUI();
  }
}

// Restore the remembered data folder. Deliberately only remembers the HANDLE here - the actual load
// happens the first time the tab is opened, because the panel it renders into doesn't exist until the
// editor shell is built. A handle whose permission didn't survive the reload needs a user gesture
// anyway, which the button in the panel provides. Icons are derived from the data folder on load
// (game/data/skill icons), so there is nothing separate to remember for them.
async function psInitRemembered(){
  if (!FS_OK) return;
  try{
    const dir = await idbGet("data-dir");
    if (!dir) return;
    psState.rememberedDir = dir;
    psState.rememberedOk = (await dir.queryPermission({ mode:"readwrite" })) === "granted";
    psRender();
  }catch(_){}
}

// One-click reopen for a remembered folder whose write permission lapsed.
async function psReopenRemembered(){
  const dir = psState.rememberedDir;
  if (!dir){ psPickDataFolder(); return; }
  try{
    if ((await dir.requestPermission({ mode:"readwrite" })) !== "granted"){
      toast("Write access was not granted. Pick the folder again.", true);
      return;
    }
    await psLoadData(dir);
  }catch(err){
    console.error(err);
    try{ await idbDel("data-dir"); }catch(_){}
    psPickDataFolder();
  }
}

async function psSave(){
  if (!psState.safe) throw new Error("round-trip guard active - refusing to write " + PS_FILE);
  if (!psDirty()) return;
  const text = psSerialize(psState.doc);
  if (psState.fileHandle && state.mode !== "download"){
    const w = await psState.fileHandle.createWritable();
    await w.write(text);
    await w.close();
  } else {
    downloadText(PS_FILE, text);
  }
  psState.original = text;
}

