/* ============================================================
 * Bot Clans - edits data/BotClans.xml (clans + alliances) and the crests/
 * folder. Reads game/data, like the playstyle tab. Same safety standard:
 * a comment-preserving line model, and editing is disabled unless the file
 * round-trips byte for byte. Changes apply on server restart (bot clans are
 * rebuilt from this file at boot; there is no live reload).
 * ============================================================ */
const BC_FILE = "BotClans.xml";

const bcState = {
  dataDir: null, rememberedDir: null, rememberedOk: false,
  fileHandle: null, doc: null, original: "", safe: true, loading: false,
  crestSets: [],      // folder names under crests/
  crestPrev: {},       // set name -> object URL of its preview .png, or null once tried with no preview
  crestsDir: null,     // handle of data/crests/, for loading previews on demand
  crestPage: 0, crestFilter: ""   // paging and filter of the Crests list
};

/* ---------- line model ---------- */
const BC_SETTINGS_RE   = /^(\s*)<settings\b([^>]*?)\/>\s*$/;
const BC_CLAN_RE       = /^(\s*)<clan\b([^>]*?)\/>\s*$/;
const BC_ALLY_SELF_RE  = /^(\s*)<alliance\b([^>]*?)\/>\s*$/;
const BC_ALLY_OPEN_RE  = /^(\s*)<alliance\b([^>]*?)>\s*$/;
const BC_MEMBER_RE     = /^(\s*)<member\b([^>]*?)\/>\s*$/;
const BC_ALLY_CLOSE_RE = /^(\s*)<\/alliance>\s*$/;

const BC_SETTINGS_ORDER = ["recruitClanChance","fakePlayerClanChance","pledgeCrestFile","allyCrestFile"];
const BC_CLAN_ORDER     = ["key","name","level","crestSet"];
const BC_ALLY_ORDER     = ["name","leader","crestSet"];
const BC_MEMBER_ORDER   = ["clan"];

function bcParse(text){
  const eol = text.indexOf("\r\n") >= 0 ? "\r\n" : "\n";
  const raw = text.split(/\r?\n/);
  const doc = { eol, items: [] };
  const pending = [];
  const flush = () => { pending.forEach(t => doc.items.push({ t:"raw", text:t })); pending.length = 0; };
  let cur = null; // open <alliance> block

  for (const line of raw){
    let m;
    if (cur){
      if ((m = BC_MEMBER_RE.exec(line))){
        const lead = psTakeLead(pending);
        cur.trail.push(...pending); pending.length = 0;
        cur.members.push({ lead, indent:m[1], raw:line, attrs:psAttrs(m[2]), edited:false });
        continue;
      }
      if (BC_ALLY_CLOSE_RE.test(line)){
        cur.trail.push(...pending); pending.length = 0;
        cur.closeRaw = line; doc.items.push(cur); cur = null;
        continue;
      }
      pending.push(line); // comments / blanks inside the block
      continue;
    }
    if ((m = BC_SETTINGS_RE.exec(line))){
      const lead = psTakeLead(pending); flush();
      doc.items.push({ t:"settings", lead, indent:m[1], raw:line, attrs:psAttrs(m[2]), edited:false });
      continue;
    }
    if ((m = BC_CLAN_RE.exec(line))){
      const lead = psTakeLead(pending); flush();
      doc.items.push({ t:"clan", lead, indent:m[1], raw:line, attrs:psAttrs(m[2]), edited:false });
      continue;
    }
    if ((m = BC_ALLY_SELF_RE.exec(line))){ // must be tested before the open form
      const lead = psTakeLead(pending); flush();
      doc.items.push({ t:"alliance", lead, indent:m[1], openRaw:null, attrs:psAttrs(m[2]),
                       edited:false, members:[], trail:[], closeRaw:null, selfClose:true });
      continue;
    }
    if ((m = BC_ALLY_OPEN_RE.exec(line))){
      const lead = psTakeLead(pending); flush();
      cur = { t:"alliance", lead, indent:m[1], openRaw:line, attrs:psAttrs(m[2]),
              edited:false, members:[], trail:[], closeRaw:null, selfClose:false };
      continue;
    }
    pending.push(line);
  }
  if (cur){ cur.trail.push(...pending); pending.length = 0; doc.items.push(cur); } // unclosed - guard fails
  flush();
  return doc;
}

function bcAttrLine(tag, indent, attrs, order, selfClose){
  const parts = [];
  order.forEach(k => { const v = attrs[k]; if (v != null && String(v).trim() !== "") parts.push(k + '="' + psEsc(v) + '"'); });
  Object.keys(attrs).forEach(k => { // keep anything we don't know about
    if (order.indexOf(k) < 0 && String(attrs[k]).trim() !== "") parts.push(k + '="' + psEsc(attrs[k]) + '"');
  });
  return indent + "<" + tag + " " + parts.join(" ") + (selfClose ? " />" : ">");
}

function bcSerialize(doc){
  const out = [];
  doc.items.forEach(it => {
    if (it.t === "raw"){ out.push(it.text); return; }
    out.push(...it.lead);
    if (it.t === "settings"){ out.push(it.edited ? bcAttrLine("settings", it.indent, it.attrs, BC_SETTINGS_ORDER, true) : it.raw); return; }
    if (it.t === "clan"){ out.push(it.edited ? bcAttrLine("clan", it.indent, it.attrs, BC_CLAN_ORDER, true) : it.raw); return; }
    if (it.t === "alliance"){
      if (it.selfClose && !it.members.length){
        out.push(it.edited ? bcAttrLine("alliance", it.indent, it.attrs, BC_ALLY_ORDER, true) : it.raw);
        return;
      }
      out.push((it.edited || it.openRaw == null) ? bcAttrLine("alliance", it.indent, it.attrs, BC_ALLY_ORDER, false) : it.openRaw);
      it.members.forEach(mb => { out.push(...mb.lead); out.push(mb.edited ? bcAttrLine("member", mb.indent, mb.attrs, BC_MEMBER_ORDER, true) : mb.raw); });
      out.push(...it.trail);
      out.push(it.closeRaw != null ? it.closeRaw : (it.indent + "</alliance>"));
    }
  });
  return out.join(doc.eol);
}

