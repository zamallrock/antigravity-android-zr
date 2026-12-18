(function () {
  'use strict';
  if (window.__zrBridgeLoaded) return;
  window.__zrBridgeLoaded = true;

  var listeners = [];
  var updaterState = { type: 'idle' };
  var dismissedVersion = null;
  var catalogPromise = null;

  function readNativeState() {
    try {
      if (window.Android && typeof window.Android.getUpdateStateJson === 'function') {
        var raw = window.Android.getUpdateStateJson();
        if (raw) {
          var parsed = JSON.parse(raw);
          if (parsed && typeof parsed.type === 'string') {
            updaterState = parsed;
          }
        }
      }
    } catch (_) {}
    return updaterState;
  }

  window.__zrUpdater = {
    getState: function () {
      return readNativeState();
    },
    check: function (manual) {
      try {
        if (window.Android && typeof window.Android.checkForAppUpdates === 'function') {
          window.Android.checkForAppUpdates(manual !== false);
        }
      } catch (_) {}
    },
    apply: function () {
      try {
        if (window.Android && typeof window.Android.applyAppUpdate === 'function') {
          window.Android.applyAppUpdate();
        }
      } catch (_) {}
    },
    getInstalledVersion: function () {
      try {
        if (window.Android && typeof window.Android.getAppVersion === 'function') {
          var v = window.Android.getAppVersion();
          if (v) return String(v);
        }
      } catch (_) {}
      return (window.__APP_CONFIG__ && window.__APP_CONFIG__.zrAppVersion) || '';
    },
  };

  function isDesktopUpdateButtonVisible() {
    var btn = document.querySelector('[data-testid="app-update-button"]');
    if (!btn || btn.offsetWidth <= 0 || btn.offsetHeight <= 0) return false;
    var st = window.getComputedStyle(btn);
    return st && st.display !== 'none' && st.visibility !== 'hidden' && st.opacity !== '0';
  }

  function renderUpdateBanner() {
    if (!document.body) return;
    var existing = document.getElementById('zr-update-banner');
    var readyVer =
      updaterState && updaterState.type === 'ready' && updaterState.update && updaterState.update.version
        ? String(updaterState.update.version)
        : '';

    if (!readyVer || dismissedVersion === readyVer || isDesktopUpdateButtonVisible()) {
      if (existing && existing.parentNode) existing.parentNode.removeChild(existing);
      return;
    }

    if (!existing) {
      existing = document.createElement('div');
      existing.id = 'zr-update-banner';
      existing.setAttribute('role', 'status');
      existing.setAttribute('aria-live', 'polite');
      existing.style.cssText =
        'position:fixed;top:52px;left:12px;right:12px;max-width:440px;margin:0 auto;z-index:9999;' +
        'background:#161B22;color:#F0F6FC;border:1px solid #30363D;border-radius:10px;' +
        'padding:10px 12px;display:flex;align-items:center;justify-content:space-between;gap:10px;' +
        'font-family:system-ui,-apple-system,sans-serif;box-shadow:0 6px 20px rgba(0,0,0,0.45);';

      var info = document.createElement('div');
      info.style.cssText = 'display:flex;flex-direction:column;min-width:0;flex:1;';

      var title = document.createElement('span');
      title.id = 'zr-update-banner-title';
      title.style.cssText = 'font-size:13px;font-weight:600;color:#F0F6FC;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;';

      var sub = document.createElement('span');
      sub.style.cssText = 'font-size:12px;color:#9BA4B5;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;';
      sub.textContent = 'Verified APK ready. Keeps all chats and settings.';

      info.appendChild(title);
      info.appendChild(sub);

      var actions = document.createElement('div');
      actions.style.cssText = 'display:flex;align-items:center;gap:6px;flex-shrink:0;';

      var updateBtn = document.createElement('button');
      updateBtn.type = 'button';
      updateBtn.textContent = 'Update';
      updateBtn.style.cssText =
        'min-height:44px;padding:0 14px;background:#38BDF8;color:#0E1117;border:none;' +
        'border-radius:8px;font-size:13px;font-weight:700;cursor:pointer;';
      updateBtn.addEventListener('click', function () {
        window.electronUpdater.applyUpdate();
      });

      var closeBtn = document.createElement('button');
      closeBtn.type = 'button';
      closeBtn.setAttribute('aria-label', 'Dismiss update notice');
      closeBtn.textContent = '\u2715';
      closeBtn.style.cssText =
        'min-width:44px;min-height:44px;background:transparent;color:#9BA4B5;border:1px solid #30363D;' +
        'border-radius:8px;font-size:15px;cursor:pointer;';
      closeBtn.addEventListener('click', function () {
        dismissedVersion = readyVer;
        if (existing.parentNode) existing.parentNode.removeChild(existing);
      });

      actions.appendChild(updateBtn);
      actions.appendChild(closeBtn);
      existing.appendChild(info);
      existing.appendChild(actions);
      document.body.appendChild(existing);
    }

    var titleNode = document.getElementById('zr-update-banner-title');
    if (titleNode) titleNode.textContent = 'Antigravity ZR v' + readyVer + ' ready';
  }

  document.addEventListener('keydown', function (ev) {
    if (ev.key === 'Escape') {
      var banner = document.getElementById('zr-update-banner');
      if (banner && banner.parentNode) {
        dismissedVersion = updaterState && updaterState.update ? String(updaterState.update.version) : 'dismissed';
        banner.parentNode.removeChild(banner);
      }
    }
  });

  window.__zrOnUpdaterState = function (nextState) {
    try {
      var parsed = typeof nextState === 'string' ? JSON.parse(nextState) : nextState;
      if (!parsed || typeof parsed.type !== 'string') return;
      updaterState = parsed;
      var snap = listeners.slice();
      for (var i = 0; i < snap.length; i++) {
        try {
          snap[i](parsed);
        } catch (_) {}
      }
      renderUpdateBanner();
      try {
        window.dispatchEvent(new CustomEvent('zr:updater-state', { detail: parsed }));
      } catch (_) {}
    } catch (_) {}
  };

  window.electronUpdater = {
    onStateChanged: function (cb) {
      if (typeof cb !== 'function') return function () {};
      listeners.push(cb);
      var cur = readNativeState();
      if (cur && cur.type && cur.type !== 'idle') {
        Promise.resolve().then(function () {
          try {
            cb(cur);
          } catch (_) {}
        });
      }
      renderUpdateBanner();
      return function () {
        var idx = listeners.indexOf(cb);
        if (idx >= 0) listeners.splice(idx, 1);
      };
    },
    getState: function () {
      var st = readNativeState();
      renderUpdateBanner();
      return Promise.resolve(st);
    },
    checkForUpdates: function () {
      if (window.Android && typeof window.Android.checkForAppUpdates === 'function') {
        window.Android.checkForAppUpdates(true);
      }
      return Promise.resolve();
    },
    applyUpdate: function () {
      if (window.Android && typeof window.Android.applyAppUpdate === 'function') {
        window.Android.applyAppUpdate();
      }
      return Promise.resolve();
    },
    quitAndInstall: function () {
      return window.electronUpdater.applyUpdate();
    },
  };

  // Expose helper API for manual updates and backups from console or injected controls.
  window.zrTools = Object.freeze({
    checkUpdates: function () {
      return window.electronUpdater.checkForUpdates();
    },
    exportBackup: function () {
      return window.Android ? JSON.parse(window.Android.exportBackup()) : { ok: false };
    },
    restoreBackup: function () {
      if (window.Android) window.Android.requestRestoreBackup();
    },
    relaunch: function () {
      if (window.Android) window.Android.relaunchApp();
    },
  });

  var origFetch = window.fetch ? window.fetch.bind(window) : null;

  // Load ZR Android plugins catalog from native bridge (no CORS) or GitHub raw fallback.
  function loadZrCatalog() {
    if (catalogPromise) return catalogPromise;
    var url =
      (window.__APP_CONFIG__ && window.__APP_CONFIG__.pluginsCatalogUrl) ||
      'https://raw.githubusercontent.com/zamallrock/antigravity-android-zr-plugins/main/catalog.json';
    catalogPromise = (async function () {
      try {
        if (window.Android && typeof window.Android.fetchPluginsCatalogJson === 'function') {
          var nativeRaw = window.Android.fetchPluginsCatalogJson();
          if (nativeRaw && nativeRaw.trim().charAt(0) === '{') {
            var nativeParsed = JSON.parse(nativeRaw);
            if (nativeParsed && nativeParsed.search) return nativeParsed;
          }
        }
      } catch (_) {}
      try {
        if (origFetch) {
          var ac = typeof AbortController !== 'undefined' ? new AbortController() : null;
          var tid = ac ? setTimeout(function () { ac.abort(); }, 6000) : null;
          var res = await origFetch(url, ac ? { signal: ac.signal } : undefined);
          if (tid) clearTimeout(tid);
          if (res && res.ok) {
            var parsed = await res.json();
            if (parsed && parsed.search) return parsed;
          }
        }
      } catch (_) {}
      // Allow retry on next Marketplace open if initial fetch failed while offline.
      catalogPromise = null;
      return { search: { customizations: [], groups: [] }, details: {} };
    })();
    return catalogPromise;
  }

  function mergeMarketplaceSearch(body, cat, query, groupId) {
    var out = body && typeof body === 'object' ? Object.assign({}, body) : {};
    var zrAll = (cat && cat.search && cat.search.customizations) || [];
    var zrGroupsAll = (cat && cat.search && cat.search.groups) || [];
    if (zrAll.length === 0) return out;

    var q = String(query || '').trim().toLowerCase();
    var g = String(groupId || '').trim();
    var zrGroupIds = new Set(zrGroupsAll.map(function (gr) { return gr.id; }));

    if (g && !zrGroupIds.has(g)) {
      return out;
    }

    var matched = q
      ? zrAll.filter(function (item) {
          var hay = ((item.id || '') + ' ' + (item.displayName || '') + ' ' + (item.description || '')).toLowerCase();
          return hay.indexOf(q) >= 0;
        })
      : zrAll.slice();

    if (g && zrGroupIds.has(g)) {
      var targetGrp = zrGroupsAll.find(function (gr) { return gr.id === g; });
      var allowed = new Set((targetGrp && targetGrp.memberIds) || []);
      var filtered = matched.filter(function (item) { return allowed.has(item.id); });
      out.customizations = filtered;
      out.groups = targetGrp
        ? [Object.assign({}, targetGrp, { memberIds: filtered.map(function (x) { return x.id; }) })]
        : [];
      out.nextPageToken = '';
      return out;
    }

    if (matched.length === 0) return out;

    var seen = new Set(matched.map(function (x) { return x.id; }));
    var liveItems = (out.customizations || []).filter(function (x) { return !seen.has(x.id); });
    out.customizations = matched.concat(liveItems);

    if (!q) {
      var gSeen = new Set(zrGroupsAll.map(function (gr) { return gr.id; }));
      var liveGroups = (out.groups || []).filter(function (gr) { return !gSeen.has(gr.id); });
      out.groups = zrGroupsAll.concat(liveGroups);
    }
    return out;
  }

  async function findZrCustomization(id) {
    if (!id) return null;
    var cat = await loadZrCatalog();
    var list = (cat && cat.search && cat.search.customizations) || [];
    return list.find(function (x) { return x.id === id; }) || null;
  }

  async function findZrDetail(id) {
    if (!id) return null;
    var cat = await loadZrCatalog();
    if (cat && cat.details && cat.details[id]) {
      return cat.details[id];
    }
    var list = (cat && cat.search && cat.search.customizations) || [];
    var hit = list.find(function (x) { return x.id === id; });
    return hit ? { customization: hit } : null;
  }

  async function runZrInstall(id) {
    var hit = await findZrCustomization(id);
    if (!hit || !window.Android || typeof window.Android.installMarketplacePlugin !== 'function') {
      return null;
    }
    var pname = String(id).split('/').pop();
    var archiveUrl = (hit.source && hit.source.archive && hit.source.archive.url) || '';
    var mp = hit.marketplace || 'antigravity-android-zr';
    var ver = hit.version || '';
    var rawOut = window.Android.installMarketplacePlugin(pname, archiveUrl, String(id), mp, ver);
    var parsed;
    try {
      parsed = JSON.parse(rawOut);
    } catch (_) {
      parsed = { success: false, message: 'Invalid installer response' };
    }
    if (parsed && parsed.success) {
      // Allow language_server fsnotify watcher to reload config.json + plugin dir so installedFrom is live immediately.
      await new Promise(function (resolve) { setTimeout(resolve, 450); });
    }
    return parsed;
  }

  var lastActivityPingMs = 0;
  function pingNativeActivity() {
    var now = Date.now();
    if (now - lastActivityPingMs < 4000) return;
    lastActivityPingMs = now;
    try {
      if (window.Android && typeof window.Android.reportAgentActivity === 'function') {
        window.Android.reportAgentActivity();
      }
    } catch (_) {}
  }

  // Intercept ConnectRPC over /connect-websocket (primary transport in Antigravity Web UI).
  var OrigWebSocket = window.WebSocket;
  if (typeof OrigWebSocket === 'function') {
    var trackedSockets = new Set();
    var ZrWebSocket = function (url, protocols) {
      var ws = protocols !== undefined ? new OrigWebSocket(url, protocols) : new OrigWebSocket(url);
      trackedSockets.add(ws);
      ws.addEventListener('close', function () {
        trackedSockets.delete(ws);
      });
      var urlStr = String(url || '');
      if (urlStr.indexOf('/connect-websocket') < 0) {
        return ws;
      }

      var pendingSearch = new Map();
      var userOnMessage = null;
      var origSend = ws.send.bind(ws);

      function emitSynthetic(frameObj) {
        var dataStr = JSON.stringify(frameObj);
        if (typeof userOnMessage === 'function') {
          try {
            userOnMessage.call(ws, { data: dataStr, type: 'message', target: ws });
          } catch (_) {}
        }
      }

      Object.defineProperty(ws, 'onmessage', {
        configurable: true,
        enumerable: true,
        get: function () {
          return userOnMessage;
        },
        set: function (handler) {
          userOnMessage = typeof handler === 'function' ? handler : null;
        },
      });

      ws.addEventListener('message', function (ev) {
        if (!userOnMessage) return;
        var parsed = null;
        if (ev && typeof ev.data === 'string') {
          try {
            parsed = JSON.parse(ev.data);
          } catch (_) {}
        }
        if (!parsed || !parsed.streamId || !pendingSearch.has(parsed.streamId)) {
          userOnMessage.call(ws, ev);
          return;
        }

        var st = pendingSearch.get(parsed.streamId);
        if (parsed.type === 'data') {
          st.dataPayload = parsed.payload || {};
          return;
        }
        if (parsed.type === 'end') {
          pendingSearch.delete(parsed.streamId);
          if (parsed.statusCode && parsed.statusCode !== 0 && !st.dataPayload) {
            userOnMessage.call(ws, ev);
            return;
          }
          loadZrCatalog()
            .then(function (cat) {
              var merged = mergeMarketplaceSearch(st.dataPayload || {}, cat, st.query, st.groupId);
              emitSynthetic({ streamId: parsed.streamId, type: 'data', payload: merged });
              emitSynthetic(parsed);
            })
            .catch(function () {
              if (st.dataPayload) {
                emitSynthetic({ streamId: parsed.streamId, type: 'data', payload: st.dataPayload });
              }
              emitSynthetic(parsed);
            });
          return;
        }
        userOnMessage.call(ws, ev);
      });

      ws.send = function (data) {
        pingNativeActivity();
        if (typeof data === 'string') {
          try {
            var frame = JSON.parse(data);
            if (frame && frame.type === 'start' && typeof frame.procedure === 'string' && frame.streamId) {
              var proc = frame.procedure;
              var pl = frame.payload || {};

              if (proc.endsWith('/SearchMarketplace')) {
                var gid = String(pl.groupId || '');
                if (gid === 'built-for-android-zr') {
                  loadZrCatalog().then(function (cat) {
                    var merged = mergeMarketplaceSearch({}, cat, pl.query || '', gid);
                    emitSynthetic({ streamId: frame.streamId, type: 'data', payload: merged });
                    emitSynthetic({ streamId: frame.streamId, type: 'end', statusCode: 0 });
                  });
                  return;
                }
                pendingSearch.set(frame.streamId, {
                  query: pl.query || '',
                  groupId: gid,
                  dataPayload: null,
                });
                return origSend(data);
              }

              if (proc.endsWith('/GetMarketplaceCustomization') && pl.id && String(pl.id).indexOf('antigravity-android-zr/') === 0) {
                findZrDetail(String(pl.id)).then(function (det) {
                  if (det) {
                    emitSynthetic({ streamId: frame.streamId, type: 'data', payload: det });
                    emitSynthetic({ streamId: frame.streamId, type: 'end', statusCode: 0 });
                  } else {
                    emitSynthetic({ streamId: frame.streamId, type: 'end', statusCode: 5, error: 'Plugin not found' });
                  }
                });
                return;
              }

              if (proc.endsWith('/InstallCustomization') && pl.id && String(pl.id).indexOf('antigravity-android-zr/') === 0) {
                setTimeout(function () {
                  runZrInstall(String(pl.id))
                    .then(function (res) {
                      emitSynthetic({
                        streamId: frame.streamId,
                        type: 'data',
                        payload: res || { success: false, message: 'Install bridge unavailable' },
                      });
                      emitSynthetic({ streamId: frame.streamId, type: 'end', statusCode: 0 });
                    })
                    .catch(function (err) {
                      emitSynthetic({
                        streamId: frame.streamId,
                        type: 'data',
                        payload: { success: false, message: String(err || 'Install failed') },
                      });
                      emitSynthetic({ streamId: frame.streamId, type: 'end', statusCode: 0 });
                    });
                }, 0);
                return;
              }
            }
          } catch (_) {}
        }
        return origSend(data);
      };

      return ws;
    };
    ZrWebSocket.prototype = OrigWebSocket.prototype;
    ZrWebSocket.CONNECTING = OrigWebSocket.CONNECTING;
    ZrWebSocket.OPEN = OrigWebSocket.OPEN;
    ZrWebSocket.CLOSING = OrigWebSocket.CLOSING;
    ZrWebSocket.CLOSED = OrigWebSocket.CLOSED;
    window.WebSocket = ZrWebSocket;
    window.addEventListener('agy:host-resume', function () {
      pingNativeActivity();
      trackedSockets.forEach(function (sock) {
        if (sock && sock.readyState !== OrigWebSocket.OPEN && sock.readyState !== OrigWebSocket.CONNECTING) {
          trackedSockets.delete(sock);
          try {
            sock.dispatchEvent(new CloseEvent('close', { code: 1006, reason: 'Android resume reconnect', wasClean: false }));
          } catch (_) {}
        }
      });
    });
  }

  // Intercept HTTP ConnectRPC JSON Marketplace calls (fallback when WebSocket is disabled).
  if (origFetch) {
    window.fetch = async function (input, init) {
      var url = typeof input === 'string' ? input : input && input.url ? input.url : '';
      if (url.indexOf('/SearchMarketplace') >= 0) {
        var reqObj = {};
        if (init && typeof init.body === 'string') {
          try { reqObj = JSON.parse(init.body); } catch (_) {}
        }
        var catP = loadZrCatalog();
        if (reqObj.groupId === 'built-for-android-zr') {
          var catOnly = await catP;
          return new Response(JSON.stringify(mergeMarketplaceSearch({}, catOnly, reqObj.query || '', reqObj.groupId)), {
            status: 200,
            headers: { 'Content-Type': 'application/json' },
          });
        }
        var liveRes = await origFetch(input, init);
        try {
          var ct = liveRes.headers.get('content-type') || '';
          if (liveRes.ok && ct.indexOf('application/json') >= 0) {
            var body = await liveRes.clone().json();
            var cat = await catP;
            var merged = mergeMarketplaceSearch(body, cat, reqObj.query || '', reqObj.groupId || '');
            return new Response(JSON.stringify(merged), {
              status: liveRes.status,
              statusText: liveRes.statusText,
              headers: liveRes.headers,
            });
          }
        } catch (_) {}
        return liveRes;
      }

      if (url.indexOf('/GetMarketplaceCustomization') >= 0 && init && typeof init.body === 'string') {
        try {
          var detReq = JSON.parse(init.body);
          var detId = detReq && detReq.id ? String(detReq.id) : '';
          var detObj = await findZrDetail(detId);
          if (detObj) {
            return new Response(JSON.stringify(detObj), {
              status: 200,
              headers: { 'Content-Type': 'application/json' },
            });
          }
        } catch (_) {}
      }

      if (url.indexOf('/InstallCustomization') >= 0 && init && typeof init.body === 'string') {
        try {
          var reqJson = JSON.parse(init.body);
          var id = reqJson && reqJson.id ? String(reqJson.id) : '';
          var instRes = await runZrInstall(id);
          if (instRes) {
            return new Response(JSON.stringify(instRes), {
              status: 200,
              headers: { 'Content-Type': 'application/json' },
            });
          }
        } catch (_) {}
      }

      return origFetch(input, init);
    };
  }

  // Pre-warm ZR plugins catalog on page load so Marketplace opens with zero extra latency.
  setTimeout(function () { loadZrCatalog(); }, 1500);

  // Mobile UX: remove 300ms tap delay and track soft-keyboard viewport height.
  function installMobileErgonomics() {
    if (!document.getElementById('zr-mobile-css')) {
      var st = document.createElement('style');
      st.id = 'zr-mobile-css';
      st.textContent =
        'button,a,[role="button"],[role="menuitem"],[role="tab"]{touch-action:manipulation;}' +
        'button:focus-visible,a:focus-visible{outline:2px solid #38BDF8;outline-offset:2px;}';
      (document.head || document.documentElement).appendChild(st);
    }

    function syncViewport() {
      var h = window.visualViewport ? window.visualViewport.height : window.innerHeight;
      document.documentElement.style.setProperty('--zr-vvh', Math.round(h) + 'px');
    }
    syncViewport();
    if (window.visualViewport) {
      window.visualViewport.addEventListener('resize', syncViewport, { passive: true });
    }

    // Open hover-triggered model effort submenus on first touch tap.
    document.addEventListener(
      'click',
      function (ev) {
        var row = ev.target && ev.target.closest
          ? ev.target.closest('[data-testid="orchestrator-picker-effort"]')
          : null;
        if (!row) return;
        row.dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowRight', bubbles: true }));
      },
      true
    );
  }

  // Sync resolved document theme to Android status/navigation bars.
  function installThemeSync() {
    var lastTheme = null;
    function checkTheme() {
      var el = document.documentElement;
      var isDark =
        el.classList.contains('dark') ||
        el.getAttribute('data-theme') === 'dark' ||
        el.style.colorScheme === 'dark';
      var resolved = isDark ? 'dark' : 'light';
      if (resolved !== lastTheme) {
        lastTheme = resolved;
        try {
          if (window.Android && typeof window.Android.setTheme === 'function') {
            window.Android.setTheme(resolved);
          }
        } catch (_) {}
      }
    }
    checkTheme();
    new MutationObserver(checkTheme).observe(document.documentElement, {
      attributes: true,
      attributeFilter: ['class', 'style', 'data-theme'],
    });
  }

  // Signal Android splash dismissal as soon as #root renders real UI nodes.
  function armFirstPaintSignal() {
    var signaled = false;
    window.addEventListener('error', function (ev) {
      if (!signaled && window.Android && typeof window.Android.onUiError === 'function') {
        var msg = (ev && (ev.message || (ev.error && ev.error.message))) || 'Script error';
        window.Android.onUiError(String(msg));
      }
    });
    window.addEventListener('unhandledrejection', function (ev) {
      if (!signaled && window.Android && typeof window.Android.onUiError === 'function') {
        var reason = ev && ev.reason;
        var msg = (reason && reason.message) ? reason.message : String(reason || 'Unhandled rejection');
        window.Android.onUiError(msg);
      }
    });
    var origOpen = window.open;
    window.open = function (url, target, features) {
      if (typeof url === 'string' && /^https?:\/\//i.test(url) && url.indexOf('127.0.0.1') < 0 && url.indexOf('localhost') < 0) {
        if (window.Android && typeof window.Android.openUrl === 'function') {
          window.Android.openUrl(url);
          return null;
        }
      }
      return origOpen ? origOpen.call(window, url, target, features) : null;
    };
    function checkReady() {
      if (signaled) return;
      var root = document.getElementById('root');
      if (root && root.childElementCount > 0 && root.innerText && root.innerText.trim().length > 0) {
        signaled = true;
        try {
          if (window.Android && typeof window.Android.onUiReady === 'function') {
            window.Android.onUiReady();
          }
        } catch (_) {}
      }
    }
    checkReady();
    var obs = new MutationObserver(function () {
      checkReady();
      if (signaled) obs.disconnect();
    });
    obs.observe(document.documentElement, { childList: true, subtree: true });
  }

  function boot() {
    installMobileErgonomics();
    installThemeSync();
    armFirstPaintSignal();
    readNativeState();
    renderUpdateBanner();
  }

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', boot, { once: true });
  } else {
    boot();
  }

  window.addEventListener('agy:host-resume', function () {
    readNativeState();
    renderUpdateBanner();
  });

  setTimeout(function () {
    if (window.Android && typeof window.Android.checkForAppUpdates === 'function') {
      window.Android.checkForAppUpdates(false);
    }
  }, 9000);

  setInterval(function () {
    if (window.Android && typeof window.Android.checkForAppUpdates === 'function') {
      window.Android.checkForAppUpdates(false);
    }
  }, 60 * 60 * 1000);
})();
