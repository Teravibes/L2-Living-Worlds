/* ============================================================
 * utils
 * ============================================================ */
function toggleTheme(){
  const next = document.documentElement.getAttribute("data-theme") === "light" ? "dark" : "light";
  document.documentElement.setAttribute("data-theme", next);
  try{ localStorage.setItem("l2admin-theme", next); }catch(_){}
}
function downloadText(name, text){
  const blob = new Blob([text], { type:"text/plain" });
  const a = document.createElement("a");
  a.href = URL.createObjectURL(blob);
  a.download = name;
  a.click();
  setTimeout(() => URL.revokeObjectURL(a.href), 1500);
}
function escapeHtml(s){ return String(s).replace(/[&<>"']/g, c => ({"&":"&amp;","<":"&lt;",">":"&gt;",'"':"&quot;","'":"&#39;"}[c])); }
let toastTimer = null;
function toast(msg, err){
  const el = document.getElementById("toast");
  el.textContent = msg;
  el.classList.toggle("err", !!err);
  el.classList.add("show");
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => el.classList.remove("show"), 4200);
}

// warn before leaving with unsaved changes
window.addEventListener("beforeunload", (e) => {
  if (dirtyFiles().length || psDirty() || bcDirty()){ e.preventDefault(); e.returnValue = ""; }
});

// compatibility hint on the empty state
if (!FS_OK){
  const n = document.getElementById("compatNote");
  n.classList.remove("hidden");
  n.innerHTML = "Your browser can't write files directly (best in Chrome / Edge / Brave). " +
    "You can still load .ini files here and download the edited versions to copy back.";
  document.getElementById("openBtn").textContent = "Load config files";
} else {
  // Restore the last-used folders (auto-load if still permitted, else a one-click reopen).
  initRemembered();
  psInitRemembered();
  bcInitRemembered();
}