function bcClans(){ return bcState.doc ? bcState.doc.items.filter(i => i.t === "clan") : []; }
function bcAlliances(){ return bcState.doc ? bcState.doc.items.filter(i => i.t === "alliance") : []; }
function bcDirty(){ return !!bcState.doc && bcSerialize(bcState.doc) !== bcState.original; }
function bcRoundTripOk(){ return bcSerialize(bcState.doc) === bcState.original; }
function bcSafeGuard(){ if (!bcState.safe){ toast("Editing disabled - this file has formatting the editor can't reproduce.", true); return false; } return true; }

/* ---------- model edits ---------- */
function bcMemberKeys(ally){ return ally.members.map(m => (m.attrs.clan || "").trim()).filter(Boolean); }

// Text-field edits only (key, name, level). Crest set goes through the crest picker below.
function bcSetClanAttr(i, k, v){
  if (!bcSafeGuard()) return;
  const c = bcClans()[i]; if (!c) return;
  c.attrs[k] = v; c.edited = true;
  refreshDirtyUI();
}

// Membership chances live on the <settings> node. Clamp to 0..100 and create the node if the file has none.
function bcSetSettingAttr(k, v){
  if (!bcSafeGuard()) return;
  let s = bcSettings();
  if (!s){
    s = { t:"settings", lead:[], indent:"\t", attrs:{}, edited:true, raw:null };
    const items = bcState.doc.items;
    let at = items.findIndex(x => x.t === "raw" && /<list\b/.test(x.text)); // just inside the opening <list>
    at = at >= 0 ? at + 1 : 0;
    items.splice(at, 0, s);
  }
  const n = Math.max(0, Math.min(100, parseInt(v, 10) || 0));
  s.attrs[k] = String(n);
  s.edited = true;
  refreshDirtyUI();
}

function bcAddClan(){
  if (!bcSafeGuard()) return;
  const items = bcState.doc.items;
  let key = "NewClan", n = 1;
  const taken = new Set(bcClans().map(c => (c.attrs.key || "").trim()));
  while (taken.has(key)) key = "NewClan" + (++n);
  const item = { t:"clan", lead:[], indent:"\t", attrs:{ key, name:key, level:"5", crestSet:key }, edited:true, raw:null };
  // Insert right after the last existing clan, else after settings, else at the front of the body.
  const clans = bcClans();
  let at;
  if (clans.length){ at = items.indexOf(clans[clans.length - 1]) + 1; }
  else { const s = items.find(x => x.t === "settings"); at = s ? items.indexOf(s) + 1 : 1; }
  items.splice(at, 0, item);
  bcRender(); refreshDirtyUI();
}

function bcDeleteClan(i){
  if (!bcSafeGuard()) return;
  const c = bcClans()[i]; if (!c) return;
  const key = (c.attrs.key || "").trim();
  if (!confirm('Delete clan "' + (c.attrs.name || key) + '"?')) return;
  // Drop it from every alliance (member rows, and any alliance it led).
  let orphanedLeader = false;
  bcAlliances().forEach(a => {
    const before = a.members.length;
    a.members = a.members.filter(m => (m.attrs.clan || "").trim() !== key);
    if (a.members.length !== before) a.edited = true;
    if ((a.attrs.leader || "").trim() === key){ a.attrs.leader = ""; a.edited = true; orphanedLeader = true; }
  });
  bcState.doc.items.splice(bcState.doc.items.indexOf(c), 1);
  bcRender(); refreshDirtyUI();
  if (orphanedLeader) toast("That clan led an alliance - pick a new leader for it.", true);
}

// Text-field edits only (name). Leader, crest set, and members go through their pickers below.
function bcSetAllyAttr(i, k, v){
  if (!bcSafeGuard()) return;
  const a = bcAlliances()[i]; if (!a) return;
  a.attrs[k] = v; a.edited = true;
  refreshDirtyUI();
}

function bcAddAlliance(){
  if (!bcSafeGuard()) return;
  const clans = bcClans();
  if (!clans.length){ toast("Add a clan first - an alliance needs a leader clan.", true); return; }
  const leader = (clans[0].attrs.key || "").trim();
  let name = "NewAlliance", n = 1;
  const taken = new Set(bcAlliances().map(a => (a.attrs.name || "").trim()));
  while (taken.has(name)) name = "NewAlliance" + (++n);
  const item = { t:"alliance", lead:[], indent:"\t", openRaw:null, attrs:{ name, leader, crestSet:leader },
                 edited:true, members:[], trail:[], closeRaw:null, selfClose:false };
  const items = bcState.doc.items;
  // Insert just before </list>; drop a blank line before it if the previous line isn't already blank.
  let at = items.findIndex(x => x.t === "raw" && x.text.trim() === "</list>");
  if (at < 0) at = items.length;
  if (at > 0 && !(items[at-1].t === "raw" && items[at-1].text.trim() === "")){ items.splice(at, 0, { t:"raw", text:"" }); at++; }
  items.splice(at, 0, item);
  bcRender(); refreshDirtyUI();
}

function bcDeleteAlliance(i){
  if (!bcSafeGuard()) return;
  const a = bcAlliances()[i]; if (!a) return;
  if (!confirm('Delete alliance "' + (a.attrs.name || "?") + '"?')) return;
  bcState.doc.items.splice(bcState.doc.items.indexOf(a), 1);
  bcRender(); refreshDirtyUI();
}

/* ---------- panel + render ---------- */
function bcBuildPanel(){
  const sec = document.createElement("section");
  sec.className = "panel"; sec.dataset.panel = "__bc";
  sec.innerHTML = '<div class="panel-head"><h2>Bot Clans</h2>' +
    '<p>Synthetic clans phantoms wear, their alliances, and their crests. ' +
    '<span class="muted">&middot; data/BotClans.xml + data/crests/</span></p></div>' +
    '<div id="bcBody"></div>';
  return sec;
}

function bcProgress(msg){
  const body = document.getElementById("bcBody");
  if (body) body.innerHTML = '<div class="ps-empty"><h3>Bot Clans</h3><p class="ps-progress">' + escapeHtml(msg) + '</p></div>';
}

