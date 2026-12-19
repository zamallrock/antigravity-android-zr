(function () {
  'use strict';

  var BAND_ID = 'zr-ponytail-band';
  var STYLE_ID = 'zr-ponytail-band-css';
  var expanded = false;
  var lastState = null;
  var lastStateRaw = '';
  var lastBridgeReadMs = 0;
  var observer = null;
  var resizeObs = null;
  var observedComposer = null;
  var marginedComposer = null;
  var mountTimer = null;
  var activeHooksInstalled = false;
  var BAND_SLOT_PX = '46px';

  function hasBridge() {
    return !!(window.Android && typeof window.Android.getPonytailBandState === 'function');
  }

  function readState(force) {
    if (!hasBridge()) return { installed: false, enabled: false };
    var now = Date.now();
    if (!force && lastState && now - lastBridgeReadMs < 2000) {
      return lastState;
    }
    lastBridgeReadMs = now;
    try {
      var raw = String(window.Android.getPonytailBandState() || '');
      if (raw && raw === lastStateRaw && lastState) return lastState;
      lastStateRaw = raw;
      lastState = raw ? JSON.parse(raw) : { installed: false, enabled: false };
      return lastState;
    } catch (_) {
      return { installed: false, enabled: false };
    }
  }

  function applyOverride(mode, visible) {
    if (!window.Android || typeof window.Android.setPonytailBandOverride !== 'function') return null;
    try {
      var raw = String(window.Android.setPonytailBandOverride(mode || '', !!visible) || '');
      lastBridgeReadMs = Date.now();
      lastStateRaw = raw;
      lastState = raw ? JSON.parse(raw) : null;
      return lastState;
    } catch (_) {
      return null;
    }
  }

  function ensureStyle() {
    if (document.getElementById(STYLE_ID) || !document.head) return;
    var st = document.createElement('style');
    st.id = STYLE_ID;
    st.textContent = [
      '#' + BAND_ID + ' {',
      '  position: fixed;',
      '  z-index: 35;',
      '  pointer-events: auto;',
      '  box-sizing: border-box;',
      '  border-radius: 12px;',
      '  border: 1px solid var(--card-border, rgba(148,163,184,0.24));',
      '  background: var(--card, rgba(22,27,34,0.96));',
      '  color: var(--foreground, #F0F6FC);',
      '  font-family: inherit;',
      '  font-size: 12px;',
      '  line-height: 1.3;',
      '  overflow: hidden;',
      '  box-shadow: 0 4px 14px rgba(0,0,0,0.28);',
      '}',
      '#' + BAND_ID + ' button {',
      '  font: inherit;',
      '  color: inherit;',
      '  background: transparent;',
      '  border: none;',
      '  cursor: pointer;',
      '  transition: background-color 140ms ease, opacity 140ms ease;',
      '}',
      '#' + BAND_ID + ' button:hover { opacity: 0.9; }',
      '#' + BAND_ID + ' button:active { opacity: 0.72; }',
      '#' + BAND_ID + ' button:focus-visible {',
      '  outline: 2px solid #0284C7 !important;',
      '  outline-offset: 2px !important;',
      '}',
      'html.dark #' + BAND_ID + ' button:focus-visible, [data-theme="dark"] #' + BAND_ID + ' button:focus-visible {',
      '  outline-color: #38BDF8 !important;',
      '}',
      '.zr-pt-strip {',
      '  width: 100%;',
      '  min-height: 44px;',
      '  padding: 0 8px;',
      '  display: flex;',
      '  align-items: center;',
      '  justify-content: space-between;',
      '  gap: 6px;',
      '}',
      '.zr-pt-toggle {',
      '  display: flex;',
      '  align-items: center;',
      '  gap: 6px;',
      '  min-width: 0;',
      '  min-height: 44px;',
      '  flex: 1 1 auto;',
      '  padding: 0 4px;',
      '  text-align: left;',
      '}',
      '.zr-pt-dot {',
      '  width: 7px;',
      '  height: 7px;',
      '  border-radius: 9999px;',
      '  flex-shrink: 0;',
      '  background: #16A34A;',
      '}',
      '.zr-pt-dot[data-mode="off"] { background: #64748B; }',
      '.zr-pt-dot[data-mode="ultra"] { background: #D97706; }',
      '.zr-pt-dot[data-mode="lite"] { background: #0284C7; }',
      'html.dark .zr-pt-dot, [data-theme="dark"] .zr-pt-dot { background: #22C55E; }',
      'html.dark .zr-pt-dot[data-mode="ultra"], [data-theme="dark"] .zr-pt-dot[data-mode="ultra"] { background: #F59E0B; }',
      'html.dark .zr-pt-dot[data-mode="lite"], [data-theme="dark"] .zr-pt-dot[data-mode="lite"] { background: #38BDF8; }',
      '.zr-pt-name { font-weight: 600; flex-shrink: 0; }',
      '.zr-pt-pill {',
      '  position: relative;',
      '  padding: 3px 7px;',
      '  min-height: 24px;',
      '  line-height: 1.15;',
      '  border-radius: 6px;',
      '  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;',
      '  font-size: 11px;',
      '  font-weight: 600;',
      '  letter-spacing: 0.03em;',
      '  border: 1px solid var(--card-border, rgba(100,116,139,0.45)) !important;',
      '  background: var(--background, #FFFFFF) !important;',
      '  color: #0369A1 !important;',
      '  flex-shrink: 0;',
      '}',
      '.zr-pt-pill::after {',
      '  content: "";',
      '  position: absolute;',
      '  inset: -10px -6px;',
      '}',
      '.zr-pt-pill[data-mode="full"] { color: #6D28D9 !important; border-color: rgba(109,40,217,0.45) !important; }',
      '.zr-pt-pill[data-mode="ultra"] { color: #92400E !important; border-color: rgba(146,64,14,0.45) !important; }',
      '.zr-pt-pill[data-mode="off"] { color: #475569 !important; }',
      'html.dark .zr-pt-pill, [data-theme="dark"] .zr-pt-pill { background: var(--background, rgba(14,17,23,0.88)) !important; color: #38BDF8 !important; }',
      'html.dark .zr-pt-pill[data-mode="full"], [data-theme="dark"] .zr-pt-pill[data-mode="full"] { color: #C084FC !important; border-color: rgba(192,132,252,0.45) !important; }',
      'html.dark .zr-pt-pill[data-mode="ultra"], [data-theme="dark"] .zr-pt-pill[data-mode="ultra"] { color: #FBBF24 !important; border-color: rgba(251,191,36,0.45) !important; }',
      'html.dark .zr-pt-pill[data-mode="off"], [data-theme="dark"] .zr-pt-pill[data-mode="off"] { color: var(--muted-foreground, #94A3B8) !important; }',
      '.zr-pt-stats {',
      '  color: var(--muted-foreground, #94A3B8);',
      '  white-space: nowrap;',
      '  overflow: hidden;',
      '  text-overflow: ellipsis;',
      '  flex: 1 1 auto;',
      '  min-width: 0;',
      '  font-variant-numeric: tabular-nums;',
      '}',
      '.zr-pt-chev { color: var(--muted-foreground, #94A3B8); flex-shrink: 0; font-size: 12px; margin-left: auto; }',
      '.zr-pt-drawer {',
      '  display: none;',
      '  padding: 6px 10px 8px 10px;',
      '  border-top: 1px solid var(--card-border, rgba(148,163,184,0.18));',
      '  flex-direction: column;',
      '  gap: 6px;',
      '}',
      '#' + BAND_ID + '[data-expanded="1"] .zr-pt-drawer { display: flex; }',
      '.zr-pt-row {',
      '  display: flex;',
      '  align-items: center;',
      '  justify-content: space-between;',
      '  gap: 6px;',
      '  flex-wrap: wrap;',
      '}',
      '.zr-pt-meta {',
      '  color: var(--muted-foreground, #94A3B8);',
      '  font-size: 11px;',
      '  font-variant-numeric: tabular-nums;',
      '  white-space: nowrap;',
      '  overflow: hidden;',
      '  text-overflow: ellipsis;',
      '}',
      '.zr-pt-grp { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; }',
      '.zr-pt-btn {',
      '  min-height: 44px;',
      '  min-width: 44px;',
      '  padding: 0 11px;',
      '  border-radius: 8px;',
      '  border: 1px solid var(--card-border, rgba(148,163,184,0.3)) !important;',
      '  background: var(--background, rgba(14,17,23,0.6)) !important;',
      '  color: var(--foreground, #F0F6FC) !important;',
      '  font-size: 12px;',
      '}',
      '.zr-pt-hide {',
      '  min-height: 44px;',
      '  min-width: 44px;',
      '  padding: 0 10px;',
      '  border-radius: 8px;',
      '  color: var(--muted-foreground, #94A3B8) !important;',
      '  font-size: 12px;',
      '}',
      '@media (prefers-reduced-motion: reduce) {',
      '  #' + BAND_ID + ', #' + BAND_ID + ' * { transition-duration: 0.01ms !important; }',
      '}'
    ].join('\n');
    document.head.appendChild(st);
  }

  function isElementVisibleInViewport(el, minW, minH, checkPointerEvents) {
    if (!el || !el.isConnected) return false;
    if (el.getAttribute('aria-hidden') === 'true' || el.getAttribute('data-state') === 'closed') {
      return false;
    }
    var r = el.getBoundingClientRect();
    var vw = window.innerWidth || 360;
    var vh = window.innerHeight || 700;
    if (r.width < minW || r.height < minH) return false;
    if (r.right <= 20 || r.left >= vw - 20 || r.bottom <= 20 || r.top >= vh - 20) return false;
    var cs = window.getComputedStyle ? window.getComputedStyle(el) : null;
    if (cs) {
      if (cs.display === 'none' || cs.visibility === 'hidden') return false;
      if (checkPointerEvents && cs.pointerEvents === 'none') return false;
      if (parseFloat(cs.opacity || '1') < 0.05) return false;
    }
    return true;
  }

  function hasBlockingOverlay() {
    var appScreen = document.getElementById('zr-application-screen');
    if (appScreen && appScreen.classList.contains('open')) return true;
    var overlays = document.querySelectorAll('[role="dialog"], [role="listbox"], [role="menu"]');
    for (var i = 0; i < overlays.length; i++) {
      // Closed Antigravity sidebar drawer stays mounted with aria-hidden="true" and pointer-events:none.
      if (isElementVisibleInViewport(overlays[i], 100, 60, true)) return true;
    }
    return false;
  }

  function insideOverlay(el) {
    if (!el || !el.closest) return false;
    if (el.closest('#zr-application-screen')) return true;
    var dlg = el.closest('[role="dialog"]');
    return !!(dlg && isElementVisibleInViewport(dlg, 120, 80, true));
  }

  function findComposerBox() {
    // Do NOT reject pointer-events:none on .surface-composer: its host (.agy-floating-composer-host) sets pointer-events-none!
    var surfaces = document.querySelectorAll('.surface-composer');
    var best = null;
    var bestBottom = -1;
    for (var i = 0; i < surfaces.length; i++) {
      var el = surfaces[i];
      if (insideOverlay(el) || !isElementVisibleInViewport(el, 160, 24, false)) continue;
      var r = el.getBoundingClientRect();
      if (r.top < 40) continue;
      if (r.bottom > bestBottom) {
        bestBottom = r.bottom;
        best = el;
      }
    }
    if (best) return best;

    var footers = document.querySelectorAll('.agy-composer-footer');
    for (var j = 0; j < footers.length; j++) {
      var f = footers[j];
      if (insideOverlay(f)) continue;
      var card = f.closest('.surface-composer') || f.parentElement;
      if (card && isElementVisibleInViewport(card, 160, 24, false)) {
        var cr = card.getBoundingClientRect();
        if (cr.top >= 40) return card;
      }
    }
    return null;
  }

  function fillComposerCommand(cmd) {
    var box = findComposerBox();
    var editor = box
      ? box.querySelector('[data-lexical-editor="true"], [contenteditable="true"], textarea')
      : document.querySelector('[data-lexical-editor="true"], [contenteditable="true"], textarea');
    if (!editor) return;
    editor.focus();
    if (editor.tagName === 'TEXTAREA' || editor.tagName === 'INPUT') {
      var proto = editor.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
      var desc = Object.getOwnPropertyDescriptor(proto, 'value');
      if (desc && desc.set) desc.set.call(editor, cmd);
      else editor.value = cmd;
      editor.dispatchEvent(new Event('input', { bubbles: true }));
      editor.dispatchEvent(new Event('change', { bubbles: true }));
    } else if (editor.isContentEditable) {
      try {
        document.execCommand('selectAll', false, null);
        document.execCommand('insertText', false, cmd);
      } catch (_) {
        editor.textContent = cmd;
        editor.dispatchEvent(new InputEvent('input', { bubbles: true, data: cmd, inputType: 'insertText' }));
      }
    }
  }

  function formatTokenCount(n) {
    var v = Number(n) || 0;
    if (v >= 1000000) return (v / 1000000).toFixed(v >= 10000000 ? 1 : 2) + 'M';
    if (v >= 1000) return (v / 1000).toFixed(v >= 100000 ? 0 : 1) + 'k';
    return String(Math.round(v));
  }

  function formatDuration(sec) {
    var s = Number(sec) || 0;
    if (s >= 60) return Math.floor(s / 60) + 'm' + (s % 60) + 's';
    if (s > 0) return s + 's';
    return '';
  }

  function formatStats(st) {
    var parts = [];
    var tot = Number(st.totalTokens) || ((Number(st.inputTokens) || 0) + (Number(st.outputTokens) || 0) + (Number(st.cacheReadTokens) || 0));
    if (tot > 0) parts.push(formatTokenCount(tot) + ' tok');
    var turns = Number(st.turns) || 0;
    if (turns > 0) parts.push(turns + 't');
    var reuseOps = Number(st.reuseOps) || 0;
    var writeOps = Number(st.writeOps) || 0;
    if (reuseOps + writeOps > 0) {
      parts.push('Reuse ' + (Number(st.reusePercent) || 0) + '%');
    }
    var dur = formatDuration(st.agentTimeSec);
    if (dur) parts.push(dur);
    if (st.testsStatus === 'pass') parts.push('Tests ok');
    else if (st.testsStatus === 'fail') parts.push('Tests fail');
    return parts.length ? parts.join(' \u00b7 ') : 'Ready';
  }

  function formatTokenDetail(st) {
    var inp = Number(st.inputTokens) || 0;
    var outp = Number(st.outputTokens) || 0;
    var cache = Number(st.cacheReadTokens) || 0;
    var tot = Number(st.totalTokens) || (inp + outp + cache);
    if (tot <= 0) return 'Tokens: waiting for first reply';
    var parts = [
      'Tokens: ' + formatTokenCount(tot),
      formatTokenCount(inp) + ' in',
      formatTokenCount(outp) + ' out'
    ];
    if (cache > 0) parts.push(formatTokenCount(cache) + ' cache');
    var dur = formatDuration(st.agentTimeSec);
    if (dur) parts.push(dur);
    return parts.join(' \u00b7 ');
  }

  function clearComposerMargin() {
    if (marginedComposer) {
      try { marginedComposer.style.marginTop = ''; } catch (_) {}
      marginedComposer = null;
    }
  }

  function applyComposerMargin(composer) {
    if (marginedComposer && marginedComposer !== composer) {
      clearComposerMargin();
    }
    if (composer) {
      if (composer.style.marginTop !== BAND_SLOT_PX) {
        composer.style.marginTop = BAND_SLOT_PX;
      }
      marginedComposer = composer;
    }
  }

  function unmountBand() {
    clearComposerMargin();
    var existing = document.getElementById(BAND_ID);
    if (existing && existing.parentNode) {
      existing.parentNode.removeChild(existing);
    }
    if (resizeObs && observedComposer) {
      try { resizeObs.unobserve(observedComposer); } catch (_) {}
      observedComposer = null;
    }
  }

  var MODE_CYCLE = ['lite', 'full', 'ultra', 'off'];

  function nextModeInCycle(current) {
    var idx = MODE_CYCLE.indexOf(String(current || 'full').toLowerCase());
    return MODE_CYCLE[(idx + 1) % MODE_CYCLE.length];
  }

  function buildBandElement() {
    var root = document.createElement('div');
    root.id = BAND_ID;
    root.setAttribute('data-zr-no-i18n', '1');
    root.setAttribute('data-expanded', expanded ? '1' : '0');

    var strip = document.createElement('div');
    strip.className = 'zr-pt-strip';

    var dot = document.createElement('span');
    dot.className = 'zr-pt-dot';
    dot.setAttribute('aria-hidden', 'true');

    var name = document.createElement('span');
    name.className = 'zr-pt-name';
    name.textContent = 'ZR Ponytail';

    var pill = document.createElement('button');
    pill.type = 'button';
    pill.className = 'zr-pt-pill';
    pill.setAttribute('aria-label', 'Switch ZR Ponytail mode');
    pill.addEventListener('click', function (ev) {
      if (ev && ev.stopPropagation) ev.stopPropagation();
      var cur = (lastState && lastState.mode) || 'full';
      var nextMode = nextModeInCycle(cur);
      var updated = applyOverride(nextMode, true);
      if (updated) renderBandContent(root, updated);
    });

    var drawerId = BAND_ID + '-drawer';
    var detailsToggle = document.createElement('button');
    detailsToggle.type = 'button';
    detailsToggle.className = 'zr-pt-toggle';
    detailsToggle.setAttribute('aria-expanded', expanded ? 'true' : 'false');
    detailsToggle.setAttribute('aria-controls', drawerId);
    detailsToggle.setAttribute('aria-label', 'Toggle ZR Ponytail details');

    var stats = document.createElement('span');
    stats.className = 'zr-pt-stats';

    var chev = document.createElement('span');
    chev.className = 'zr-pt-chev';
    chev.setAttribute('aria-hidden', 'true');
    chev.textContent = expanded ? '\u25b4' : '\u25be';

    function setExpanded(nextVal) {
      expanded = !!nextVal;
      root.setAttribute('data-expanded', expanded ? '1' : '0');
      detailsToggle.setAttribute('aria-expanded', expanded ? 'true' : 'false');
      chev.textContent = expanded ? '\u25b4' : '\u25be';
      repositionBand();
    }

    detailsToggle.appendChild(dot);
    detailsToggle.appendChild(name);
    detailsToggle.appendChild(stats);
    detailsToggle.appendChild(chev);
    detailsToggle.addEventListener('click', function () {
      setExpanded(!expanded);
    });

    strip.appendChild(pill);
    strip.appendChild(detailsToggle);

    var drawer = document.createElement('div');
    drawer.id = drawerId;
    drawer.className = 'zr-pt-drawer';

    root.addEventListener('keydown', function (ev) {
      if (expanded && ev && ev.key === 'Escape') {
        ev.stopPropagation();
        setExpanded(false);
        try { detailsToggle.focus(); } catch (_) {}
      }
    });

    var metaRow = document.createElement('div');
    metaRow.className = 'zr-pt-meta';
    metaRow.textContent = 'Tokens: waiting for first reply';
    drawer.appendChild(metaRow);

    var cmdRow = document.createElement('div');
    cmdRow.className = 'zr-pt-row';
    var cmdGrp = document.createElement('div');
    cmdGrp.className = 'zr-pt-grp';
    var cmds = [
      { cmd: '/zrponytail-review', label: 'Review' },
      { cmd: '/zrponytail-audit', label: 'Audit' },
      { cmd: '/zrponytail-debt', label: 'Debt' },
      { cmd: '/zrponytail-help', label: 'Help' }
    ];
    for (var j = 0; j < cmds.length; j++) {
      (function (c) {
        var b = document.createElement('button');
        b.type = 'button';
        b.className = 'zr-pt-btn';
        b.textContent = c.label;
        b.addEventListener('click', function () {
          fillComposerCommand(c.cmd);
          setExpanded(false);
        });
        cmdGrp.appendChild(b);
      })(cmds[j]);
    }

    var hideBtn = document.createElement('button');
    hideBtn.type = 'button';
    hideBtn.className = 'zr-pt-hide';
    hideBtn.textContent = 'Hide';
    hideBtn.setAttribute('aria-label', 'Hide ZR Ponytail band');
    hideBtn.addEventListener('click', function () {
      applyOverride('', false);
      expanded = false;
      unmountBand();
    });

    cmdRow.appendChild(cmdGrp);
    cmdRow.appendChild(hideBtn);

    drawer.appendChild(cmdRow);

    root.appendChild(strip);
    root.appendChild(drawer);
    return root;
  }

  function renderBandContent(root, st) {
    var mode = String(st.mode || 'full').toLowerCase();
    var dot = root.querySelector('.zr-pt-dot');
    var pill = root.querySelector('.zr-pt-pill');
    var stats = root.querySelector('.zr-pt-stats');
    if (dot) dot.setAttribute('data-mode', mode);
    if (pill) {
      pill.setAttribute('data-mode', mode);
      pill.textContent = mode.toUpperCase();
      pill.setAttribute('aria-label', 'Mode ' + mode + '. Tap to switch');
    }
    if (stats) stats.textContent = formatStats(st);
    var meta = root.querySelector('.zr-pt-meta');
    if (meta) meta.textContent = formatTokenDetail(st);
  }

  function positionBandAbove(band, composer) {
    if (!band || !composer) return;
    if (!isElementVisibleInViewport(composer, 160, 24, false) || hasBlockingOverlay()) {
      clearComposerMargin();
      band.style.display = 'none';
      return;
    }
    // Reserve a real 40px flex gap above .surface-composer so approval/question cards above it are pushed up and never covered.
    applyComposerMargin(composer);
    var r = composer.getBoundingClientRect();
    var vh = window.innerHeight || 700;
    if (r.top < 44 || r.top >= vh) {
      clearComposerMargin();
      band.style.display = 'none';
      return;
    }
    band.style.display = 'block';
    band.style.left = Math.round(r.left) + 'px';
    band.style.width = Math.round(r.width) + 'px';
    band.style.bottom = Math.max(8, Math.round(vh - r.top + 4)) + 'px';
  }

  function repositionBand() {
    var band = document.getElementById(BAND_ID);
    if (!band) {
      // If Band was unmounted when leaving chat, re-mount as soon as composer returns!
      syncBand(false);
      return;
    }
    var composer = findComposerBox();
    if (!composer) {
      clearComposerMargin();
      band.style.display = 'none';
      return;
    }
    positionBandAbove(band, composer);
  }

  function watchComposerSize(composer) {
    if (typeof ResizeObserver !== 'function' || !composer) return;
    if (!resizeObs) {
      resizeObs = new ResizeObserver(function () { repositionBand(); });
    }
    if (observedComposer !== composer) {
      if (observedComposer) {
        try { resizeObs.unobserve(observedComposer); } catch (_) {}
      }
      observedComposer = composer;
      try { resizeObs.observe(composer); } catch (_) {}
    }
  }

  function syncBand(forceRead) {
    if (document.visibilityState === 'hidden') return;
    var st = readState(!!forceRead);
    if (!st || !st.installed || !st.enabled || st.bandVisible === false) {
      unmountBand();
      return;
    }

    var composer = findComposerBox();
    if (!composer || !document.body) {
      unmountBand();
      return;
    }

    ensureStyle();
    var band = document.getElementById(BAND_ID);
    if (!band) {
      band = buildBandElement();
      // Mount directly on document.body (outside React #root) so React reconciliation is never disturbed.
      document.body.appendChild(band);
    }
    renderBandContent(band, st);
    positionBandAbove(band, composer);
    watchComposerSize(composer);
  }

  var settleTimer = null;

  function scheduleSync(delayMs) {
    if (mountTimer) return;
    mountTimer = setTimeout(function () {
      mountTimer = null;
      syncBand(false);
      // One-shot settle pass after Antigravity's 300ms drawer/route CSS transition finishes.
      if (settleTimer) clearTimeout(settleTimer);
      settleTimer = setTimeout(function () {
        settleTimer = null;
        repositionBand();
      }, 360);
    }, delayMs);
  }

  function activateObserver() {
    if (activeHooksInstalled || !document.body) return;
    activeHooksInstalled = true;
    observer = new MutationObserver(function (mutations) {
      var band = document.getElementById(BAND_ID);
      var relevant = false;
      for (var i = 0; i < mutations.length; i++) {
        var tgt = mutations[i] && mutations[i].target;
        if (!band || !tgt || (tgt !== band && !(band.contains && band.contains(tgt)))) {
          relevant = true;
          break;
        }
      }
      if (!relevant) return;
      var visible = !!(band && band.style.display !== 'none');
      scheduleSync(visible ? 1200 : 180);
    });
    observer.observe(document.body, {
      childList: true,
      subtree: true,
      attributes: true,
      attributeFilter: ['aria-hidden', 'class']
    });
    window.addEventListener('resize', repositionBand, { passive: true });
    window.addEventListener('popstate', function () { scheduleSync(120); }, { passive: true });
    document.addEventListener('keydown', function (ev) {
      if (!expanded || !ev || ev.key !== 'Escape') return;
      var band = document.getElementById(BAND_ID);
      if (!band) return;
      expanded = false;
      band.setAttribute('data-expanded', '0');
      var t = band.querySelector('.zr-pt-toggle');
      if (t) {
        t.setAttribute('aria-expanded', 'false');
        var c = t.querySelector('.zr-pt-chev');
        if (c) c.textContent = '\u25be';
        if (band.contains(document.activeElement)) {
          try { t.focus(); } catch (_) {}
        }
      }
      ev.stopPropagation();
      repositionBand();
    });
    document.addEventListener('transitionend', function (ev) {
      var t = ev && ev.target;
      if (t && t.getAttribute && t.getAttribute('role') === 'dialog') {
        repositionBand();
      }
    }, true);
    if (window.visualViewport) {
      window.visualViewport.addEventListener('resize', repositionBand, { passive: true });
      window.visualViewport.addEventListener('scroll', repositionBand, { passive: true });
    }
    document.addEventListener('visibilitychange', function () {
      if (document.visibilityState === 'visible') syncBand(true);
    });
  }

  function init() {
    if (!hasBridge()) return;
    var wakeBound = false;
    function onVisWake() {
      if (document.visibilityState === 'visible') checkWake();
    }
    function detachWake() {
      if (!wakeBound) return;
      wakeBound = false;
      document.removeEventListener('visibilitychange', onVisWake);
      document.removeEventListener('click', checkWake, true);
    }
    function checkWake() {
      var re = readState(false);
      if (re && re.installed && re.enabled) {
        detachWake();
        activateObserver();
        syncBand(true);
      }
    }

    window.addEventListener('zr-band-toggle', function () {
      var re = readState(true);
      if (re && re.installed && re.enabled) {
        detachWake();
        activateObserver();
        syncBand(true);
      } else {
        unmountBand();
      }
    });

    var st = readState(true);
    if (!st || !st.installed || !st.enabled) {
      wakeBound = true;
      document.addEventListener('visibilitychange', onVisWake);
      document.addEventListener('click', checkWake, true);
      return;
    }
    activateObserver();
    syncBand(true);
    setTimeout(function () { syncBand(false); }, 450);
  }

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', init);
  } else {
    init();
  }
})();
