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

  // Load ZR Android plugins catalog from GitHub for live Marketplace fusion.
  function loadZrCatalog() {
    if (catalogPromise) return catalogPromise;
    var url =
      (window.__APP_CONFIG__ && window.__APP_CONFIG__.pluginsCatalogUrl) ||
      'https://raw.githubusercontent.com/zamallrock/antigravity-android-zr-plugins/main/catalog.json';
    catalogPromise = (async function () {
      try {
        var ac = typeof AbortController !== 'undefined' ? new AbortController() : null;
        var tid = ac ? setTimeout(function () { ac.abort(); }, 3500) : null;
        var res = await origFetch(url, ac ? { signal: ac.signal } : undefined);
        if (tid) clearTimeout(tid);
        if (res && res.ok) return await res.json();
      } catch (_) {}
      return { search: { customizations: [], groups: [] }, details: {} };
    })();
    return catalogPromise;
  }

  // Intercept ConnectRPC JSON Marketplace calls without patching upstream main.js.
  var origFetch = window.fetch ? window.fetch.bind(window) : null;
  if (origFetch) {
    window.fetch = async function (input, init) {
      var url = typeof input === 'string' ? input : input && input.url ? input.url : '';
      if (url.indexOf('/SearchMarketplace') >= 0) {
        var catP = loadZrCatalog();
        var liveRes = await origFetch(input, init);
        try {
          var ct = liveRes.headers.get('content-type') || '';
          if (liveRes.ok && ct.indexOf('application/json') >= 0) {
            var body = await liveRes.clone().json();
            var cat = await catP;
            var zrItems = (cat && cat.search && cat.search.customizations) || [];
            var zrGroups = (cat && cat.search && cat.search.groups) || [];
            if (zrItems.length > 0) {
              var seen = new Set(zrItems.map(function (x) { return x.id; }));
              var liveItems = (body.customizations || []).filter(function (x) { return !seen.has(x.id); });
              body.customizations = zrItems.concat(liveItems);
              var gSeen = new Set(zrGroups.map(function (g) { return g.id; }));
              var liveGroups = (body.groups || []).filter(function (g) { return !gSeen.has(g.id); });
              body.groups = zrGroups.concat(liveGroups);
              return new Response(JSON.stringify(body), {
                status: liveRes.status,
                statusText: liveRes.statusText,
                headers: liveRes.headers,
              });
            }
          }
        } catch (_) {}
        return liveRes;
      }

      if (url.indexOf('/GetMarketplaceCustomization') >= 0 && init && typeof init.body === 'string') {
        try {
          var detReq = JSON.parse(init.body);
          var detId = detReq && detReq.id ? String(detReq.id) : '';
          var detCat = await loadZrCatalog();
          var detList = (detCat && detCat.search && detCat.search.customizations) || [];
          var detHit = detList.find(function (x) { return x.id === detId; });
          if (detHit) {
            return new Response(JSON.stringify({ customization: detHit }), {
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
          var cat2 = await loadZrCatalog();
          var zrList = (cat2 && cat2.search && cat2.search.customizations) || [];
          var hit = zrList.find(function (x) { return x.id === id; });
          if (hit && window.Android && typeof window.Android.installMarketplacePlugin === 'function') {
            var pname = id.split('/').pop();
            var archiveUrl = (hit.source && hit.source.archive && hit.source.archive.url) || '';
            var rawOut = window.Android.installMarketplacePlugin(pname, archiveUrl);
            return new Response(rawOut, {
              status: 200,
              headers: { 'Content-Type': 'application/json' },
            });
          }
        } catch (_) {}
      }

      return origFetch(input, init);
    };
  }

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