function bcRenderEmpty(body){
  if (!FS_OK){
    body.innerHTML = '<div class="ps-empty"><h3>Bot Clans</h3>' +
      '<p>This tab reads and writes files directly, which needs a Chromium browser (Chrome / Edge / Brave).</p></div>';
    return;
  }
  const remembered = bcState.rememberedDir;
  body.innerHTML = '<div class="ps-empty"><h3>Bot Clans</h3>' +
    '<p>Edit clans, alliances, and crests. If you opened your server\'s <b>game</b> folder, this loads automatically; otherwise open <b>game/data</b> here.</p><p>' +
    (remembered
      ? '<button class="btn btn-primary" onclick="bcReopenRemembered()">Reopen ' + escapeHtml(remembered.name) + '</button> ' +
        '<button class="btn btn-ghost" onclick="bcPickDataFolder()">Pick a different folder</button>'
      : '<button class="btn btn-primary" onclick="bcPickDataFolder()">Open data folder</button>') +
    '</p></div>';
}

// A crest thumbnail's inline style, or "" when the set has no preview.
// Previews load on demand (there can be well over a thousand sets), so each thumbnail carries its set name and
// gets its image once bcEnsurePreviews has read it.
function bcThumbStyle(crestSet){
  const s = (crestSet || "").trim();
  const url = bcState.crestPrev[s];
  return (s ? ' data-crest="' + escapeHtml(s) + '"' : '') +
    (url ? ' style="background-image:url(&quot;' + url + '&quot;)"' : '');
}

// Which alliance (if any) a clan key belongs to as leader or member, ignoring `except`. This is the
// one-alliance-per-clan safeguard: a clan already spoken for is never offered to another alliance.
function bcClanAllianceOf(key, except){
  for (const a of bcAlliances()){
    if (a === except) continue;
    if ((a.attrs.leader || "").trim() === key) return a;
    if (bcMemberKeys(a).indexOf(key) >= 0) return a;
  }
  return null;
}
function bcClanByKey(key){ return bcClans().find(c => (c.attrs.key || "").trim() === key) || null; }
function bcMembersLabel(a){
  const names = bcMemberKeys(a).map(k => { const c = bcClanByKey(k); return c ? (c.attrs.name || k) : k; });
  return names.length ? (names.length + " member" + (names.length > 1 ? "s" : "") + ": " + names.join(", ")) : "No member clans";
}

function bcCrestBtnHtml(kind, i, val, dis){
  const label = (val || "").trim() || "(none)";
  return '<button class="bc-crestbtn" type="button"' + dis + ' onclick="' +
    (kind === "clan" ? "bcClanCrestPick" : "bcAllyCrestPick") + '(event,' + i + ')">' +
    '<span class="bc-thumb sm"' + bcThumbStyle(val) + '></span>' +
    '<span class="lbl">' + escapeHtml(label) + '</span><span class="caret">&#9662;</span></button>';
}
function bcSelBtnHtml(onclickFn, i, label, dis, id){
  return '<button' + (id ? ' id="' + id + '"' : '') + ' class="bc-selbtn" type="button"' + dis +
    ' onclick="' + onclickFn + '(event,' + i + ')"><span class="lbl">' + escapeHtml(label) +
    '</span><span class="caret">&#9662;</span></button>';
}

