/* ============================================================
 * Folder loading (File System Access API)
 * ============================================================ */
/* ---------- remember the chosen folder across visits (IndexedDB) ---------- */
// A FileSystemDirectoryHandle is structured-cloneable, so it can be stored in IndexedDB and
// reopened next time. The browser still needs one user gesture to re-grant write access after a
// reload, so on return we either auto-load (permission still granted) or offer a one-click reopen.
function idbReq(mode, fn){
  return new Promise((res, rej) => {
    const open = indexedDB.open("l2admin", 1);
    open.onupgradeneeded = () => open.result.createObjectStore("kv");
    open.onerror = () => rej(open.error);
    open.onsuccess = () => {
      try{
        const tx = open.result.transaction("kv", mode);
        const r = fn(tx.objectStore("kv"));
        tx.oncomplete = () => res(r && r.result);
        tx.onerror = () => rej(tx.error);
      }catch(e){ rej(e); }   // e.g. a non-cloneable value on put -> reject, never hang
    };
  });
}
const idbGet = key => idbReq("readonly",  s => s.get(key)).catch(() => null);
const idbSet = (key, val) => idbReq("readwrite", s => s.put(val, key)).catch(() => {});
const idbDel = key => idbReq("readwrite", s => s.delete(key)).catch(() => {});
let rememberedDir = null;

async function pickFolder(){
  if (!FS_OK){ startDownloadMode(); return; }
  try{
    // The `id` makes the browser reopen the picker at the last-used location for this app.
    const dir = await window.showDirectoryPicker({ id:"l2admin-config", mode:"readwrite" });
    await loadFromHandle(dir);
  }catch(err){
    if (err && err.name === "AbortError") return;
    console.error(err);
    toast("Direct folder access was blocked - loading in file mode instead.", true);
    startDownloadMode();
  }
}

// Walk down from a picked handle to a named subfolder (e.g. root -> "config"). psGetDir is hoisted.
async function subDir(root, ...path){ let d = root; for (const p of path) d = await d.getDirectoryHandle(p); return d; }

// Find the folder that directly holds the .ini files. Accepts the config folder itself, the parent
// `game` folder, or the pack root - so one pick of `game` covers both config and data.
async function resolveConfigDir(root){
  const hasIni = async d => { try{ for await (const e of d.values()){ if (e.kind === "file" && e.name.toLowerCase().endsWith(".ini")) return true; } }catch(_){} return false; };
  if (await hasIni(root)) return root;
  for (const hop of [["config"], ["game", "config"]]){
    try{ const d = await subDir(root, ...hop); if (await hasIni(d)) return d; }catch(_){}
  }
  return null;
}

// Find game/data from the same picked handle. Identified by its always-present `stats` subfolder, so it
// works whether or not a given XML file exists. Accepts data itself, `game`, or the pack root.
async function resolveGameDataDir(root){
  const isData = async d => { try{ await d.getDirectoryHandle("stats"); return true; }catch(_){ return false; } };
  if (await isData(root)) return root;
  for (const hop of [["data"], ["game", "data"]]){
    try{ const d = await subDir(root, ...hop); if (await isData(d)) return d; }catch(_){}
  }
  return null;
}

// After the game folder is granted, wire the data-backed tabs (Phantom Playstyles, Bot Clans) to
// game/data from the same handle - so there is no separate "Open data folder" step. A child directory
// inherits the parent's read/write grant, so this needs no extra permission prompt. The heavy indexing
// still happens lazily, the first time each tab is opened (their existing auto-load path).
async function wireDataTabs(root){
  let data = null;
  try{ data = await resolveGameDataDir(root); }catch(_){}
  if (!data) return false;
  psState.rememberedDir = data; psState.rememberedOk = true;
  bcState.rememberedDir = data; bcState.rememberedOk = true;
  try{ await idbSet("data-dir", data); }catch(_){}
  return true;
}

// Scan + show a directory handle, and remember it for next time. `picked` may be the game folder, the
// pack root, or the config folder itself; config and data are resolved from it.
async function loadFromHandle(picked){
  state.mode = "fs";
  state.files = {};
  const configDir = await resolveConfigDir(picked);
  if (!configDir){
    toast("No .ini files found. Pick your server's game folder (the one holding config and data).", true);
    return;
  }
  state.dirHandle = configDir;
  await scanDir(configDir, "");
  await lpLoadModuleIni(picked);
  if (Object.keys(state.files).length === 0){
    toast("No .ini files found. Pick your server's game folder (the one holding config and data).", true);
    return;
  }
  rememberedDir = picked;
  try{ await idbSet("config-dir", picked); }catch(_){}
  await wireDataTabs(picked);   // auto-load the data tabs from game/data next to config
  afterLoad(picked.name);
}

