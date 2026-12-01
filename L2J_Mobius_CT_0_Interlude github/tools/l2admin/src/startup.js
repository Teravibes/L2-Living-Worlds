// Open/refresh the Population tab: build its DOM once, hand it the shared
// game/data handle, mount, then size the canvas now that it is visible.
function fpcOpenTab(){
  const root = document.getElementById('fpcRoot');
  if (!root) return;
  if (!root.dataset.built){ root.innerHTML = FPC_APP_HTML; root.dataset.built = '1'; }
  window.__fpcDataDir = (psState && psState.dataDir) || (bcState && bcState.dataDir) ||
    (psState && psState.rememberedOk && psState.rememberedDir) ||
    (bcState && bcState.rememberedOk && bcState.rememberedDir) || null;
  window.__fpcGameDir = rememberedDir || null; // the picked game folder: the bot navigation layers read modules/living-population/data
  fpcMount();
  if (window.__bnavLoad && window.__bnavDir !== window.__fpcGameDir){ window.__bnavDir = window.__fpcGameDir; window.__bnavLoad(); }
  if (window.__fpcSyncFieldSwitch) window.__fpcSyncFieldSwitch(); // the folder may have been picked since the tab was built
  // Raid-boss scaling now lives in its own NPC.ini config tab, so drop that mode here.
  const rb = root.querySelector('#modeRaid'); if (rb) rb.style.display = 'none';
  // Folder opening is l2admin's job; once game/data is wired the tab's own picker is redundant.
  const ob = root.querySelector('#openFolder');
  if (ob) ob.style.display = window.__fpcDataDir ? 'none' : '';
  if (window.__fpcResize){ try{ window.__fpcResize(); }catch(_){} }
}

// --- Desktop app (WebView2) integration -----------------------------------
// When l2admin runs inside the desktop host instead of a browser, the host has
// already injected native-bridge.js and stamped the server's game folder onto
// window.__l2native.gameDir. Open that folder here with no click and no folder
// picker: loadFromHandle reads the config panels and, through wireDataTabs,
// wires the Phantom Playstyles, Bot Clans and Population tabs from the same
// folder. In a normal browser __l2native is undefined and nothing changes.
if (window.__l2native && typeof window.__l2native.openGameDir === "function"){
  window.__l2native.openGameDir(loadFromHandle);
}