function bcRender(){
  bcClosePopover();
  const body = document.getElementById("bcBody");
  if (!body) return;
  if (bcState.loading) return;
  if (!bcState.doc){
    if (bcState.rememberedOk && bcState.rememberedDir){
      bcState.rememberedOk = false;
      bcProgress("Reopening " + bcState.rememberedDir.name + "...");
      bcLoadData(bcState.rememberedDir);
      return;
    }
    // If the playstyle tab already opened game/data, reuse that handle silently.
    if (psState.dataDir){ bcLoadData(psState.dataDir); return; }
    bcRenderEmpty(body);
    return;
  }

  const clans = bcClans();
  const allies = bcAlliances();
  const dis = bcState.safe ? "" : " disabled";

  let html = "";
  if (!bcState.safe){
    html += '<div class="bc-warn">This BotClans.xml has formatting the editor can\'t reproduce exactly, so editing is ' +
      'disabled to avoid reformatting it. The crest importer and Export below still work.</div>';
  }

  // Export / Import
  html += '<div class="bc-toolbar">' +
    '<button class="btn btn-ghost btn-sm" onclick="bcExport()">Export setup</button>' +
    '<label class="btn btn-ghost btn-sm" style="cursor:pointer">Import setup' +
    '<input type="file" accept="application/json,.json" style="display:none"' + dis + ' onchange="bcImportPick(this)"></label>' +
    '<span class="muted" style="font-size:12px;color:var(--stone)">Import merges - it never overwrites your existing clans or alliances.</span>' +
    '</div>';

  // --- Membership chances (settings) ---
  const st = bcSettings();
  const fakePct = (st && st.attrs.fakePlayerClanChance != null) ? st.attrs.fakePlayerClanChance : "0";
  const recruitPct = (st && st.attrs.recruitClanChance != null) ? st.attrs.recruitClanChance : "0";
  html += '<div class="bc-sec"><h3>Membership chances</h3>' +
    '<p class="bc-note">How often a bot wears one of the clans below. <b>0</b> = never, <b>100</b> = always. ' +
    'A bot in a clan that belongs to an alliance shows that alliance crest too, so this is your one dial for both. ' +
    'Set here and save; like the clans below, it is rebuilt at server boot, so <b>restart the server</b> to apply.</p>' +
    '<div style="display:flex;align-items:center;gap:10px;margin:6px 0">' +
      '<label class="bc-note" style="margin:0;flex:1">Town bots wearing a clan (%)</label>' +
      '<input class="bc-in" type="number" min="0" max="100" style="width:90px" value="' + escapeHtml(fakePct) + '"' + dis +
      ' oninput="bcSetSettingAttr(\'fakePlayerClanChance\',this.value)"></div>' +
    '<div style="display:flex;align-items:center;gap:10px;margin:6px 0">' +
      '<label class="bc-note" style="margin:0;flex:1">Recruited (LFM) phantoms wearing a clan (%)</label>' +
      '<input class="bc-in" type="number" min="0" max="100" style="width:90px" value="' + escapeHtml(recruitPct) + '"' + dis +
      ' oninput="bcSetSettingAttr(\'recruitClanChance\',this.value)"></div>' +
    '</div>';

  // --- Clans ---
  html += '<div class="bc-sec"><h3>Clans</h3>' +
    '<p class="bc-note">Each becomes an in-memory clan phantoms can wear. Key is the internal id referenced by ' +
    'alliances and PhantomPopulations.xml; name is shown in-game (&le;16 chars, no spaces).</p>';
  html += '<div class="bc-clan-row bc-clan-head"><div>Key</div><div>Name</div><div>Level</div><div>Crest set</div><div></div></div>';
  clans.forEach((c, i) => {
    const a = c.attrs;
    html += '<div class="bc-clan-row">' +
      '<input class="bc-in" value="' + escapeHtml(a.key || "") + '"' + dis + ' oninput="bcSetClanAttr(' + i + ",'key',this.value)\">" +
      '<input class="bc-in" value="' + escapeHtml(a.name || "") + '"' + dis + ' oninput="bcSetClanAttr(' + i + ",'name',this.value)\">" +
      '<input class="bc-in" type="number" min="1" max="8" value="' + escapeHtml(a.level || "5") + '"' + dis + ' oninput="bcSetClanAttr(' + i + ",'level',this.value)\">" +
      bcCrestBtnHtml("clan", i, a.crestSet, dis) +
      '<button class="bc-x" title="Delete clan"' + dis + ' onclick="bcDeleteClan(' + i + ')">&times;</button>' +
      '</div>';
  });
  html += '<div class="bc-toolbar"><button class="btn btn-ghost btn-sm"' + dis + ' onclick="bcAddClan()">+ Add clan</button></div>';
  html += '</div>';

  // --- Alliances ---
  html += '<div class="bc-sec"><h3>Alliances</h3>' +
    '<p class="bc-note">Group clans so their ally name and ally crest show. The leader is a member implicitly; ' +
    'its clan id becomes the alliance id. A clan can be in only one alliance, so the member list offers only ' +
    'clans that are still free.</p>';
  allies.forEach((a, i) => {
    const at = a.attrs;
    const leader = (at.leader || "").trim();
    const leaderLabel = (function(){ const c = bcClanByKey(leader); return c ? (c.attrs.name || leader) : (leader || "(pick leader)"); })();
    html += '<div class="bc-card"><div class="bc-ally-grid">' +
      '<input class="bc-in" value="' + escapeHtml(at.name || "") + '"' + dis + ' oninput="bcSetAllyAttr(' + i + ",'name',this.value)\" placeholder=\"Alliance name\">" +
      bcSelBtnHtml("bcAllyLeaderPick", i, leaderLabel, dis) +
      bcCrestBtnHtml("ally", i, at.crestSet, dis) +
      '<button class="bc-x" title="Delete alliance"' + dis + ' onclick="bcDeleteAlliance(' + i + ')">&times;</button>' +
      '</div>' +
      '<div class="bc-ally-members"><div class="ml">Member clans</div>' +
      bcSelBtnHtml("bcAllyMembersPick", i, bcMembersLabel(a), dis, "bcMembersBtn" + i) +
      '</div></div>';
  });
  html += '<div class="bc-toolbar"><button class="btn btn-ghost btn-sm"' + dis + ' onclick="bcAddAlliance()">+ Add alliance</button></div>';
  html += '</div>';

  // --- Crests ---
  html += '<div class="bc-sec"><h3>Crests</h3>' +
    '<p class="bc-note">A crest is a DDS (DXT1) texture, made here in the browser from any image. Each set writes ' +
    'pledge (16&times;16), ally (8&times;16), and large (32&times;16) .dds files plus a .png source under ' +
    'data/crests/&lt;set&gt;/. Changes apply on server restart.</p>' +
    '<div class="bc-pager"><input class="bc-in" placeholder="Filter crest sets" value="' + escapeHtml(bcState.crestFilter) +
    '" oninput="bcCrestFilterSet(this.value)"><span class="grow"></span><span id="bcCrestPagerInfo"></span>' +
    '<button class="btn btn-ghost btn-sm" onclick="bcCrestPageGo(-1)">Prev</button>' +
    '<button class="btn btn-ghost btn-sm" onclick="bcCrestPageGo(1)">Next</button></div>' +
    '<div id="bcCrestList"></div>';
  html += '<div class="bc-toolbar" style="align-items:center">' +
    '<input id="bcNewSetName" class="bc-in" style="max-width:220px" placeholder="New crest set name">' +
    '<input id="bcNewSetFile" type="file" accept="image/*" class="bc-in" style="max-width:260px">' +
    '<button class="btn btn-primary btn-sm" onclick="bcCreateCrestSetFromForm()">Create crest set</button>' +
    '</div></div>';

  body.innerHTML = html;
  bcRenderCrestList();
  const used = [];
  bcClans().forEach(c => used.push((c.attrs.crestSet || "").trim()));
  bcAlliances().forEach(a => used.push((a.attrs.crestSet || "").trim()));
  bcEnsurePreviews(used);
}

/* ---------- crest list paging ---------- */
const BC_CREST_PAGE_SIZE = 20;

function bcFilterCrestSets(filter){
  const f = (filter || "").trim().toLowerCase();
  return f ? bcState.crestSets.filter(s => s.toLowerCase().indexOf(f) >= 0) : bcState.crestSets;
}

