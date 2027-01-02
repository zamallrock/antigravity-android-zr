(function () {
  'use strict';
  if (window.__zrBridgeLoaded) return;
  window.__zrBridgeLoaded = true;

  var listeners = [];
  var updaterState = { type: 'idle' };
  var dismissedVersion = null;
  var catalogPromise = null;
  var catalogLoadedAt = 0;
  var CATALOG_TTL_MS = 300000;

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
        'min-width:44px;min-height:44px;background:transparent;color:#9BA4B5;border:1px solid #8B949E;' +
        'border-radius:8px;font-size:15px;cursor:pointer;';
      closeBtn.addEventListener('click', function () {
        dismissedVersion = updaterState && updaterState.update && updaterState.update.version
          ? String(updaterState.update.version) : 'dismissed';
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
        dismissedVersion = updaterState && updaterState.update && updaterState.update.version
          ? String(updaterState.update.version) : 'dismissed';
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
    checkPluginUpdates: function () {
      if (window.Android && typeof window.Android.triggerZrPluginAutoUpdate === 'function') {
        window.Android.triggerZrPluginAutoUpdate(true);
      }
      return Promise.resolve();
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

  function callNativeAsync(invokeFn, timeoutMs) {
    return new Promise(function (resolve) {
      var done = false;
      var cbId = 'zr_' + Date.now() + '_' + Math.random().toString(36).slice(2);
      if (!window.__zrAsyncCallbacks) window.__zrAsyncCallbacks = {};
      if (!window.__zrResolveAsync) {
        window.__zrResolveAsync = function (id, val) {
          var fn = window.__zrAsyncCallbacks[id];
          if (fn) {
            delete window.__zrAsyncCallbacks[id];
            fn(val);
          }
        };
      }
      var timer = setTimeout(function () {
        if (done) return;
        done = true;
        delete window.__zrAsyncCallbacks[cbId];
        resolve('');
      }, timeoutMs || 30000);
      window.__zrAsyncCallbacks[cbId] = function (val) {
        if (done) return;
        done = true;
        clearTimeout(timer);
        resolve(typeof val === 'string' ? val : '');
      };
      try {
        invokeFn(cbId);
      } catch (_) {
        if (!done) {
          done = true;
          clearTimeout(timer);
          delete window.__zrAsyncCallbacks[cbId];
          resolve('');
        }
      }
    });
  }

  // Load ZR Android plugins catalog from native bridge (no CORS, non-blocking) or GitHub raw fallback.
  function loadZrCatalog(force) {
    var now = Date.now();
    if (!force && catalogPromise && catalogLoadedAt > 0 && now - catalogLoadedAt < CATALOG_TTL_MS) {
      return catalogPromise;
    }
    var url =
      (window.__APP_CONFIG__ && window.__APP_CONFIG__.pluginsCatalogUrl) ||
      'https://raw.githubusercontent.com/zamallrock/antigravity-android-zr-plugins/main/catalog.json';
    catalogLoadedAt = now;
    var selfP;
    selfP = catalogPromise = (async function () {
      try {
        var nativeRaw = '';
        if (window.Android && typeof window.Android.fetchPluginsCatalogAsync === 'function') {
          nativeRaw = await callNativeAsync(function (cbId) {
            window.Android.fetchPluginsCatalogAsync(cbId);
          }, 20000);
        } else if (window.Android && typeof window.Android.fetchPluginsCatalogJson === 'function') {
          nativeRaw = window.Android.fetchPluginsCatalogJson();
        }
        if (nativeRaw && nativeRaw.trim().charAt(0) === '{') {
          var nativeParsed = JSON.parse(nativeRaw);
          if (nativeParsed && nativeParsed.search) return nativeParsed;
        }
      } catch (_) {}
      try {
        if (origFetch) {
          var ac = typeof AbortController !== 'undefined' ? new AbortController() : null;
          var tid = ac ? setTimeout(function () { ac.abort(); }, 6000) : null;
          try {
            var res = await origFetch(url, ac ? { signal: ac.signal } : undefined);
            if (res && res.ok) {
              var parsed = await res.json();
              if (parsed && parsed.search) return parsed;
            }
          } finally {
            if (tid) clearTimeout(tid);
          }
        }
      } catch (_) {}
      // Allow retry on next Marketplace open only if no newer fetch superseded this promise.
      if (catalogPromise === selfP) {
        catalogPromise = null;
        catalogLoadedAt = 0;
      }
      return { search: { customizations: [], groups: [] }, details: {} };
    })();
    return catalogPromise;
  }

  function stripPluginVerPrefix(raw) {
    var s = String(raw == null ? '' : raw).trim();
    if (s.length >= 2 && (s.charAt(0) === 'v' || s.charAt(0) === 'V') && /^[0-9]/.test(s.charAt(1))) {
      return s.slice(1).trim();
    }
    return s;
  }

  function parsePluginCore(core) {
    if (!core) return [0];
    return String(core)
      .split('.')
      .map(function (part) {
        var m = /^\d+/.exec(String(part).trim());
        if (!m) return 0;
        var n = parseInt(m[0], 10);
        return isFinite(n) ? n : 0;
      });
  }

  function parseZrRev(suffix) {
    if (!suffix) return null;
    var m = /^(?:android-)?zr(\d*)$/i.exec(suffix);
    if (!m) return null;
    return m[1] ? parseInt(m[1], 10) : 0;
  }

  function comparePluginVersions(a, b) {
    var va = stripPluginVerPrefix(a);
    var vb = stripPluginVerPrefix(b);
    if (va.toLowerCase() === vb.toLowerCase()) return 0;
    if (!va) return -1;
    if (!vb) return 1;

    var da = va.indexOf('-');
    var db = vb.indexOf('-');
    var coreA = da >= 0 ? va.slice(0, da) : va;
    var coreB = db >= 0 ? vb.slice(0, db) : vb;
    var sufA = da >= 0 ? va.slice(da + 1).trim() : '';
    var sufB = db >= 0 ? vb.slice(db + 1).trim() : '';

    var numsA = parsePluginCore(coreA);
    var numsB = parsePluginCore(coreB);
    var maxCore = Math.max(numsA.length, numsB.length);
    for (var i = 0; i < maxCore; i++) {
      var na = i < numsA.length ? numsA[i] : 0;
      var nb = i < numsB.length ? numsB[i] : 0;
      if (na !== nb) return na < nb ? -1 : 1;
    }

    if (sufA.toLowerCase() === sufB.toLowerCase()) return 0;
    var revA = parseZrRev(sufA);
    var revB = parseZrRev(sufB);
    if (revA !== null && revB !== null) return revA === revB ? 0 : revA < revB ? -1 : 1;
    if (revA !== null && !sufB) return revA > 0 ? 1 : 0;
    if (revB !== null && !sufA) return revB > 0 ? -1 : 0;
    if (!sufA) return 1;
    if (!sufB) return -1;

    var pa = sufA.split(/[.-]/);
    var pb = sufB.split(/[.-]/);
    var maxP = Math.max(pa.length, pb.length);
    for (var j = 0; j < maxP; j++) {
      if (j >= pa.length) return -1;
      if (j >= pb.length) return 1;
      var sa = pa[j];
      var sb = pb[j];
      var isNumA = /^\d+$/.test(sa);
      var isNumB = /^\d+$/.test(sb);
      if (isNumA && isNumB) {
        var ia = parseInt(sa, 10);
        var ib = parseInt(sb, 10);
        if (ia !== ib) return ia < ib ? -1 : 1;
      } else {
        var la = sa.toLowerCase();
        var lb = sb.toLowerCase();
        if (la !== lb) return la < lb ? -1 : 1;
      }
    }
    return 0;
  }

  async function loadZrPluginUpdates() {
    var empty = { updates: [], recentAutoUpdates: [] };
    if (!window.Android) return empty;
    try {
      var raw = '';
      if (typeof window.Android.getZrPluginUpdatesAsync === 'function') {
        raw = await callNativeAsync(function (cbId) {
          window.Android.getZrPluginUpdatesAsync(cbId);
        }, 20000);
      } else if (typeof window.Android.getZrPluginUpdatesJson === 'function') {
        raw = window.Android.getZrPluginUpdatesJson();
      }
      if (raw && raw.trim().charAt(0) === '{') {
        var parsed = JSON.parse(raw);
        if (parsed && typeof parsed === 'object') {
          return {
            updates: Array.isArray(parsed.updates) ? parsed.updates : [],
            recentAutoUpdates: Array.isArray(parsed.recentAutoUpdates) ? parsed.recentAutoUpdates : [],
          };
        }
      }
    } catch (_) {}
    return empty;
  }

  function mergeMarketplacePluginUpdates(liveBody, zrData) {
    var out = liveBody && typeof liveBody === 'object' ? Object.assign({}, liveBody) : {};
    var zrUpdatesRaw = (zrData && Array.isArray(zrData.updates)) ? zrData.updates : [];
    var zrUpdates = zrUpdatesRaw.filter(function (u) {
      if (!u || !u.pluginId || !u.customization || !u.customization.version) return false;
      return comparePluginVersions(u.customization.version, u.installedVersion || '') > 0;
    });
    var zrRecent = (zrData && Array.isArray(zrData.recentAutoUpdates)) ? zrData.recentAutoUpdates : [];

    var seenPlugins = new Set(zrUpdates.map(function (u) { return String(u.pluginId); }));
    var liveUpdates = Array.isArray(out.updates) ? out.updates.filter(function (u) {
      return !u || !seenPlugins.has(String(u.pluginId || ''));
    }) : [];
    out.updates = zrUpdates.concat(liveUpdates);

    var seenAutoIds = new Set(zrRecent.map(function (r) { return String(r.id || ''); }).filter(Boolean));
    var liveRecent = Array.isArray(out.recentAutoUpdates) ? out.recentAutoUpdates.filter(function (r) {
      return !r || !seenAutoIds.has(String(r.id || ''));
    }) : [];
    out.recentAutoUpdates = zrRecent.concat(liveRecent);

    return out;
  }

  function splitDismissIds(ids) {
    var zrIds = [];
    var otherIds = [];
    var list = Array.isArray(ids) ? ids : [];
    for (var i = 0; i < list.length; i++) {
      var sid = String(list[i] == null ? '' : list[i]);
      if (!sid) continue;
      if (sid.indexOf('zr-auto:') === 0) {
        zrIds.push(sid);
      } else {
        otherIds.push(sid);
      }
    }
    return { zrIds: zrIds, otherIds: otherIds };
  }

  function dismissZrAutoUpdates(zrIds) {
    if (!zrIds || zrIds.length === 0) return;
    try {
      if (window.Android && typeof window.Android.dismissZrPluginAutoUpdates === 'function') {
        window.Android.dismissZrPluginAutoUpdates(JSON.stringify(zrIds));
      }
    } catch (_) {}
  }

  window.addEventListener('zr:plugins-auto-updated', function () {
    catalogPromise = null;
    catalogLoadedAt = 0;
  });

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
    if (cat && cat.details && Object.prototype.hasOwnProperty.call(cat.details, id)) {
      return cat.details[id];
    }
    var list = (cat && cat.search && cat.search.customizations) || [];
    var hit = list.find(function (x) { return x.id === id; });
    return hit ? { customization: hit } : null;
  }

  async function runZrInstall(id) {
    var hit = await findZrCustomization(id);
    if (
      !hit ||
      !window.Android ||
      (typeof window.Android.installMarketplacePluginAsync !== 'function' &&
        typeof window.Android.installMarketplacePlugin !== 'function')
    ) {
      return null;
    }
    var pname = String(id).split('/').pop();
    var archiveUrl = (hit.source && hit.source.archive && hit.source.archive.url) || '';
    var archiveSha = (hit.source && hit.source.archive && hit.source.archive.sha256) || '';
    var mp = hit.marketplace || 'antigravity-android-zr';
    var ver = hit.version || '';
    var rawOut =
      typeof window.Android.installMarketplacePluginAsync === 'function'
        ? await callNativeAsync(function (cbId) {
            window.Android.installMarketplacePluginAsync(cbId, pname, archiveUrl, String(id), mp, ver, archiveSha);
          }, 120000)
        : window.Android.installMarketplacePlugin(pname, archiveUrl, String(id), mp, ver, archiveSha);
    var parsed;
    try {
      parsed = JSON.parse(rawOut);
    } catch (_) {
      parsed = { success: false, message: 'Invalid installer response' };
    }
    if (parsed && parsed.success) {
      // Allow language_server fsnotify watcher to reload config.json + plugin dir so installedFrom is live immediately.
      await new Promise(function (resolve) { setTimeout(resolve, 450); });
      try { window.dispatchEvent(new CustomEvent('zr-robot-toggle')); } catch (_) {}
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
      var pendingUpdates = new Map();
      var userOnMessage = null;
      var userMsgListeners = [];
      var origSend = ws.send.bind(ws);
      var origAddEventListener = ws.addEventListener.bind(ws);
      var origRemoveEventListener = ws.removeEventListener.bind(ws);

      function dispatchMessage(ev) {
        if (typeof userOnMessage === 'function') {
          try {
            userOnMessage.call(ws, ev);
          } catch (_) {}
        }
        if (userMsgListeners.length > 0) {
          var snap = userMsgListeners.slice();
          for (var i = 0; i < snap.length; i++) {
            var entry = snap[i];
            if (entry.once) {
              var idx = userMsgListeners.indexOf(entry);
              if (idx >= 0) userMsgListeners.splice(idx, 1);
            }
            try {
              if (typeof entry.fn === 'function') {
                entry.fn.call(ws, ev);
              } else if (entry.fn && typeof entry.fn.handleEvent === 'function') {
                entry.fn.handleEvent(ev);
              }
            } catch (_) {}
          }
        }
      }

      function emitSynthetic(frameObj) {
        if (ws.readyState !== OrigWebSocket.OPEN) return;
        var dataStr = JSON.stringify(frameObj);
        dispatchMessage({ data: dataStr, type: 'message', target: ws });
      }

      ws.addEventListener = function (type, listener, options) {
        if (type === 'message' && listener) {
          var once = !!(options && typeof options === 'object' && options.once);
          for (var i = 0; i < userMsgListeners.length; i++) {
            if (userMsgListeners[i].fn === listener) return;
          }
          userMsgListeners.push({ fn: listener, once: once });
          return;
        }
        return origAddEventListener(type, listener, options);
      };

      ws.removeEventListener = function (type, listener, options) {
        if (type === 'message' && listener) {
          for (var i = 0; i < userMsgListeners.length; i++) {
            if (userMsgListeners[i].fn === listener) {
              userMsgListeners.splice(i, 1);
              break;
            }
          }
          return;
        }
        return origRemoveEventListener(type, listener, options);
      };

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

      origAddEventListener('close', function () {
        pendingSearch.clear();
        pendingUpdates.clear();
      });

      origAddEventListener('message', function (ev) {
        if (!userOnMessage && userMsgListeners.length === 0) return;
        var parsed = null;
        if (ev && typeof ev.data === 'string') {
          try {
            parsed = JSON.parse(ev.data);
          } catch (_) {}
        }
        if (!parsed || !parsed.streamId) {
          dispatchMessage(ev);
          return;
        }

        if (pendingUpdates.has(parsed.streamId)) {
          var ust = pendingUpdates.get(parsed.streamId);
          if (parsed.type === 'data') {
            ust.dataPayload = parsed.payload || {};
            return;
          }
          if (parsed.type === 'end') {
            pendingUpdates.delete(parsed.streamId);
            loadZrPluginUpdates()
              .then(function (zrData) {
                var hasZr = (zrData.updates && zrData.updates.length > 0) ||
                  (zrData.recentAutoUpdates && zrData.recentAutoUpdates.length > 0);
                if (parsed.statusCode && parsed.statusCode !== 0 && !ust.dataPayload && !hasZr) {
                  emitSynthetic(parsed);
                  return;
                }
                var mergedUpdates = mergeMarketplacePluginUpdates(ust.dataPayload || {}, zrData);
                emitSynthetic({ streamId: parsed.streamId, type: 'data', payload: mergedUpdates });
                emitSynthetic({ streamId: parsed.streamId, type: 'end', statusCode: 0 });
              })
              .catch(function () {
                if (ust.dataPayload) {
                  emitSynthetic({ streamId: parsed.streamId, type: 'data', payload: ust.dataPayload });
                }
                emitSynthetic(parsed);
              });
            return;
          }
          dispatchMessage(ev);
          return;
        }

        if (!pendingSearch.has(parsed.streamId)) {
          dispatchMessage(ev);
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
            dispatchMessage(ev);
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
        dispatchMessage(ev);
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
                  loadZrCatalog()
                    .then(function (cat) {
                      var merged = mergeMarketplaceSearch({}, cat, pl.query || '', gid);
                      emitSynthetic({ streamId: frame.streamId, type: 'data', payload: merged });
                      emitSynthetic({ streamId: frame.streamId, type: 'end', statusCode: 0 });
                    })
                    .catch(function (err) {
                      emitSynthetic({ streamId: frame.streamId, type: 'end', statusCode: 13, error: String(err || 'Catalog fetch failed') });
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
                findZrDetail(String(pl.id))
                  .then(function (det) {
                    if (det) {
                      emitSynthetic({ streamId: frame.streamId, type: 'data', payload: det });
                      emitSynthetic({ streamId: frame.streamId, type: 'end', statusCode: 0 });
                    } else {
                      emitSynthetic({ streamId: frame.streamId, type: 'end', statusCode: 5, error: 'Plugin not found' });
                    }
                  })
                  .catch(function (err) {
                    emitSynthetic({ streamId: frame.streamId, type: 'end', statusCode: 13, error: String(err || 'Detail fetch failed') });
                  });
                return;
              }

              if (proc.endsWith('/GetMarketplacePluginUpdates')) {
                pendingUpdates.set(frame.streamId, { dataPayload: null });
                return origSend(data);
              }

              if (proc.endsWith('/DismissMarketplacePluginUpdates')) {
                var splitWs = splitDismissIds(pl.ids);
                dismissZrAutoUpdates(splitWs.zrIds);
                if (splitWs.otherIds.length === 0) {
                  setTimeout(function () {
                    emitSynthetic({ streamId: frame.streamId, type: 'data', payload: {} });
                    emitSynthetic({ streamId: frame.streamId, type: 'end', statusCode: 0 });
                  }, 0);
                  return;
                }
                var nextFrame = Object.assign({}, frame, {
                  payload: Object.assign({}, pl, { ids: splitWs.otherIds }),
                });
                return origSend(JSON.stringify(nextFrame));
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
        if (sock && sock.readyState === OrigWebSocket.CLOSED) {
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
            var hdrs = new Headers(liveRes.headers);
            hdrs.delete('content-length');
            hdrs.delete('content-encoding');
            hdrs.set('content-type', 'application/json');
            return new Response(JSON.stringify(merged), {
              status: liveRes.status,
              statusText: liveRes.statusText,
              headers: hdrs,
            });
          }
        } catch (_) {}
        return liveRes;
      }

      if (url.indexOf('/GetMarketplaceCustomization') >= 0 && init && typeof init.body === 'string') {
        try {
          var detReq = JSON.parse(init.body);
          var detId = detReq && detReq.id ? String(detReq.id) : '';
          if (detId.indexOf('antigravity-android-zr/') === 0) {
            var detObj = await findZrDetail(detId);
            if (detObj) {
              return new Response(JSON.stringify(detObj), {
                status: 200,
                headers: { 'Content-Type': 'application/json' },
              });
            }
          }
        } catch (_) {}
      }

      if (url.indexOf('/GetMarketplacePluginUpdates') >= 0) {
        var zrUpdP = loadZrPluginUpdates();
        try {
          var liveUpdRes = await origFetch(input, init);
          var updCt = liveUpdRes.headers.get('content-type') || '';
          var liveUpdBody = (liveUpdRes.ok && updCt.indexOf('application/json') >= 0)
            ? await liveUpdRes.clone().json()
            : {};
          var zrUpd = await zrUpdP;
          var hasZrUpd = (zrUpd.updates && zrUpd.updates.length > 0) ||
            (zrUpd.recentAutoUpdates && zrUpd.recentAutoUpdates.length > 0);
          if (!liveUpdRes.ok && !hasZrUpd) {
            return liveUpdRes;
          }
          var mergedUpd = mergeMarketplacePluginUpdates(liveUpdBody, zrUpd);
          return new Response(JSON.stringify(mergedUpd), {
            status: 200,
            headers: { 'Content-Type': 'application/json' },
          });
        } catch (fetchErr) {
          var zrFallback = await zrUpdP;
          var hasFallback = (zrFallback.updates && zrFallback.updates.length > 0) ||
            (zrFallback.recentAutoUpdates && zrFallback.recentAutoUpdates.length > 0);
          if (hasFallback) {
            return new Response(JSON.stringify(mergeMarketplacePluginUpdates({}, zrFallback)), {
              status: 200,
              headers: { 'Content-Type': 'application/json' },
            });
          }
          throw fetchErr;
        }
      }

      if (url.indexOf('/DismissMarketplacePluginUpdates') >= 0 && init && typeof init.body === 'string') {
        try {
          var disReq = JSON.parse(init.body);
          var splitFetch = splitDismissIds(disReq && disReq.ids);
          dismissZrAutoUpdates(splitFetch.zrIds);
          if (splitFetch.otherIds.length === 0) {
            return new Response(JSON.stringify({}), {
              status: 200,
              headers: { 'Content-Type': 'application/json' },
            });
          }
          var nextInit = Object.assign({}, init, {
            body: JSON.stringify(Object.assign({}, disReq, { ids: splitFetch.otherIds })),
          });
          return origFetch(input, nextInit);
        } catch (_) {}
      }

      if (url.indexOf('/InstallCustomization') >= 0 && init && typeof init.body === 'string') {
        try {
          var reqJson = JSON.parse(init.body);
          var id = reqJson && reqJson.id ? String(reqJson.id) : '';
          if (id.indexOf('antigravity-android-zr/') === 0) {
            var instRes = await runZrInstall(id);
            return new Response(JSON.stringify(instRes || { success: false, message: 'Install bridge unavailable' }), {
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
        'button,a,[role="button"],[role="menuitem"],[role="tab"],select,summary{touch-action:manipulation;cursor:pointer;}' +
        'button:disabled,select:disabled,input:disabled{cursor:not-allowed;}' +
        '#zr-update-banner button:hover{opacity:0.88;}' +
        '#zr-update-banner button:active{transform:scale(0.97);}' +
        ':is(button,a,[role="button"],[role="switch"],select,input,textarea):focus-visible{outline:2px solid #0284C7;outline-offset:2px;}' +
        ':is(html.dark,[data-theme="dark"]) :is(button,a,[role="button"],[role="switch"],select,input,textarea):focus-visible{outline-color:#38BDF8;}' +
        '[data-testid="mobile-layout"] [data-media-drop-scope] > [data-sidebar-scroll-container="true"]{isolation:isolate;z-index:0;}' +
        '[data-testid="mobile-layout"] [data-media-drop-scope] > div:has(.surface-composer){position:relative;z-index:20;}' +
        '[role="listbox"][data-mention-menu]{z-index:35 !important;}';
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
      if (typeof url === 'string' && /^https?:\/\//i.test(url)) {
        var isLocal = false;
        try {
          var parsedUrl = new URL(url, window.location.href);
          var host = (parsedUrl.hostname || '').toLowerCase();
          isLocal = host === '127.0.0.1' || host === 'localhost' || host === '::1' || host === '[::1]';
        } catch (_) {}
        if (!isLocal && window.Android && typeof window.Android.openUrl === 'function') {
          window.Android.openUrl(url);
          return null;
        }
      }
      return origOpen ? origOpen.call(window, url, target, features) : null;
    };
    function checkReady() {
      if (signaled) return;
      var root = document.getElementById('root');
      if (root && root.childElementCount > 0 && root.textContent && root.textContent.trim().length > 0) {
        signaled = true;
        try {
          if (window.Android && typeof window.Android.onUiReady === 'function') {
            window.Android.onUiReady();
          }
        } catch (_) {}
      }
    }
    checkReady();
    if (!signaled) {
      var obs = new MutationObserver(function () {
        checkReady();
        if (signaled) obs.disconnect();
      });
      obs.observe(document.documentElement, { childList: true, subtree: true });
    }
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
