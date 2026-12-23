/*
 * webview-shim.js - lets tools/l2admin/native-bridge.js run in a normal browser on Linux.
 *
 * On Windows the config editor runs inside a WebView2 window and native-bridge.js talks to the
 * launcher through chrome.webview.postMessage. Linux has no WebView2, so the Linux launcher
 * serves the editor from a small local web server and opens it in the player's browser. This
 * file provides the same chrome.webview shape over fetch(): every message is POSTed to the
 * launcher and its JSON answer comes back as a 'message' event. native-bridge.js and index.html
 * stay exactly as they are.
 *
 * The launcher fills in __LW_TOKEN__ with a secret for this run. The server accepts a request
 * only with that secret, from this computer.
 */
(function (global) {
  'use strict';
  var token = '__LW_TOKEN__';
  var listeners = [];

  function deliver(data) {
    for (var i = 0; i < listeners.length; i++) {
      try { listeners[i]({ data: data }); } catch (e) { console.error(e); }
    }
  }

  var webview = {
    postMessage: function (msg) {
      fetch('bridge', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json', 'X-LW-Token': token },
        body: JSON.stringify(msg)
      })
        .then(function (r) { return r.json(); })
        .then(deliver)
        .catch(function (err) {
          deliver({ rid: msg && msg.rid, ok: false, name: 'NetworkError',
            error: 'The launcher is not answering. Is it still open? (' + err + ')' });
        });
    },
    addEventListener: function (type, fn) { if (type === 'message') listeners.push(fn); },
    removeEventListener: function (type, fn) {
      var i = listeners.indexOf(fn);
      if (i >= 0) listeners.splice(i, 1);
    }
  };

  global.chrome = global.chrome || {};
  global.chrome.webview = webview;
})(window);