function bcRenderCrestList(){
  const box = document.getElementById("bcCrestList"); if (!box) return;
  const sets = bcFilterCrestSets(bcState.crestFilter);
  const pages = Math.max(1, Math.ceil(sets.length / BC_CREST_PAGE_SIZE));
  bcState.crestPage = Math.max(0, Math.min(pages - 1, bcState.crestPage));
  const shown = sets.slice(bcState.crestPage * BC_CREST_PAGE_SIZE, (bcState.crestPage + 1) * BC_CREST_PAGE_SIZE);
  let html = "";
  if (!bcState.crestSets.length) html = '<p class="bc-note">No crest sets yet - create one below.</p>';
  else if (!sets.length) html = '<p class="bc-note">No crest set matches that filter.</p>';
  shown.forEach(s => {
    html += '<div class="bc-crest-set">' +
      '<span class="bc-thumb big"' + bcThumbStyle(s) + '></span>' +
      '<span style="flex:1"><span class="name">' + escapeHtml(s) + '</span><br><span class="files">data/crests/' + escapeHtml(s) + '/</span></span>' +
      '<button class="bc-x" title="Delete crest set" onclick="bcDeleteCrestSet(\'' + escapeHtml(s) + '\')">Delete</button>' +
      '</div>';
  });
  box.innerHTML = html;
  const info = document.getElementById("bcCrestPagerInfo");
  if (info) info.textContent = "Page " + (bcState.crestPage + 1) + " of " + pages + " (" + sets.length + " set" + (sets.length === 1 ? "" : "s") + ")";
  bcEnsurePreviews(shown);
}
function bcCrestPageGo(d){ bcState.crestPage += d; bcRenderCrestList(); }
function bcCrestFilterSet(v){ bcState.crestFilter = v; bcState.crestPage = 0; bcRenderCrestList(); }

// Reads the preview .png of each set not tried yet and fills in every thumbnail showing that set. The large crest
// is preferred because an imported ally set keeps the whole ally plus clan picture there.
const BC_PREVIEW_FILES = ["pledge_large_24x12.png", "pledge_16x12.png"];
async function bcEnsurePreviews(names){
  if (!bcState.crestsDir) return;
  for (const s of names){
    if (!s || s in bcState.crestPrev) continue;
    bcState.crestPrev[s] = null;
    try{
      const d = await bcState.crestsDir.getDirectoryHandle(s);
      for (const fn of BC_PREVIEW_FILES){
        try{ bcState.crestPrev[s] = URL.createObjectURL(await (await d.getFileHandle(fn)).getFile()); break; }catch(_){}
      }
    }catch(_){}
    const url = bcState.crestPrev[s];
    if (url) document.querySelectorAll(".bc-thumb[data-crest]").forEach(el => {
      if (el.dataset.crest === s) el.style.backgroundImage = 'url("' + url + '")';
    });
  }
}

/* ---------- popovers (themed; replace native selects) ---------- */
let bcPop = null;
function bcClosePopover(){
  if (!bcPop) return;
  document.removeEventListener("mousedown", bcPopOutside, true);
  bcPop.remove(); bcPop = null;
}
function bcPopOutside(e){
  if (bcPop && !bcPop.contains(e.target) && !(bcPop._anchor && bcPop._anchor.contains(e.target))) bcClosePopover();
}
function bcOpenPopover(anchor){
  bcClosePopover();
  const pop = document.createElement("div");
  pop.className = "bc-pop";
  document.body.appendChild(pop);
  const r = anchor.getBoundingClientRect();
  pop.style.left = (window.scrollX + r.left) + "px";
  pop.style.top = (window.scrollY + r.bottom + 4) + "px";
  pop.style.minWidth = Math.max(160, r.width) + "px";
  pop._anchor = anchor;
  bcPop = pop;
  setTimeout(() => document.addEventListener("mousedown", bcPopOutside, true), 0);
  return pop;
}

const BC_PICKER_PAGE_SIZE = 12;

function bcOpenCrestPicker(anchor, current, onPick){
  const pop = bcOpenPopover(anchor);
  let filter = "", page = Math.max(0, Math.floor(bcState.crestSets.indexOf(current) / BC_PICKER_PAGE_SIZE));
  const bar = document.createElement("div"); bar.className = "bc-pager";
  const search = document.createElement("input"); search.className = "bc-in"; search.placeholder = "Filter";
  const info = document.createElement("span"); info.className = "grow";
  const prev = document.createElement("button"); prev.type = "button"; prev.className = "btn btn-ghost btn-sm"; prev.textContent = "Prev";
  const next = document.createElement("button"); next.type = "button"; next.className = "btn btn-ghost btn-sm"; next.textContent = "Next";
  bar.appendChild(search); bar.appendChild(info); bar.appendChild(prev); bar.appendChild(next);
  const grid = document.createElement("div"); grid.className = "bc-crest-grid";
  const tile = (val, label) => {
    const b = document.createElement("button"); b.type = "button";
    b.className = "bc-crest-tile" + (val === current ? " sel" : "");
    const th = document.createElement("span"); th.className = "bc-thumb";
    if (val){ th.dataset.crest = val; const url = bcState.crestPrev[val]; if (url) th.style.backgroundImage = 'url("' + url + '")'; }
    const lb = document.createElement("span"); lb.className = "lbl"; lb.textContent = label != null ? label : val;
    b.appendChild(th); b.appendChild(lb);
    b.onclick = () => { bcClosePopover(); onPick(val); };
    grid.appendChild(b);
  };
  const draw = () => {
    const sets = bcFilterCrestSets(filter);
    const pages = Math.max(1, Math.ceil(sets.length / BC_PICKER_PAGE_SIZE));
    page = Math.max(0, Math.min(pages - 1, page));
    const shown = sets.slice(page * BC_PICKER_PAGE_SIZE, (page + 1) * BC_PICKER_PAGE_SIZE);
    grid.innerHTML = "";
    if (page === 0 && !filter) tile("", "(none)");
    shown.forEach(s => tile(s));
    info.textContent = (page + 1) + " / " + pages;
    prev.disabled = page === 0; next.disabled = page >= pages - 1;
    bcEnsurePreviews(shown);
  };
  search.oninput = () => { filter = search.value; page = 0; draw(); };
  prev.onclick = () => { page--; draw(); };
  next.onclick = () => { page++; draw(); };
  pop.appendChild(bar); pop.appendChild(grid);
  draw();
  search.focus();
}

function bcClanCrestPick(ev, i){
  if (!bcSafeGuard()) return;
  const c = bcClans()[i]; if (!c) return;
  bcOpenCrestPicker(ev.currentTarget, (c.attrs.crestSet || "").trim(), v => { c.attrs.crestSet = v; c.edited = true; bcRender(); refreshDirtyUI(); });
}
function bcAllyCrestPick(ev, i){
  if (!bcSafeGuard()) return;
  const a = bcAlliances()[i]; if (!a) return;
  bcOpenCrestPicker(ev.currentTarget, (a.attrs.crestSet || "").trim(), v => { a.attrs.crestSet = v; a.edited = true; bcRender(); refreshDirtyUI(); });
}

