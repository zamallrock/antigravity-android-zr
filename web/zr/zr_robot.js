(function () {
  'use strict';

  var DOCK_ID = 'zr-robot-dock';
  var HOME_BG_ID = 'zr-home-bg';
  var CANVAS_ID = 'zr-robot-2b-canvas';
  var STYLE_ID = 'zr-robot-dock-css';
  var W = 640;
  var H = 480;

  var pollTimer = null;
  var pollIntervalMs = 0;
  var rafId = 0;
  var idleTimer = 0;
  var domObserver = null;
  var obsQueued = false;
  var obsFastTimer = 0;
  var obsDebounceTimer = 0;
  var obsMicroGen = 0;
  var obsMicroCount = 0;
  var obsMicroWindowStart = 0;
  var obsInSync = false;
  var stableViewportW = 0;
  var stableViewportH = 0;
  var lastState = null;
  var lastStateAtMs = 0;

  // Persistent DOM & image refs (survives React unmounting Chat A -> Home -> Chat B!)
  var homeBgEl = null;
  var homeLoadedMtime = -1;
  var homeImgReady = false;
  var homeImgLoadSeq = 0;
  var nextHomeRetryAt = 0;
  var homeAnchorRaf = 0;
  var dockEl = null;
  var canvasEl = null;
  var ctx2d = null;
  var baseImg = null;
  var thinkImg = null;
  var cleanBase = null;
  var cleanThink = null;
  var zrBlurCache = null;
  var leftHandPatch = null;
  var rightHandPatch = null;
  var assetReady = false;
  var loadedMtime = -1;

  // Smooth phase transition weights
  var currentPhase = 'idle';
  var wThink = 0;
  var wTool = 0;
  var wDone = 0;
  var doneActive = false;
  var doneElapsed = 0;
  var lastDonePlayedMs = 0;

  // Triple-signal live reactivity (Rust hooks + Composer typing + UI Stop button)
  var userTypingUntil = 0;
  var wasAgentRunning = false;
  var agentRunStartedAt = 0;
  var uiDoneSeq = 0;
  var inputListenersBound = false;

  var animT = 0;
  var lastTs = 0;

  var reducedMotion = false;
  var rmQuery = null;
  try {
    rmQuery = window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)');
    reducedMotion = !!(rmQuery && rmQuery.matches);
    if (rmQuery && typeof rmQuery.addEventListener === 'function') {
      rmQuery.addEventListener('change', function (ev) {
        reducedMotion = !!(ev && ev.matches);
        if (reducedMotion) {
          stopLoop();
          if (dockEl && dockEl.isConnected && assetReady) drawFrame(animT);
        } else if (dockEl && dockEl.isConnected && assetReady && !document.hidden) {
          startLoop();
        }
      });
    }
  } catch (_) {}

  function hasBridge() {
    return !!(window.Android && typeof window.Android.getZrRobotState === 'function');
  }

  function readState(force) {
    var now = Date.now();
    if (!force && lastState && (now - lastStateAtMs) < 350) {
      return lastState;
    }
    var fallback = { installed: false, pluginEnabled: false, robotEnabled: false, hasLiveAsset: false, hasHomeAsset: false, assetMtime: 0, homeMtime: 0, phase: 'idle', updatedAtMs: 0 };
    if (!hasBridge()) {
      lastState = fallback;
      lastStateAtMs = now;
      return fallback;
    }
    try {
      var raw = String(window.Android.getZrRobotState() || '');
      lastState = raw ? JSON.parse(raw) : fallback;
      lastStateAtMs = now;
      return lastState;
    } catch (_) {
      lastState = fallback;
      lastStateAtMs = now;
      return fallback;
    }
  }

  function isElementVisible(el, minW, minH, allowFadingOpacity) {
    if (!el || !el.isConnected || !el.getBoundingClientRect) return false;
    var cur = el;
    var depth = 0;
    while (cur && cur.nodeType === 1 && depth < 12) {
      if (cur.getAttribute('aria-hidden') === 'true' || cur.getAttribute('data-state') === 'closed') {
        return false;
      }
      cur = cur.parentNode;
      depth++;
    }
    var r = el.getBoundingClientRect();
    var vw = window.innerWidth || 360;
    var vh = window.innerHeight || 700;
    if (r.width < (minW || 12) || r.height < (minH || 12)) return false;
    if (r.right <= 8 || r.left >= vw - 8 || r.bottom <= 8 || r.top >= vh - 8) return false;
    try {
      var cs = window.getComputedStyle(el);
      if (!cs || cs.display === 'none' || cs.visibility === 'hidden') {
        return false;
      }
      var op = parseFloat(cs.opacity || '1');
      if (op < 0.05) {
        var isFadingIn = !!(
          allowFadingOpacity && (
            (el.classList && (el.classList.contains('animate-fade-in') || el.classList.contains('animate-in'))) ||
            (cs.animationName && cs.animationName !== 'none')
          )
        );
        if (!isFadingIn) return false;
      }
    } catch (_) {}
    return true;
  }

  function hasBlockingOverlay() {
    var appScr = document.getElementById('zr-application-screen');
    if (appScr && appScr.classList && appScr.classList.contains('open')) return true;
    var nodes = document.querySelectorAll('[role="dialog"], [role="alertdialog"]');
    for (var i = 0; i < nodes.length; i++) {
      var n = nodes[i];
      if (!n || n.id === DOCK_ID || (n.closest && n.closest('#' + DOCK_ID))) continue;
      if (isElementVisible(n, 160, 120)) return true;
    }
    return false;
  }

  function hasNativeHomeWallpaper() {
    var homeWp = document.querySelector('[data-plugin-theme-wallpaper="home"]');
    if (homeWp && homeWp.parentNode && isElementVisible(homeWp.parentNode, 120, 120)) return true;
    var homeImg = document.querySelector('[data-testid="plugin-theme-home-wallpaper"]');
    if (homeImg && homeImg.parentNode && homeImg.parentNode.parentNode && isElementVisible(homeImg.parentNode.parentNode, 120, 120)) return true;
    return false;
  }

  function hasActiveChatView() {
    var chatWp = document.querySelector('[data-plugin-theme-wallpaper="chat"]');
    if (chatWp && chatWp.parentNode && isElementVisible(chatWp.parentNode, 180, 80)) return true;
    var backHdr = document.querySelector('[data-testid="mobile-back-stack-header"]');
    if (backHdr && isElementVisible(backHdr, 80, 18)) return true;
    var convView = document.querySelector('[data-testid="conversation-view"]');
    if (convView && isElementVisible(convView, 180, 80)) return true;
    return false;
  }

  function isInsideBottomSheet(el) {
    return !!(el && el.closest && el.closest('[data-bottom-sheet-popup]'));
  }

  function findMobileHomeHost() {
    if (hasActiveChatView() || hasNativeHomeWallpaper()) return null;
    // Exact Antigravity Mobile Home: <div data-media-drop-scope> inside [data-testid="mobile-layout"]
    var mLayout = document.querySelector('[data-testid="mobile-layout"]');
    var scrollEls = document.querySelectorAll('[data-testid="mobile-layout"] [data-sidebar-scroll-container="true"]');
    for (var i = 0; i < scrollEls.length; i++) {
      var scrollEl = scrollEls[i];
      if (!scrollEl || isInsideBottomSheet(scrollEl) || !isElementVisible(scrollEl, 140, 60)) continue;
      var dropHost = scrollEl.closest ? scrollEl.closest('[data-media-drop-scope]') : null;
      if (dropHost && !isInsideBottomSheet(dropHost) && !dropHost.querySelector('[data-testid="conversation-view"]') && isElementVisible(dropHost, 160, 60, true)) {
        return dropHost;
      }
      if (mLayout && isElementVisible(mLayout, 160, 60)) return mLayout;
    }
    var concierge = document.querySelector('[data-testid="mobile-home-concierge"]');
    if (concierge && !isInsideBottomSheet(concierge) && isElementVisible(concierge, 60, 16)) {
      var cHost = concierge.closest ? concierge.closest('[data-media-drop-scope]') : null;
      if (cHost && !isInsideBottomSheet(cHost) && isElementVisible(cHost, 160, 60, true)) return cHost;
      if (mLayout && isElementVisible(mLayout, 160, 60)) return mLayout;
    }
    var sidebars = document.querySelectorAll('[data-testid="conversation-list-sidebar"]');
    for (var j = 0; j < sidebars.length; j++) {
      var sidebar = sidebars[j];
      if (!sidebar || isInsideBottomSheet(sidebar) || !isElementVisible(sidebar, 120, 1)) continue;
      var sHost = sidebar.closest ? sidebar.closest('[data-media-drop-scope]') : null;
      if (sHost && !isInsideBottomSheet(sHost) && !sHost.querySelector('[data-testid="conversation-view"]') && isElementVisible(sHost, 160, 60, true)) {
        return sHost;
      }
      if (mLayout && isElementVisible(mLayout, 160, 60)) return mLayout;
    }
    var greet = document.querySelector('[data-testid="home-greeting"]');
    if (greet && isElementVisible(greet, 80, 20)) {
      return (greet.closest && greet.closest('.agy-home')) || document.body;
    }
    return null;
  }

  function isOnMobileHomeScreen() {
    return !!findMobileHomeHost();
  }

  function isOnHomeScreen() {
    return hasNativeHomeWallpaper() || isOnMobileHomeScreen();
  }

  function findChatContext() {
    var chatWp = document.querySelector('[data-plugin-theme-wallpaper="chat"]');
    if (chatWp && chatWp.parentNode && isElementVisible(chatWp.parentNode, 180, 80)) {
      return { host: chatWp.parentNode, chatWp: chatWp, mode: 'sibling' };
    }
    // Never mount Chat desk robot over Home screen (Desktop OR Mobile sidebar landing)!
    if (isOnHomeScreen()) return null;

    var convView = document.querySelector('[data-testid="conversation-view"]');
    if (convView && isElementVisible(convView, 180, 80)) {
      return { host: convView, chatWp: chatWp, mode: 'firstChild' };
    }
    var backHdr = document.querySelector('[data-testid="mobile-back-stack-header"]');
    if (backHdr && isElementVisible(backHdr, 80, 18)) {
      return { host: document.body, chatWp: chatWp, mode: 'fixed' };
    }
    return null;
  }

  function isAgentRunningInUi() {
    var stopBtns = document.querySelectorAll('[data-testid="send-button-loading"], [data-testid="send-button-pending"]');
    for (var i = 0; i < stopBtns.length; i++) {
      if (isElementVisible(stopBtns[i], 14, 14)) return true;
    }
    var sendWrap = document.querySelector('[data-testid="chat-composer-send-wrapper"]');
    if (sendWrap && isElementVisible(sendWrap, 16, 16)) {
      var btns = sendWrap.querySelectorAll('button');
      for (var j = 0; j < btns.length; j++) {
        var b = btns[j];
        if (!isElementVisible(b, 16, 16)) continue;
        var lbl = ((b.getAttribute('aria-label') || '') + ' ' + (b.getAttribute('title') || '')).toLowerCase();
        if (lbl.indexOf('stop') >= 0 || lbl.indexOf('cancel') >= 0 || lbl.indexOf('henti') >= 0 || lbl.indexOf('batal') >= 0) {
          return true;
        }
      }
    }
    return false;
  }

  function isComposerTarget(target) {
    if (!target || target.nodeType !== 1) return false;
    if (target.closest && target.closest('#zr-application-screen')) return false;
    if (target.getAttribute && target.getAttribute('data-lexical-editor') === 'true') return true;
    if (target.isContentEditable || target.tagName === 'TEXTAREA') return true;
    if (target.closest && target.closest('[data-lexical-editor="true"], .surface-composer, .agy-composer-footer')) return true;
    return false;
  }

  var lastTypingSyncAt = 0;
  function onComposerActivity(ev) {
    if (!dockEl || !assetReady) return;
    if (!isComposerTarget(ev && ev.target)) return;
    var now = Date.now();
    userTypingUntil = now + 1400;
    if (currentPhase === 'tool' && now - lastTypingSyncAt < 350) return;
    lastTypingSyncAt = now;
    sync();
  }

  function bindInputListeners() {
    if (inputListenersBound) return;
    inputListenersBound = true;
    document.addEventListener('input', onComposerActivity, true);
    document.addEventListener('keydown', onComposerActivity, true);
  }

  function unbindInputListeners() {
    if (!inputListenersBound) return;
    inputListenersBound = false;
    document.removeEventListener('input', onComposerActivity, true);
    document.removeEventListener('keydown', onComposerActivity, true);
  }

  function clearHomeAnchorRaf() {
    if (homeAnchorRaf) {
      try { cancelAnimationFrame(homeAnchorRaf); } catch (_) {}
      homeAnchorRaf = 0;
    }
  }

  function syncHomeBgAnchor(explicitHost) {
    if (!homeBgEl) return;
    var host = explicitHost || homeBgEl.parentNode;
    if (!host || host.nodeType !== 1) return;
    var hostTop = 0;
    if (host !== document.body && host.getBoundingClientRect) {
      var mLayout = host.closest ? host.closest('[data-testid="mobile-layout"]') : null;
      if (mLayout && mLayout !== host && mLayout.getBoundingClientRect) {
        var delta = host.getBoundingClientRect().top - mLayout.getBoundingClientRect().top;
        if (isFinite(delta) && delta >= 0 && delta <= 180) {
          hostTop = Math.round(delta);
        }
      } else if (mLayout !== host && (window.scrollY || 0) === 0) {
        var rTop = host.getBoundingClientRect().top;
        if (isFinite(rTop) && rTop >= 0 && rTop <= 180) {
          hostTop = Math.round(rTop);
        }
      }
    }
    try {
      var nextVal = hostTop + 'px';
      if (homeBgEl.style.getPropertyValue('--zr-home-host-top') !== nextVal) {
        homeBgEl.style.setProperty('--zr-home-host-top', nextVal);
      }
    } catch (_) {}
  }

  function updateStableViewportHeight() {
    var w = Math.round(window.innerWidth || (document.documentElement && document.documentElement.clientWidth) || 0);
    var h = Math.round(window.innerHeight || (document.documentElement && document.documentElement.clientHeight) || 0);
    var vv = window.visualViewport;
    if (vv && Math.abs((vv.scale || 1) - 1) <= 0.01) {
      var vw = Math.round(vv.width || 0);
      var vh = Math.round(vv.height || 0);
      if (w <= 0 && vw > 0) w = vw;
      if (vh > h) h = vh;
    }
    if (w <= 0 || h <= 0) return;
    if (stableViewportW === 0 || Math.abs(w - stableViewportW) > 16) {
      stableViewportW = w;
      stableViewportH = h;
    } else if (h > stableViewportH) {
      stableViewportH = h;
    }
    try {
      if (document.documentElement && document.documentElement.style) {
        document.documentElement.style.setProperty('--zr-full-vh', stableViewportH + 'px');
      }
    } catch (_) {}
    syncHomeBgAnchor();
  }

  function ensureStyle() {
    updateStableViewportHeight();
    if (document.getElementById(STYLE_ID) || !document.head) return;
    var st = document.createElement('style');
    st.id = STYLE_ID;
    st.textContent = [
      '@keyframes zr-soft-in {',
      '  0% { opacity: 0; }',
      '  100% { opacity: 1; }',
      '}',
      '#' + HOME_BG_ID + ' {',
      '  position: absolute;',
      '  inset: 0;',
      '  z-index: -10;',
      '  pointer-events: none;',
      '  overflow: hidden;',
      '  display: block;',
      '  user-select: none;',
      '  -webkit-user-select: none;',
      '  opacity: 0;',
      '}',
      '#' + HOME_BG_ID + '.zr-home-ready {',
      '  opacity: 1;',
      '}',
      '#' + HOME_BG_ID + '.zr-home-ready.zr-home-fade {',
      '  animation: zr-soft-in 120ms ease-out both;',
      '}',
      '#' + HOME_BG_ID + '.zr-home-fixed {',
      '  position: fixed;',
      '  z-index: 0;',
      '}',
      '#' + HOME_BG_ID + ' img {',
      '  position: absolute;',
      '  top: calc(var(--zr-full-vh, 100vh) * 0.53 - var(--zr-home-host-top, 48px));',
      '  left: 50%;',
      '  width: 100%;',
      '  max-width: 680px;',
      '  height: auto;',
      '  transform: translate(-50%, -50%);',
      '  display: block;',
      '  opacity: 0.72;',
      '}',
      '#' + HOME_BG_ID + '.zr-home-fixed img {',
      '  top: calc(var(--zr-full-vh, 100vh) * 0.50);',
      '}',
      '#' + DOCK_ID + ' {',
      '  position: absolute;',
      '  inset: 0;',
      '  pointer-events: none;',
      '  overflow: hidden;',
      '  display: block;',
      '  user-select: none;',
      '  -webkit-user-select: none;',
      '  opacity: 0;',
      '}',
      '#' + DOCK_ID + '.zr-robot-fixed {',
      '  position: fixed;',
      '  z-index: 0;',
      '}',
      '#' + DOCK_ID + '.zr-robot-ready {',
      '  opacity: 1;',
      '  animation: zr-soft-in 120ms ease-out both;',
      '}',
      '@media (prefers-reduced-motion: reduce) {',
      '  #' + HOME_BG_ID + '.zr-home-fade, #' + DOCK_ID + '.zr-robot-ready { animation: none; }',
      '}',
      '#' + CANVAS_ID + ' {',
      '  position: absolute;',
      '  top: calc(var(--zr-full-vh, 100vh) * 0.46);',
      '  left: 50%;',
      '  width: 100%;',
      '  max-width: 680px;',
      '  height: auto;',
      '  aspect-ratio: 4 / 3;',
      '  display: block;',
      '  pointer-events: none;',
      '  transform: translate(-50%, -50%);',
      '  opacity: 0.44;',
      '}',
      '#' + DOCK_ID + '.zr-robot-fixed #' + CANVAS_ID + ' {',
      '  top: calc(var(--zr-full-vh, 100vh) * 0.49);',
      '}',
      '[data-media-drop-scope]:has(> #' + HOME_BG_ID + '),',
      '[data-testid="mobile-layout"]:has(> #' + HOME_BG_ID + '),',
      '[data-testid="conversation-view"]:has(> #' + DOCK_ID + ') {',
      '  position: relative;',
      '  isolation: isolate;',
      '}',
      'html.zr-live-robot-active [data-plugin-theme-wallpaper="chat"],',
      '[data-plugin-theme-wallpaper="chat"][data-zr-live-hidden="1"] {',
      '  opacity: 0 !important;',
      '  visibility: hidden !important;',
      '  transition: none !important;',
      '}'
    ].join('\n');
    document.head.appendChild(st);
  }

  function setStaticWallpaperHidden(hidden) {
    try {
      if (document.documentElement) {
        if (hidden) document.documentElement.classList.add('zr-live-robot-active');
        else document.documentElement.classList.remove('zr-live-robot-active');
      }
      var nodes = document.querySelectorAll('[data-plugin-theme-wallpaper="chat"]');
      for (var i = 0; i < nodes.length; i++) {
        if (hidden) nodes[i].setAttribute('data-zr-live-hidden', '1');
        else nodes[i].removeAttribute('data-zr-live-hidden');
      }
    } catch (_) {}
  }

  function buildBlurredZr() {
    try {
      var off = document.createElement('canvas');
      off.width = 180;
      off.height = 135;
      var o = off.getContext('2d');
      if (!o) return null;
      o.save();
      if ('filter' in o) o.filter = 'blur(3.0px)';
      o.translate(90, 68);
      o.scale(0.18, 0.18);
      o.translate(-501.5, -512);
      var drawP = function (d, col) {
        if (typeof Path2D === 'function') {
          o.fillStyle = col;
          o.fill(new Path2D(d));
        }
      };
      drawP('M 544 554 L 672 554 L 830 730 L 700 730 Z', '#9333EA');
      drawP('M 205 294 L 658 294 A 138 138 0 0 1 658 570 L 552 570 L 497 642 L 380 642 L 506 483 L 651 483 A 51 51 0 0 0 651 381 L 261 381 Z', '#7E22CE');
      drawP('M 288 730 L 362 638 L 580 638 L 580 730 Z', '#6B21A8');
      drawP('M 445 381 L 564 381 L 292 730 L 173 730 Z', '#A855F7');
      o.restore();
      return off;
    } catch (_) {
      return null;
    }
  }

  // Exact 3x-zoom verified inner screen quad strictly INSIDE Monitor 2 grey bezel on 640x480
  function clipMonitorCodeArea(c) {
    c.beginPath();
    c.moveTo(384, 173);
    c.lineTo(542, 183);
    c.lineTo(530, 297);
    c.lineTo(374, 279);
    c.closePath();
  }

  function clipLaptopLid(c) {
    c.beginPath();
    c.moveTo(346, 304);
    c.lineTo(484, 274);
    c.lineTo(489, 281);
    c.lineTo(458, 386);
    c.lineTo(318, 434);
    c.closePath();
  }

  function buildFeatheredPatch(src, sx, sy, sw, sh) {
    try {
      var off = document.createElement('canvas');
      off.width = sw;
      off.height = sh;
      var o = off.getContext('2d');
      if (!o) return null;
      o.drawImage(src, sx, sy, sw, sh, 0, 0, sw, sh);
      o.globalCompositeOperation = 'destination-in';
      var g = o.createRadialGradient(sw / 2, sh / 2, Math.min(sw, sh) * 0.22, sw / 2, sh / 2, Math.min(sw, sh) * 0.5);
      g.addColorStop(0, 'rgba(0,0,0,1)');
      g.addColorStop(0.75, 'rgba(0,0,0,0.95)');
      g.addColorStop(1, 'rgba(0,0,0,0)');
      o.fillStyle = g;
      o.fillRect(0, 0, sw, sh);
      return off;
    } catch (_) {
      return null;
    }
  }

  function buildCleanBase(img) {
    var off = document.createElement('canvas');
    off.width = W;
    off.height = H;
    var o = off.getContext('2d');
    if (!o) return img;
    o.drawImage(img, 0, 0, W, H);

    // Erase static grey code lines strictly inside Monitor 2 inner screen -> clean dark screen + softly blurred purple ZR
    o.save();
    clipMonitorCodeArea(o);
    o.clip();
    o.fillStyle = '#101118';
    o.fillRect(370, 170, 178, 132);
    if (zrBlurCache) {
      o.globalAlpha = 0.54;
      o.save();
      o.translate(456, 236);
      o.transform(1, 0.068, -0.05, 0.96, 0, 0);
      o.drawImage(zrBlurCache, -66, -50, 132, 100);
      o.restore();
    }
    o.restore();

    // Re-paste clean foreground laptop lid on top
    o.save();
    clipLaptopLid(o);
    o.clip();
    o.drawImage(img, 0, 0, W, H);
    o.restore();
    return off;
  }

  function roundRectSafe(c, x, y, w, h, r) {
    if (typeof c.roundRect === 'function') {
      c.roundRect(x, y, w, h, r);
      return;
    }
    c.rect(x, y, w, h);
  }

  function drawFrame(t) {
    if (!ctx2d || !cleanBase || !assetReady) return;
    var ctx = ctx2d;
    ctx.clearRect(0, 0, W, H);

    // Smooth real studio keyframe crossfade: Idle/Typing (live-zr-2b) <-> real Thinking hand-on-chin (live-zr-2b-think)
    var thinkEase = wThink <= 0 ? 0 : (wThink >= 1 ? 1 : (wThink * wThink * (3 - 2 * wThink)));
    if (cleanThink && thinkEase > 0.005) {
      if (thinkEase < 0.995) {
        ctx.save();
        ctx.globalAlpha = 1 - thinkEase;
        ctx.drawImage(cleanBase, 0, 0, W, H);
        ctx.restore();
      }
      ctx.save();
      ctx.globalAlpha = thinkEase;
      ctx.drawImage(cleanThink, 0, 0, W, H);
      ctx.restore();
    } else {
      ctx.drawImage(cleanBase, 0, 0, W, H);
    }

    var canAnim = !reducedMotion && !document.hidden;
    var working = wThink > 0.05 || wTool > 0.05;
    var blinkPeriod = wTool > 0.5 ? 0.36 : (wThink > 0.5 ? 0.85 : 1.9);
    var ledOn = !canAnim || ((t % blinkPeriod) < blinkPeriod * 0.52);

    // Monitor 2: scrolling code or emerald done checkmark.
    ctx.save();
    clipMonitorCodeArea(ctx);
    ctx.clip();

    if (wDone < 0.88) {
      ctx.save();
      ctx.globalAlpha = Math.max(0, 1 - wDone * 1.35);
      var scrollSpeed = !canAnim ? 0 : (wTool * 44 + wThink * 12);
      var lineGap = 9.4;
      var offset = (t * scrollSpeed) % (lineGap * 7);
      var specs = [
        [0, 28, 38], [12, 20, 44], [12, 36, 24], [20, 26, 34],
        [12, 42, 18], [0, 22, 32], [12, 30, 28]
      ];
      ctx.translate(392, 179);
      ctx.transform(1, 0.066, -0.05, 0.98, 0, 0);
      for (var i = 0; i < 12; i++) {
        var sp = specs[i % specs.length];
        var lx = 6 + sp[0];
        var ly = 4 + i * lineGap - offset;
        if (ly < 1 || ly > 94) continue;
        var hiA = working ? 0.86 : 0.46;
        var loA = working ? 0.46 : 0.28;
        ctx.fillStyle = i % 2 === 0 ? ('rgba(244,244,252,' + hiA + ')') : ('rgba(186,188,208,' + loA + ')');
        ctx.beginPath(); roundRectSafe(ctx, lx, ly, sp[1], 2.4, 1.0); ctx.fill();
        ctx.fillStyle = 'rgba(168,170,192,' + loA + ')';
        ctx.beginPath(); roundRectSafe(ctx, lx + sp[1] + 6, ly, sp[2], 2.4, 1.0); ctx.fill();
      }
      if (ledOn) {
        var curX = 18 + (working && canAnim ? ((Math.floor(t * (wTool > 0.5 ? 12 : 4)) * 10) % 68) : 22);
        ctx.fillStyle = 'rgba(255,255,255,0.92)';
        ctx.fillRect(curX, 60, 4.6, 6.2);
      }
      ctx.restore();
    }

    if (wDone > 0.04) {
      var pop = Math.min(1.06, wDone * 1.12);
      ctx.save();
      ctx.globalAlpha = Math.min(1, wDone * 1.15);
      ctx.translate(458, 236);
      ctx.transform(1, 0.075, -0.04, 0.96, 0, 0);
      ctx.scale(pop, pop);

      var cg = ctx.createRadialGradient(0, 0, 4, 0, 0, 36);
      cg.addColorStop(0, 'rgba(52, 211, 153, 0.38)');
      cg.addColorStop(1, 'rgba(52, 211, 153, 0)');
      ctx.fillStyle = cg;
      ctx.beginPath(); ctx.arc(0, 0, 36, 0, Math.PI * 2); ctx.fill();

      ctx.strokeStyle = '#34D399';
      ctx.lineWidth = 7.5;
      ctx.lineCap = 'round';
      ctx.lineJoin = 'round';
      ctx.beginPath();
      ctx.moveTo(-19, 2);
      ctx.lineTo(-5, 16);
      ctx.lineTo(21, -14);
      ctx.stroke();

      ctx.strokeStyle = '#A7F3D0';
      ctx.lineWidth = 2.0;
      ctx.stroke();
      ctx.restore();
    }
    ctx.restore();

    // Feathered finger micro-tap overlays while typing.
    if (wTool > 0.05 && canAnim) {
      var spd = 23;
      var tapL = Math.max(0, Math.sin(t * spd));
      var tapR = Math.max(0, Math.sin(t * spd + Math.PI));
      if (leftHandPatch) ctx.drawImage(leftHandPatch, 224, 344 - tapL * 2.8 * wTool);
      if (rightHandPatch) ctx.drawImage(rightHandPatch, 296, 326 - tapR * 2.8 * wTool);

      ctx.save();
      ctx.globalAlpha = wTool;
      if (tapL > 0.55) {
        ctx.strokeStyle = 'rgba(255,255,255,0.82)';
        ctx.lineWidth = 1.7; ctx.lineCap = 'round';
        ctx.beginPath();
        ctx.moveTo(254, 347); ctx.lineTo(250, 341);
        ctx.moveTo(261, 345); ctx.lineTo(262, 339);
        ctx.stroke();
      }
      if (tapR > 0.55) {
        ctx.strokeStyle = 'rgba(255,255,255,0.82)';
        ctx.lineWidth = 1.7; ctx.lineCap = 'round';
        ctx.beginPath();
        ctx.moveTo(312, 326); ctx.lineTo(310, 320);
        ctx.moveTo(319, 328); ctx.lineTo(323, 322);
        ctx.stroke();
      }
      ctx.restore();
    }

    // Re-clip foreground laptop lid cleanly over Monitor 2 & right hand
    if (baseImg) {
      ctx.save();
      clipLaptopLid(ctx);
      ctx.clip();
      ctx.drawImage(baseImg, 0, 0, W, H);
      ctx.restore();
    }

    // Antenna LED and ear-cup ring (tracks 221.5,77 -> 213,77 in thinking pose).
    var ax = 221.5 + (213.0 - 221.5) * thinkEase;
    var ay = 77.0;
    if (!ledOn && wDone < 0.3) {
      ctx.fillStyle = 'rgba(14, 14, 20, 0.72)';
      ctx.beginPath(); ctx.arc(ax, ay, 7.2, 0, Math.PI * 2); ctx.fill();
    } else if (working || wDone > 0.2) {
      var ag = ctx.createRadialGradient(ax, ay, 2, ax, ay, wTool > 0.5 ? 19 : 14);
      if (wDone > 0.4) {
        ag.addColorStop(0, 'rgba(167,243,208,0.95)');
        ag.addColorStop(0.5, 'rgba(52,211,153,0.34)');
        ag.addColorStop(1, 'rgba(52,211,153,0)');
      } else {
        ag.addColorStop(0, 'rgba(255,255,255,0.92)');
        ag.addColorStop(0.45, 'rgba(255,255,255,0.30)');
        ag.addColorStop(1, 'rgba(255,255,255,0)');
      }
      ctx.fillStyle = ag;
      ctx.beginPath(); ctx.arc(ax, ay, 19, 0, Math.PI * 2); ctx.fill();
    }

    if ((working || wDone > 0.3) && ledOn) {
      ctx.save();
      ctx.translate(144, 215);
      ctx.rotate(-0.08);
      ctx.strokeStyle = wDone > 0.4 ? 'rgba(52,211,153,0.65)' : (wTool > 0.5 ? 'rgba(255,255,255,0.68)' : 'rgba(255,255,255,0.36)');
      ctx.lineWidth = 2.2;
      ctx.beginPath(); ctx.ellipse(0, 0, 12.5, 22.5, 0, 0, Math.PI * 2); ctx.stroke();
      ctx.restore();
    }

    // Visor eyes (640x480 coords: L 220.5,221.5; R 279.5,219.0).
    var eyeCycle = wTool > 0.5 ? 2.7 : 3.6;
    var cPos = t % eyeCycle;
    var blinkAmt = 0;
    if (canAnim) {
      if (cPos > eyeCycle - 0.18) {
        blinkAmt = Math.sin(((cPos - (eyeCycle - 0.18)) / 0.18) * Math.PI);
      } else if (!working && wDone < 0.2 && cPos > eyeCycle - 0.44 && cPos < eyeCycle - 0.30) {
        blinkAmt = Math.sin(((cPos - (eyeCycle - 0.44)) / 0.14) * Math.PI);
      }
    }

    if (wDone > 0.35 && blinkAmt < 0.4) {
      ctx.save();
      ctx.globalAlpha = Math.min(1, (wDone - 0.2) * 1.4);
      ctx.fillStyle = '#07070D';
      ctx.fillRect(208, 205, 26, 33);
      ctx.fillRect(269, 203, 22, 33);
      ctx.strokeStyle = '#FFFFFF';
      ctx.lineWidth = 4.6;
      ctx.lineCap = 'round';
      ctx.beginPath();
      ctx.arc(220.5, 226, 9.5, Math.PI * 1.14, Math.PI * 1.86);
      ctx.stroke();
      ctx.beginPath();
      ctx.arc(279.5, 224, 8.2, Math.PI * 1.14, Math.PI * 1.86);
      ctx.stroke();
      ctx.restore();
    } else if (blinkAmt > 0.02) {
      ctx.fillStyle = '#07070D';
      ctx.fillRect(208, 205, 26, 32 * blinkAmt + 2);
      ctx.fillRect(269, 203, 22, 32 * blinkAmt + 2);
    }

    if (wTool > 0.1 && canAnim) {
      var flick = (0.06 + 0.04 * Math.sin(t * 16)) * wTool;
      var vg = ctx.createRadialGradient(272, 232, 4, 252, 220, 48);
      vg.addColorStop(0, 'rgba(255,255,255,' + flick + ')');
      vg.addColorStop(1, 'rgba(255,255,255,0)');
      ctx.fillStyle = vg;
      ctx.beginPath(); ctx.arc(252, 220, 48, 0, Math.PI * 2); ctx.fill();
    }

    if (wThink > 0.08) {
      ctx.save();
      ctx.globalAlpha = wThink * 0.90;
      for (var d = 0; d < 3; d++) {
        var bounce = canAnim ? Math.max(0, Math.sin(t * 4.2 - d * 0.9)) * 3.8 : 0;
        ctx.fillStyle = bounce > 1.6 ? '#FFFFFF' : '#A1A1B2';
        ctx.beginPath();
        ctx.arc(304 + d * 11, 134 - bounce, 2.8, 0, Math.PI * 2);
        ctx.fill();
      }
      ctx.restore();
    }
  }

  function stopLoop() {
    if (rafId) {
      cancelAnimationFrame(rafId);
      rafId = 0;
    }
    if (idleTimer) {
      clearTimeout(idleTimer);
      idleTimer = 0;
    }
  }

  function startLoop() {
    if (rafId || idleTimer || !dockEl || !dockEl.isConnected || !assetReady || document.hidden) return;
    drawFrame(animT);
    if (reducedMotion) return;
    lastTs = 0;
    rafId = requestAnimationFrame(tick);
  }

  function idleStep() {
    idleTimer = 0;
    if (!dockEl || !dockEl.isConnected || !assetReady || document.hidden || reducedMotion) return;
    var now = performance.now();
    var dt = lastTs ? Math.min(0.25, (now - lastTs) / 1000) : 0.14;
    lastTs = now;
    animT += dt;
    drawFrame(animT);
    var calmIdle = currentPhase === 'idle' && wThink < 0.02 && wTool < 0.02 && wDone < 0.02;
    if (calmIdle) {
      idleTimer = setTimeout(idleStep, 140);
    } else {
      rafId = requestAnimationFrame(tick);
    }
  }

  function tick(ts) {
    rafId = 0;
    if (!dockEl || !dockEl.isConnected || !assetReady || document.hidden || reducedMotion) return;
    if (!lastTs) lastTs = ts;
    var dt = Math.min(0.05, (ts - lastTs) / 1000);
    lastTs = ts;
    animT += dt;

    var spd = Math.min(1, dt * 6.5);
    wThink += ((currentPhase === 'thinking' ? 1 : 0) - wThink) * spd;
    wTool += ((currentPhase === 'tool' ? 1 : 0) - wTool) * spd;
    wDone += ((currentPhase === 'done' ? 1 : 0) - wDone) * spd;

    if (currentPhase === 'done' && doneActive) {
      doneElapsed += dt;
      if (doneElapsed >= 3.3) {
        doneActive = false;
        currentPhase = 'idle';
      }
    }

    var calmIdle = currentPhase === 'idle' && wThink < 0.02 && wTool < 0.02 && wDone < 0.02;
    if (calmIdle) {
      drawFrame(animT);
      idleTimer = setTimeout(idleStep, 140);
      return;
    }

    drawFrame(animT);
    rafId = requestAnimationFrame(tick);
  }

  var doneResetTimer = 0;
  function enterPhase(nextPhase) {
    currentPhase = nextPhase;
    if (doneResetTimer) {
      clearTimeout(doneResetTimer);
      doneResetTimer = 0;
    }
    if (nextPhase === 'done') {
      doneActive = true;
      doneElapsed = 0;
    } else {
      doneActive = false;
    }
    if (reducedMotion) {
      wThink = nextPhase === 'thinking' ? 1 : 0;
      wTool = nextPhase === 'tool' ? 1 : 0;
      wDone = nextPhase === 'done' ? 1 : 0;
      drawFrame(animT);
      stopLoop();
      if (nextPhase === 'done') {
        doneResetTimer = setTimeout(function () {
          doneResetTimer = 0;
          doneActive = false;
          currentPhase = 'idle';
          wDone = 0;
          drawFrame(animT);
        }, 3300);
      }
      return;
    }
    if (idleTimer && nextPhase !== 'idle') {
      clearTimeout(idleTimer);
      idleTimer = 0;
    }
    startLoop();
  }

  function attachDockToContext(dock, ctx) {
    if (!dock || !ctx || !ctx.host) return false;
    try {
      if (ctx.mode === 'sibling' && ctx.chatWp && ctx.chatWp.parentNode) {
        dock.classList.remove('zr-robot-fixed');
        var z = '-10';
        try {
          var cs = window.getComputedStyle(ctx.chatWp);
          if (cs && cs.zIndex && cs.zIndex !== 'auto') z = cs.zIndex;
        } catch (_) {}
        dock.style.zIndex = z;
        if (!dock.isConnected || dock.parentNode !== ctx.chatWp.parentNode || dock.previousSibling !== ctx.chatWp) {
          ctx.chatWp.parentNode.insertBefore(dock, ctx.chatWp.nextSibling);
        }
        return !!dock.isConnected;
      }
      if (ctx.mode === 'firstChild') {
        dock.classList.remove('zr-robot-fixed');
        dock.style.zIndex = '-10';
        if (!dock.isConnected || dock.parentNode !== ctx.host) {
          ctx.host.insertBefore(dock, ctx.host.firstChild);
        }
        return !!dock.isConnected;
      }
      dock.classList.add('zr-robot-fixed');
      dock.style.zIndex = '0';
      if (!dock.isConnected || dock.parentNode !== document.body) {
        document.body.appendChild(dock);
      }
      return !!dock.isConnected;
    } catch (_) {
      return false;
    }
  }

  var nextAssetRetryAt = 0;
  function loadAssets(mtime) {
    if (baseImg && loadedMtime === mtime) return;
    if (!baseImg && Date.now() < nextAssetRetryAt) return;
    loadedMtime = mtime;
    assetReady = false;
    var img = new Image();
    img.decoding = 'async';
    img.onload = function () {
      if (baseImg !== img) return;
      nextAssetRetryAt = 0;
      if (!zrBlurCache) zrBlurCache = buildBlurredZr();
      cleanBase = buildCleanBase(img);
      leftHandPatch = buildFeatheredPatch(cleanBase, 224, 344, 56, 48);
      rightHandPatch = buildFeatheredPatch(cleanBase, 296, 326, 42, 46);
      assetReady = true;
      setStaticWallpaperHidden(true);
      if (dockEl && dockEl.isConnected && dockEl.style.display !== 'none') {
        drawFrame(animT);
        dockEl.classList.add('zr-robot-ready');
        enterPhase(currentPhase);
      }
    };
    img.onerror = function () {
      if (baseImg !== img) return;
      assetReady = false;
      baseImg = null;
      loadedMtime = -1;
      nextAssetRetryAt = Date.now() + 5000;
      setStaticWallpaperHidden(false);
      clearPoll();
    };
    baseImg = img;
    img.src = '/zr/live-2b.webp?v=' + encodeURIComponent(String(mtime || 0));

    var tImg = new Image();
    tImg.decoding = 'async';
    tImg.onload = function () {
      if (thinkImg !== tImg) return;
      if (!zrBlurCache) zrBlurCache = buildBlurredZr();
      cleanThink = buildCleanBase(tImg);
      if (assetReady && dockEl && dockEl.isConnected) drawFrame(animT);
    };
    tImg.onerror = function () {
      if (thinkImg === tImg) cleanThink = null;
    };
    thinkImg = tImg;
    tImg.src = '/zr/live-2b-think.webp?v=' + encodeURIComponent(String(mtime || 0));
  }

  function ensureDock(ctx, mtime) {
    ensureStyle();
    if (!dockEl) {
      dockEl = document.createElement('div');
      dockEl.id = DOCK_ID;
      dockEl.setAttribute('data-no-i18n', '1');
      dockEl.setAttribute('translate', 'no');
      dockEl.setAttribute('aria-hidden', 'true');

      canvasEl = document.createElement('canvas');
      canvasEl.id = CANVAS_ID;
      canvasEl.width = W;
      canvasEl.height = H;
      dockEl.appendChild(canvasEl);
      ctx2d = canvasEl.getContext('2d');
    }

    var attached = attachDockToContext(dockEl, ctx);
    dockEl.style.display = '';
    bindInputListeners();
    if (mtime !== loadedMtime || !baseImg) {
      loadAssets(mtime);
    }
    if (attached && assetReady) {
      setStaticWallpaperHidden(true);
      if (!rafId) drawFrame(animT);
      dockEl.classList.add('zr-robot-ready');
      startLoop();
    } else if (attached) {
      dockEl.classList.remove('zr-robot-ready');
    }
  }

  function unmountDock() {
    stopLoop();
    unbindInputListeners();
    setStaticWallpaperHidden(false);
    if (baseImg) {
      baseImg.onload = null; baseImg.onerror = null; baseImg.src = ''; baseImg = null;
    }
    if (thinkImg) {
      thinkImg.onload = null; thinkImg.onerror = null; thinkImg.src = ''; thinkImg = null;
    }
    cleanBase = null;
    cleanThink = null;
    leftHandPatch = null;
    rightHandPatch = null;
    assetReady = false;
    loadedMtime = -1;
    if (dockEl && dockEl.parentNode) {
      try { dockEl.parentNode.removeChild(dockEl); } catch (_) {}
    }
    dockEl = null;
    canvasEl = null;
    ctx2d = null;
    doneActive = false;
    wasAgentRunning = false;
    agentRunStartedAt = 0;
    userTypingUntil = 0;
    currentPhase = 'idle';
    wThink = 0; wTool = 0; wDone = 0;
  }

  function clearPoll() {
    if (pollTimer) {
      clearInterval(pollTimer);
      pollTimer = null;
    }
    pollIntervalMs = 0;
  }

  function setPollCadence(ms) {
    if (ms <= 0 || document.hidden) {
      clearPoll();
      return;
    }
    if (pollIntervalMs === ms && pollTimer) return;
    clearPoll();
    pollIntervalMs = ms;
    pollTimer = setInterval(function () { sync(true); }, ms);
  }

  function resolveDesiredPhase(st) {
    var now = Date.now();
    var hookPhase = String(st.phase || 'idle');
    var hookUpdated = Number(st.updatedAtMs) || 0;
    var hookAge = hookUpdated > 0 ? (now - hookUpdated) : 999999;

    var uiRunning = isAgentRunningInUi();
    if (uiRunning && !wasAgentRunning) {
      wasAgentRunning = true;
      agentRunStartedAt = now;
    } else if (!uiRunning && wasAgentRunning) {
      wasAgentRunning = false;
      // Ignore brief <1.2s loading spinners when opening an existing chat history
      if (now - agentRunStartedAt >= 1200) {
        uiDoneSeq = now;
      }
    }

    if (hookPhase === 'tool' && hookAge < 45000) return 'tool';
    if (hookPhase === 'thinking' && hookAge < 45000) return 'thinking';
    if (hookPhase === 'done' && hookAge < 7000 && hookUpdated !== lastDonePlayedMs) {
      lastDonePlayedMs = hookUpdated;
      return 'done';
    }
    if (uiRunning) {
      return (now - agentRunStartedAt) < 2800 ? 'thinking' : 'tool';
    }
    if (uiDoneSeq > 0 && uiDoneSeq !== lastDonePlayedMs && (now - uiDoneSeq) < 5000) {
      lastDonePlayedMs = uiDoneSeq;
      return 'done';
    }
    if (doneActive) return 'done';
    if (now < userTypingUntil) return 'tool';
    return 'idle';
  }

  function ensureHomeBgAsset(mtime) {
    if (!homeBgEl) {
      homeBgEl = document.createElement('div');
      homeBgEl.id = HOME_BG_ID;
      homeBgEl.setAttribute('data-no-i18n', '1');
      homeBgEl.setAttribute('translate', 'no');
      homeBgEl.setAttribute('aria-hidden', 'true');
      var img = document.createElement('img');
      img.alt = '';
      img.decoding = 'async';
      homeBgEl.appendChild(img);
    }
    var im = homeBgEl.firstChild;
    if (!im) return;
    if (mtime === homeLoadedMtime) {
      if (homeImgReady) {
        im.decoding = 'sync';
        homeBgEl.classList.add('zr-home-ready');
      }
      return;
    }
    if (Date.now() < nextHomeRetryAt) return;
    homeLoadedMtime = mtime;
    var seq = ++homeImgLoadSeq;
    homeImgReady = false;
    homeBgEl.classList.remove('zr-home-ready');
    homeBgEl.classList.remove('zr-home-fade');
    im.decoding = 'async';

    var markHomeReady = function () {
      if (seq !== homeImgLoadSeq || homeImgReady || !homeBgEl || homeBgEl.firstChild !== im) return;
      nextHomeRetryAt = 0;
      homeImgReady = true;
      im.decoding = 'sync';
      homeBgEl.classList.add('zr-home-ready');
      if (homeBgEl.isConnected) {
        homeBgEl.classList.add('zr-home-fade');
      } else {
        homeBgEl.classList.remove('zr-home-fade');
      }
    };
    var decodeThenReady = function () {
      if (typeof im.decode === 'function') {
        try {
          im.decode().then(markHomeReady, markHomeReady);
          return;
        } catch (_) {}
      }
      markHomeReady();
    };
    im.onload = decodeThenReady;
    im.onerror = function () {
      if (seq !== homeImgLoadSeq) return;
      homeImgReady = false;
      homeLoadedMtime = -1;
      nextHomeRetryAt = Date.now() + 5000;
      if (homeBgEl) {
        homeBgEl.classList.remove('zr-home-ready');
        homeBgEl.classList.remove('zr-home-fade');
      }
    };
    im.src = '/zr/home-0.webp?v=' + encodeURIComponent(String(mtime));
    if (im.complete && im.naturalWidth > 0) {
      decodeThenReady();
    }
  }

  function syncMobileHomeBg(st) {
    var homeAllowed = !!(st.installed && st.pluginEnabled && st.hasHomeAsset);
    if (!homeAllowed) {
      clearHomeAnchorRaf();
      homeImgLoadSeq++;
      homeImgReady = false;
      homeLoadedMtime = -1;
      nextHomeRetryAt = 0;
      if (homeBgEl) {
        var oldIm = homeBgEl.firstChild;
        if (oldIm) {
          oldIm.onload = null;
          oldIm.onerror = null;
          oldIm.src = '';
        }
        if (homeBgEl.parentNode) {
          try { homeBgEl.parentNode.removeChild(homeBgEl); } catch (_) {}
        }
        homeBgEl = null;
      }
      return;
    }

    ensureStyle();
    ensureHomeBgAsset(Number(st.homeMtime) || 0);

    var homeHost = (!document.hidden && !hasBlockingOverlay()) ? findMobileHomeHost() : null;
    if (!homeHost) {
      clearHomeAnchorRaf();
      if (homeBgEl) {
        homeBgEl.classList.remove('zr-home-fade');
        if (homeBgEl.parentNode) {
          try { homeBgEl.parentNode.removeChild(homeBgEl); } catch (_) {}
        }
      }
      return;
    }

    var wasMountedOnHost = !!(homeBgEl.isConnected && homeBgEl.parentNode === homeHost);
    if (!wasMountedOnHost && homeImgReady) {
      homeBgEl.classList.remove('zr-home-fade');
    }
    syncHomeBgAnchor(homeHost);
    if (homeHost === document.body) {
      homeBgEl.classList.add('zr-home-fixed');
      if (!wasMountedOnHost) {
        document.body.appendChild(homeBgEl);
      }
    } else {
      homeBgEl.classList.remove('zr-home-fixed');
      if (!wasMountedOnHost) {
        homeHost.insertBefore(homeBgEl, homeHost.firstChild);
      }
    }
    if (!wasMountedOnHost && typeof requestAnimationFrame === 'function') {
      clearHomeAnchorRaf();
      homeAnchorRaf = requestAnimationFrame(function () {
        homeAnchorRaf = 0;
        syncHomeBgAnchor();
      });
    }
  }

  function sync(forceBridge) {
    if (obsInSync) return;
    obsInSync = true;
    try {
      if (document.hidden) {
        stopLoop();
        clearPoll();
        return;
      }

      var st = readState(!!forceBridge);
      syncMobileHomeBg(st);

      var activeAllowed = !!(st.installed && st.pluginEnabled && st.robotEnabled && st.hasLiveAsset);
      if (!activeAllowed) {
        if (dockEl || baseImg) unmountDock();
        else setStaticWallpaperHidden(false);
        // Stop polling completely when disabled or uninstalled; visibilitychange/zr-robot-toggle re-checks on demand.
        clearPoll();
        return;
      }

      ensureStyle();
      var mtime = Number(st.assetMtime) || 0;
      if (mtime !== loadedMtime || !baseImg) {
        loadAssets(mtime);
      }
      if (assetReady) {
        setStaticWallpaperHidden(true);
      }

      var ctx = !hasBlockingOverlay() ? findChatContext() : null;
      if (!ctx) {
        if (dockEl) {
          dockEl.classList.remove('zr-robot-ready');
          dockEl.style.display = 'none';
          if (dockEl.parentNode) {
            try { dockEl.parentNode.removeChild(dockEl); } catch (_) {}
          }
        }
        if (!assetReady) {
          setStaticWallpaperHidden(false);
        }
        stopLoop();
        clearPoll();
        return;
      }

      setPollCadence(500);
      ensureDock(ctx, mtime);

      var nextPhase = resolveDesiredPhase(st);
      if (nextPhase !== currentPhase) {
        enterPhase(nextPhase);
      }
    } finally {
      obsInSync = false;
    }
  }

  function isRouteTransitionNeeded() {
    if (!lastState || !lastState.installed || !lastState.pluginEnabled) return false;
    if (hasBlockingOverlay()) return false;
    var hasChat = hasActiveChatView();
    var targetHomeHost = (!hasChat && lastState.hasHomeAsset) ? findMobileHomeHost() : null;
    var dockAttached = !!(dockEl && dockEl.isConnected && dockEl.style.display !== 'none');
    var homeAttached = !!(homeBgEl && homeBgEl.isConnected);
    var wantDock = !!(lastState.robotEnabled && lastState.hasLiveAsset && hasChat);
    var wantHome = !!targetHomeHost;
    if (wantDock && !dockAttached) return true;
    if (wantHome && (!homeAttached || homeBgEl.parentNode !== targetHomeHost)) return true;
    if (dockAttached && !wantDock) return true;
    if (homeAttached && !wantHome) return true;
    return false;
  }

  function scheduleSyncFromDom() {
    if (document.hidden || obsInSync) return;
    if (isRouteTransitionNeeded()) {
      if (obsQueued || obsFastTimer) return;
      if (obsDebounceTimer) {
        clearTimeout(obsDebounceTimer);
        obsDebounceTimer = 0;
      }
      var now = Date.now();
      if (now - obsMicroWindowStart > 120) {
        obsMicroWindowStart = now;
        obsMicroCount = 0;
      }
      if (obsMicroCount < 4 && typeof Promise === 'function') {
        obsMicroCount++;
        obsQueued = true;
        var gen = obsMicroGen;
        Promise.resolve().then(function () {
          if (gen !== obsMicroGen) return;
          obsQueued = false;
          if (document.hidden) return;
          sync(false);
        });
        return;
      }
      obsFastTimer = setTimeout(function () {
        obsFastTimer = 0;
        obsQueued = false;
        sync(false);
      }, 32);
      return;
    }
    if (obsDebounceTimer) return;
    obsDebounceTimer = setTimeout(function () {
      obsDebounceTimer = 0;
      sync(false);
    }, 220);
  }

  function stopDomObserver() {
    obsMicroGen++;
    obsMicroCount = 0;
    obsMicroWindowStart = 0;
    clearHomeAnchorRaf();
    if (domObserver) {
      domObserver.disconnect();
      domObserver = null;
    }
    if (obsFastTimer) {
      clearTimeout(obsFastTimer);
      obsFastTimer = 0;
    }
    obsQueued = false;
    if (obsDebounceTimer) {
      clearTimeout(obsDebounceTimer);
      obsDebounceTimer = 0;
    }
  }

  function startDomObserver() {
    if (domObserver || typeof MutationObserver !== 'function') return;
    if (!lastState || !lastState.installed || !lastState.pluginEnabled) return;
    var target = document.body || document.getElementById('root');
    if (!target) return;
    domObserver = new MutationObserver(function (mutations) {
      if (document.hidden) return;
      for (var i = 0; i < mutations.length; i++) {
        var m = mutations[i];
        if (m.type === 'attributes') {
          var mt = m.target;
          if (mt && mt.nodeType === 1 && mt.id !== DOCK_ID && mt.id !== HOME_BG_ID) {
            var testId = mt.getAttribute ? mt.getAttribute('data-testid') : '';
            if (
              mt.id === 'zr-application-screen' ||
              testId === 'conversation-view' ||
              testId === 'mobile-back-stack-header' ||
              (mt.getAttribute && (
                mt.getAttribute('role') === 'dialog' ||
                mt.getAttribute('role') === 'alertdialog' ||
                mt.getAttribute('data-plugin-theme-wallpaper') !== null ||
                mt.getAttribute('data-media-drop-scope') !== null
              ))
            ) {
              scheduleSyncFromDom();
              return;
            }
          }
          continue;
        }
        if (m.addedNodes && m.addedNodes.length) {
          for (var j = 0; j < m.addedNodes.length; j++) {
            var n = m.addedNodes[j];
            if (n && n.nodeType === 1 && n.id !== DOCK_ID && n.id !== HOME_BG_ID) {
              scheduleSyncFromDom();
              return;
            }
          }
        }
        if (m.removedNodes && m.removedNodes.length) {
          for (var k = 0; k < m.removedNodes.length; k++) {
            var rn = m.removedNodes[k];
            if (rn && rn.nodeType === 1 && rn.id !== DOCK_ID && rn.id !== HOME_BG_ID) {
              scheduleSyncFromDom();
              return;
            }
          }
        }
      }
    });
    domObserver.observe(target, { childList: true, subtree: true, attributes: true, attributeFilter: ['class', 'aria-hidden', 'data-state'] });
  }

  function boot() {
    updateStableViewportHeight();
    window.addEventListener('resize', updateStableViewportHeight, { passive: true });
    if (window.visualViewport && typeof window.visualViewport.addEventListener === 'function') {
      window.visualViewport.addEventListener('resize', updateStableViewportHeight, { passive: true });
    }
    window.addEventListener('orientationchange', function () {
      setTimeout(updateStableViewportHeight, 120);
    }, { passive: true });
    sync(true);
    if (lastState && lastState.installed && lastState.pluginEnabled) {
      startDomObserver();
    }
    var refreshObserver = function () {
      sync(true);
      if (lastState && lastState.installed && lastState.pluginEnabled) {
        startDomObserver();
      } else {
        stopDomObserver();
      }
    };
    window.addEventListener('zr-robot-toggle', refreshObserver);
    document.addEventListener('visibilitychange', refreshObserver);
    window.addEventListener('popstate', function () { scheduleSyncFromDom(); });
    window.addEventListener('hashchange', function () { scheduleSyncFromDom(); });
  }

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', boot);
  } else {
    boot();
  }
})();