// One-click reopen of the remembered folder (asks for write permission via the click gesture).
async function reopenRemembered(){
  if (!rememberedDir){ pickFolder(); return; }
  try{
    if ((await rememberedDir.requestPermission({ mode:"readwrite" })) !== "granted"){
      toast("Write access was not granted. Pick the folder again.", true);
      return;
    }
    await loadFromHandle(rememberedDir);
  }catch(err){
    console.error(err);
    toast("Couldn't reopen the saved folder - please pick it again.", true);
    try{ await idbDel("config-dir"); }catch(_){}
    pickFolder();
  }
}

// On startup: if a folder was remembered, auto-load it (or offer a one-click reopen).
async function initRemembered(){
  if (!FS_OK) return;
  let dir;
  try{ dir = await idbGet("config-dir"); }catch(_){ return; }
  if (!dir) return;
  rememberedDir = dir;
  let perm = "prompt";
  try{ perm = await dir.queryPermission({ mode:"readwrite" }); }catch(_){}
  if (perm === "granted"){
    try{ await loadFromHandle(dir); return; }
    catch(e){ console.warn(e); try{ await idbDel("config-dir"); }catch(_){} return; }
  }
  // Permission needs a gesture -> present a one-click reopen instead of re-navigating the picker.
  const big = document.getElementById("reopenBtnBig");
  big.textContent = "Reopen " + dir.name;
  big.classList.remove("hidden");
  const open = document.getElementById("openBtn");
  open.className = "btn btn-ghost";
  open.textContent = "Pick a different folder";
  const hint = document.getElementById("rememberHint");
  hint.textContent = "Your last folder is remembered - reopening it just needs one click to confirm write access.";
  hint.classList.remove("hidden");
}

// Scan the config dir and one level of subdirectories (covers config/ and config/Custom/).
async function scanDir(dir, prefix){
  for await (const entry of dir.values()){
    if (entry.kind === "file" && entry.name.toLowerCase().endsWith(".ini")){
      const file = await entry.getFile();
      const text = await file.text();
      const parsed = parseIni(text);
      const rel = prefix ? (prefix + "/" + entry.name) : entry.name;
      if (!state.files[entry.name] || rel.length < state.files[entry.name].relPath.length){
        state.files[entry.name] = { relPath:rel, fileHandle:entry, lines:parsed.lines,
          keyIndex:parsed.keyIndex, original:text.replace(/\r\n/g,"\n"), dirty:false };
      }
    } else if (entry.kind === "directory" && prefix === ""){
      try{ await scanDir(entry, entry.name); }catch(_){}
    }
  }
}

// The Living Population settings live in the module's own folder (game/modules/living-population/config), not in
// config/, so they are loaded on their own under a key no config file can have.
const LP_MODULE_FILE = "living-population/module.ini";
// The living clans have their own file next to it (clans.ini).
const LP_CLANS_FILE = "living-population/clans.ini";
async function lpLoadModuleIni(picked){
  let found = false;
  for (const name of ["module.ini", "clans.ini"]){
    for (const hop of [["modules", "living-population", "config"], ["game", "modules", "living-population", "config"]]){
      try{
        const dir = await subDir(picked, ...hop);
        const fh = await dir.getFileHandle(name);
        const text = await (await fh.getFile()).text();
        const parsed = parseIni(text);
        state.files["living-population/" + name] = { relPath:"modules/living-population/config/" + name, fileHandle:fh, lines:parsed.lines,
          keyIndex:parsed.keyIndex, original:text.replace(/\r\n/g,"\n"), dirty:false };
        if (name === "module.ini") found = true;
        break;
      }catch(_){}
    }
  }
  return found;
}

/* ---------- Download fallback (no FS API) ---------- */
function startDownloadMode(){
  state.mode = "download";
  const inp = document.createElement("input");
  inp.type = "file"; inp.accept = ".ini"; inp.multiple = true;
  inp.onchange = async () => {
    state.files = {};
    for (const file of inp.files){
      const text = await file.text();
      const parsed = parseIni(text);
      state.files[file.name] = { relPath:file.name, fileHandle:null, lines:parsed.lines,
        keyIndex:parsed.keyIndex, original:text.replace(/\r\n/g,"\n"), dirty:false };
    }
    if (Object.keys(state.files).length) afterLoad("(uploaded files)");
  };
  inp.click();
}

function afterLoad(name){
  document.getElementById("empty").classList.add("hidden");
  document.getElementById("editor").classList.remove("hidden");
  const pill = document.getElementById("folderPill");
  pill.classList.remove("hidden");
  pill.innerHTML = "Editing: <b>" + escapeHtml(name) + "</b>";
  document.getElementById("reopenBtn").classList.remove("hidden");
  document.getElementById("searchBtn").classList.remove("hidden");
  document.getElementById("menuBtn").classList.remove("hidden");
  wireShell();
  buildTabs();
  refreshDirtyUI();
  if (window.__bnavPendingZone) openTab("__fpc"); // a #navzone= link from the zone review page
  else wzMaybeAutoOpen();                          // first time setup guide, fresh installs only
}