function bcAllyLeaderPick(ev, i){
  if (!bcSafeGuard()) return;
  const a = bcAlliances()[i]; if (!a) return;
  const pop = bcOpenPopover(ev.currentTarget);
  const menu = document.createElement("div"); menu.className = "bc-menu";
  const cur = (a.attrs.leader || "").trim();
  bcClans().forEach(c => {
    const k = (c.attrs.key || "").trim(); if (!k) return;
    const it = document.createElement("button"); it.type = "button";
    it.className = "bc-menu-it" + (k === cur ? " sel" : "");
    it.textContent = c.attrs.name || k;
    it.onclick = () => {
      bcClosePopover();
      a.attrs.leader = k; a.edited = true;
      a.members = a.members.filter(m => (m.attrs.clan || "").trim() !== k); // leader is a member implicitly
      bcRender(); refreshDirtyUI();
    };
    menu.appendChild(it);
  });
  pop.appendChild(menu);
}

function bcAllyMembersPick(ev, i){
  if (!bcSafeGuard()) return;
  const a = bcAlliances()[i]; if (!a) return;
  const pop = bcOpenPopover(ev.currentTarget);
  const menu = document.createElement("div"); menu.className = "bc-menu";
  const leader = (a.attrs.leader || "").trim();
  const memberSet = new Set(bcMemberKeys(a));
  let any = false;
  bcClans().forEach(c => {
    const k = (c.attrs.key || "").trim(); if (!k || k === leader) return;
    if (bcClanAllianceOf(k, a)) return; // already in another alliance -> not available (safeguard)
    any = true;
    const lab = document.createElement("label"); lab.className = "bc-menu-check";
    const cb = document.createElement("input"); cb.type = "checkbox"; cb.checked = memberSet.has(k);
    cb.onchange = () => { bcToggleMemberKey(a, k, cb.checked); bcUpdateMembersButton(i); };
    lab.appendChild(cb); lab.appendChild(document.createTextNode(" " + (c.attrs.name || k)));
    menu.appendChild(lab);
  });
  if (!any){
    const e = document.createElement("div"); e.className = "bc-menu-empty";
    e.textContent = "No clans are free to join - every other clan already belongs to an alliance.";
    menu.appendChild(e);
  }
  pop.appendChild(menu);
}
function bcToggleMemberKey(a, k, on){
  const has = bcMemberKeys(a).indexOf(k) >= 0;
  if (on && !has) a.members.push({ lead:[], indent:"\t\t", attrs:{ clan:k }, edited:true, raw:null });
  else if (!on && has) a.members = a.members.filter(m => (m.attrs.clan || "").trim() !== k);
  a.edited = true; refreshDirtyUI();
}
function bcUpdateMembersButton(i){
  const b = document.getElementById("bcMembersBtn" + i);
  if (b){ const lbl = b.querySelector(".lbl"); if (lbl) lbl.textContent = bcMembersLabel(bcAlliances()[i]); }
}

/* ---------- export / import (merge, never overwrite) ---------- */
function bcSettings(){ return bcState.doc ? bcState.doc.items.find(i => i.t === "settings") : null; }

function bcExport(){
  if (!bcState.doc) return;
  const s = bcSettings();
  const data = {
    version: 1,
    settings: s ? Object.assign({}, s.attrs) : {},
    clans: bcClans().map(c => ({ key:(c.attrs.key || "").trim(), name:c.attrs.name || "", level:c.attrs.level || "5", crestSet:c.attrs.crestSet || "" })),
    alliances: bcAlliances().map(a => ({ name:a.attrs.name || "", leader:(a.attrs.leader || "").trim(), crestSet:a.attrs.crestSet || "", members:bcMemberKeys(a) }))
  };
  downloadText("botclans-setup.json", JSON.stringify(data, null, 2));
  toast("Exported " + data.clans.length + " clan(s) and " + data.alliances.length + " alliance(s).");
}

function bcImportPick(input){ const f = input.files[0]; if (f) bcImportFile(f); input.value = ""; }

async function bcImportFile(file){
  if (!bcSafeGuard()) return;
  let data;
  try{ data = JSON.parse(await file.text()); }catch(_){ toast("That isn't a valid setup file.", true); return; }
  if (!data || !Array.isArray(data.clans)){ toast("Setup file has no clans.", true); return; }

  const items = bcState.doc.items;
  const haveKey = new Set(bcClans().map(c => (c.attrs.key || "").trim()));
  const haveClanName = new Set(bcClans().map(c => (c.attrs.name || "").trim().toLowerCase()));
  const haveAllyName = new Set(bcAlliances().map(a => (a.attrs.name || "").trim().toLowerCase()));
  let addC = 0, skipC = 0, addA = 0, skipA = 0;

  data.clans.forEach(c => {
    const key = String(c.key || "").trim();
    const nm = String(c.name || key).trim();
    if (!key || haveKey.has(key) || haveClanName.has(nm.toLowerCase())){ skipC++; return; } // never overwrite an existing clan
    const item = { t:"clan", lead:[], indent:"\t",
      attrs:{ key, name:nm, level:String(c.level || "5"), crestSet:String(c.crestSet || key) }, edited:true, raw:null };
    const clans = bcClans(); let at;
    if (clans.length) at = items.indexOf(clans[clans.length - 1]) + 1;
    else { const s = items.find(x => x.t === "settings"); at = s ? items.indexOf(s) + 1 : 1; }
    items.splice(at, 0, item);
    haveKey.add(key); haveClanName.add(nm.toLowerCase()); addC++;
  });

  (Array.isArray(data.alliances) ? data.alliances : []).forEach(al => {
    const name = String(al.name || "").trim();
    const leader = String(al.leader || "").trim();
    if (!name || haveAllyName.has(name.toLowerCase())){ skipA++; return; }         // never overwrite an existing alliance
    if (!leader || !haveKey.has(leader) || bcClanAllianceOf(leader, null)){ skipA++; return; } // leader must exist and be free
    const members = [];
    (Array.isArray(al.members) ? al.members : []).forEach(mk => {
      mk = String(mk || "").trim();
      if (mk && mk !== leader && haveKey.has(mk) && !bcClanAllianceOf(mk, null) && members.indexOf(mk) < 0) members.push(mk);
    });
    const item = { t:"alliance", lead:[], indent:"\t", openRaw:null,
      attrs:{ name, leader, crestSet:String(al.crestSet || leader) }, edited:true,
      members: members.map(mk => ({ lead:[], indent:"\t\t", attrs:{ clan:mk }, edited:true, raw:null })),
      trail:[], closeRaw:null, selfClose:false };
    let at = items.findIndex(x => x.t === "raw" && x.text.trim() === "</list>");
    if (at < 0) at = items.length;
    if (at > 0 && !(items[at-1].t === "raw" && items[at-1].text.trim() === "")){ items.splice(at, 0, { t:"raw", text:"" }); at++; }
    items.splice(at, 0, item);
    haveAllyName.add(name.toLowerCase()); addA++;
  });

  bcRender(); refreshDirtyUI();
  toast("Imported " + addC + " clan(s), " + addA + " alliance(s). Skipped " + skipC + " clan(s), " + skipA + " alliance(s) (duplicates or conflicts).");
}

/* ---------- crest importer (image -> DDS/DXT1, all client-side) ---------- */
function bcRgb565(r,g,b){ return ((r>>3)<<11)|((g>>2)<<5)|(b>>3); }
function bc565rgb(c){ const r=(c>>11)&31,g=(c>>5)&63,b=c&31; return [(r<<3)|(r>>2),(g<<2)|(g>>4),(b<<3)|(b>>2)]; }
function bcEncBlock(px){ // px: 16 [r,g,b] in 4x4 row-major order -> 8 bytes
  let rmax=0,gmax=0,bmax=0,rmin=255,gmin=255,bmin=255;
  for (const p of px){ if(p[0]>rmax)rmax=p[0]; if(p[1]>gmax)gmax=p[1]; if(p[2]>bmax)bmax=p[2];
    if(p[0]<rmin)rmin=p[0]; if(p[1]<gmin)gmin=p[1]; if(p[2]<bmin)bmin=p[2]; }
  let c0=bcRgb565(rmax,gmax,bmax), c1=bcRgb565(rmin,gmin,bmin);
  if (c0===c1){ if(c0>0)c1=c0-1; else c0=1; } else if (c0<c1){ const t=c0;c0=c1;c1=t; }
  const p0=bc565rgb(c0),p1=bc565rgb(c1);
  const p2=[(2*p0[0]+p1[0])/3|0,(2*p0[1]+p1[1])/3|0,(2*p0[2]+p1[2])/3|0];
  const p3=[(p0[0]+2*p1[0])/3|0,(p0[1]+2*p1[1])/3|0,(p0[2]+2*p1[2])/3|0];
  const pal=[p0,p1,p2,p3];
  let idx=0;
  for (let i=0;i<16;i++){ const q=px[i]; let bj=0,bd=1e9;
    for (let j=0;j<4;j++){ const pj=pal[j]; const d=(q[0]-pj[0])**2+(q[1]-pj[1])**2+(q[2]-pj[2])**2; if(d<bd){bd=d;bj=j;} }
    idx|=bj<<(2*i); }
  return [c0&255,(c0>>8)&255,c1&255,(c1>>8)&255,idx&255,(idx>>8)&255,(idx>>16)&255,(idx>>>24)&255];
}
function bcEncodeDxt1(data,w,h){ // data: RGBA Uint8ClampedArray
  const out=[]; const at=(x,y)=>{ const o=(y*w+x)*4; return [data[o],data[o+1],data[o+2]]; };
  for (let by=0;by<h;by+=4) for (let bx=0;bx<w;bx+=4){ const blk=[];
    for (let y=0;y<4;y++) for (let x=0;x<4;x++) blk.push(at(bx+x,by+y));
    out.push(...bcEncBlock(blk)); }
  return new Uint8Array(out);
}
function bcBuildDds(dxt1,w,h){
  const head=new Uint8Array(128); const dv=new DataView(head.buffer);
  head.set([0x44,0x44,0x53,0x20],0);        // "DDS "
  dv.setUint32(4,124,true); dv.setUint32(8,0x81007,true);
  dv.setUint32(12,h,true); dv.setUint32(16,w,true); dv.setUint32(20,dxt1.length,true);
  dv.setUint32(76,32,true); dv.setUint32(80,0x4,true);
  head.set([0x44,0x58,0x54,0x31],84);        // "DXT1"
  dv.setUint32(108,0x1000,true);
  const out=new Uint8Array(128+dxt1.length); out.set(head,0); out.set(dxt1,128); return out;
}
// pledge/ally/large: crest dims, then power-of-two padded dims, then the wire cap (0 = uncapped).
const BC_CREST_SPECS = [
  { file:"pledge_16x12",       w:16, h:12, pw:16, ph:16, max:256 },
  { file:"ally_8x12",          w:8,  h:12, pw:8,  ph:16, max:192 },
  { file:"pledge_large_24x12", w:24, h:12, pw:32, ph:16, max:0 }
];

async function bcWriteFile(dir, name, blob){
  const fh = await dir.getFileHandle(name, { create:true });
  const w = await fh.createWritable(); await w.write(blob); await w.close();
}

async function bcMakeCrest(setDir, spec, bmp){
  // 1) scale the source to the crest's display size, save it as the editable .png source.
  const sc = document.createElement("canvas"); sc.width = spec.w; sc.height = spec.h;
  const sctx = sc.getContext("2d"); sctx.imageSmoothingEnabled = true;
  sctx.drawImage(bmp, 0, 0, spec.w, spec.h);
  const pngBlob = await new Promise(r => sc.toBlob(r, "image/png"));
  await bcWriteFile(setDir, spec.file + ".png", pngBlob);
  await bcWriteDds(setDir, spec, sc);
}

async function bcWriteDds(setDir, spec, sc){
  // Pad to power-of-two (client requirement), then DXT1-encode. The client draws only the BOTTOM spec.h rows
  // of the padded texture, so the art goes at the bottom and the plain black padding on top.
  const top = spec.ph - spec.h;
  const pc = document.createElement("canvas"); pc.width = spec.pw; pc.height = spec.ph;
  const pctx = pc.getContext("2d"); pctx.imageSmoothingEnabled = false;
  pctx.fillStyle = "#000"; pctx.fillRect(0, 0, spec.pw, spec.ph);
  pctx.drawImage(sc, 0, top);
  const id = pctx.getImageData(0, 0, spec.pw, spec.ph).data;
  const dds = bcBuildDds(bcEncodeDxt1(id, spec.pw, spec.ph), spec.pw, spec.ph);
  if (spec.max && dds.length > spec.max) throw new Error(spec.file + ".dds is " + dds.length + " bytes (max " + spec.max + ")");
  await bcWriteFile(setDir, spec.file + ".dds", new Blob([dds]));
}

async function bcCreateCrestSetFromForm(){
  if (!bcState.dataDir){ toast("Open the data folder first.", true); return; }
  const name = (document.getElementById("bcNewSetName").value || "").trim();
  const file = document.getElementById("bcNewSetFile").files[0];
  if (!name || /[\\/]/.test(name)){ toast("Enter a valid crest set name (no slashes).", true); return; }
  if (!file){ toast("Pick a source image.", true); return; }
  try{
    const crests = await bcState.dataDir.getDirectoryHandle("crests", { create:true });
    const setDir = await crests.getDirectoryHandle(name, { create:true });
    const bmp = await createImageBitmap(file);
    for (const spec of BC_CREST_SPECS) await bcMakeCrest(setDir, spec, bmp);
    bmp.close && bmp.close();
    await bcScanCrestSets();
    bcRender();
    toast('Crest set "' + name + '" written (pledge, ally, large). Restart the server to see it.');
  }catch(err){ console.error(err); toast("Couldn't write crest set: " + (err && err.message || err), true); }
}

async function bcDeleteCrestSet(name){
  if (!bcState.dataDir) return;
  if (!confirm('Delete crest set "' + name + '" and all its files?')) return;
  try{
    const crests = await bcState.dataDir.getDirectoryHandle("crests");
    await crests.removeEntry(name, { recursive:true });
    await bcScanCrestSets(); bcRender();
    toast('Crest set "' + name + '" deleted.');
  }catch(err){ console.error(err); toast("Couldn't delete crest set: " + (err && err.message || err), true); }
}

async function bcScanCrestSets(){
  Object.values(bcState.crestPrev).forEach(u => { if (u) URL.revokeObjectURL(u); });
  bcState.crestSets = []; bcState.crestPrev = {}; bcState.crestsDir = null;
  try{
    const crests = await bcState.dataDir.getDirectoryHandle("crests");
    for await (const e of crests.values()) if (e.kind === "directory") bcState.crestSets.push(e.name);
    bcState.crestSets.sort((a,b) => a.localeCompare(b));
    bcState.crestsDir = crests;
  }catch(_){}
}

/* ---------- folder open / load / save ---------- */
async function bcResolveDataDir(dir){
  const probe = async d => { try{ await d.getFileHandle(BC_FILE); return true; }catch(_){ return false; } };
  if (await probe(dir)) return dir;
  for (const hop of [["data"],["game","data"]]){
    try{ let d = dir; for (const p of hop) d = await d.getDirectoryHandle(p); if (await probe(d)) return d; }catch(_){}
  }
  return null;
}

async function bcPickDataFolder(){
  if (!FS_OK) return;
  try{
    const dir = await window.showDirectoryPicker({ id:"l2admin-data", mode:"readwrite" });
    await bcLoadData(dir);
  }catch(err){ if (err && err.name === "AbortError") return; console.error(err); toast("Couldn't open that folder.", true); }
}

async function bcLoadData(dir){
  const data = await bcResolveDataDir(dir);
  if (!data){ toast("No " + BC_FILE + " in that folder - pick your server's game/data directory.", true); return; }
  bcState.loading = true; bcProgress("Reading " + BC_FILE + "...");
  try{
    bcState.dataDir = data;
    // This path is only reachable in a Chromium/writable context (the folder came from a readwrite picker,
    // or was shared from the playstyle tab). Mark FS mode so saves write in place, not download.
    if (state.mode == null) state.mode = "fs";
    bcState.fileHandle = await data.getFileHandle(BC_FILE);
    const text = await (await bcState.fileHandle.getFile()).text();
    bcState.original = text;
    bcState.doc = bcParse(text);
    bcState.safe = bcRoundTripOk();
    await bcScanCrestSets();
    try{ await idbSet("data-dir", dir); }catch(_){}
    if (!bcState.safe) toast("This " + BC_FILE + " has formatting the editor can't reproduce - editing is disabled.", true);
  }catch(err){ console.error(err); toast("Couldn't read " + BC_FILE + ": " + (err && err.message || err), true); bcState.doc = null; }
  finally{ bcState.loading = false; bcRender(); refreshDirtyUI(); }
}

async function bcInitRemembered(){
  if (!FS_OK) return;
  try{
    const dir = await idbGet("data-dir");
    if (!dir) return;
    bcState.rememberedDir = dir;
    bcState.rememberedOk = (await dir.queryPermission({ mode:"readwrite" })) === "granted";
  }catch(_){}
}

async function bcReopenRemembered(){
  const dir = bcState.rememberedDir;
  if (!dir){ bcPickDataFolder(); return; }
  try{
    if ((await dir.requestPermission({ mode:"readwrite" })) !== "granted"){ toast("Write access was not granted. Pick the folder again.", true); return; }
    await bcLoadData(dir);
  }catch(err){ console.error(err); bcPickDataFolder(); }
}

async function bcSave(){
  if (!bcDirty()) return;
  if (!bcState.safe) throw new Error("round-trip guard active - refusing to write " + BC_FILE);
  const text = bcSerialize(bcState.doc);
  if (bcState.fileHandle && state.mode !== "download"){
    const w = await bcState.fileHandle.createWritable(); await w.write(text); await w.close();
  } else {
    downloadText(BC_FILE, text);
  }
  bcState.original = text;
}

