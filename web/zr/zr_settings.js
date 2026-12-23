(function () {
  'use strict';
  if (window.__ZR_SETTINGS_INSTALLED__) return;
  window.__ZR_SETTINGS_INSTALLED__ = true;

  var TOOLBAR_KEYS = {
    hidePermissions: 'zr_hide_permissions_selector',
    hideVoice: 'zr_hide_voice_button',
  };

  function readLsBool(key) {
    try {
      return window.localStorage && window.localStorage.getItem(key) === '1';
    } catch (_) {
      return false;
    }
  }

  function writeLsBool(key, val) {
    try {
      if (!window.localStorage) return;
      if (val) window.localStorage.setItem(key, '1');
      else window.localStorage.removeItem(key);
    } catch (_) {}
  }

  function applyToolbarAttrs() {
    var root = document.documentElement;
    if (!root) return;
    if (readLsBool(TOOLBAR_KEYS.hidePermissions)) root.setAttribute('data-zr-hide-permissions', '1');
    else root.removeAttribute('data-zr-hide-permissions');
    if (readLsBool(TOOLBAR_KEYS.hideVoice)) root.setAttribute('data-zr-hide-voice', '1');
    else root.removeAttribute('data-zr-hide-voice');
  }

  function installPrePaintToolbarCss() {
    applyToolbarAttrs();
    if (document.getElementById('zr-toolbar-prefs-style')) return;
    var st = document.createElement('style');
    st.id = 'zr-toolbar-prefs-style';
    st.textContent = [
      'html[data-zr-hide-permissions="1"] [data-testid="permissions-selector-trigger"] { display: none !important; }',
      'html[data-zr-hide-voice="1"] [data-testid="voice-live-pill"] { display: none !important; }',
      'html[data-zr-hide-voice="1"] span:has(> [data-testid="voice-live-pill"]) { display: none !important; }',
    ].join('\n');
    (document.head || document.documentElement).appendChild(st);
  }
  installPrePaintToolbarCss();

  // Safe DOM helpers (never mutate unchanged nodes to avoid MutationObserver feedback loops)
  function setTextIfChanged(el, txt) {
    if (!el) return;
    var next = String(txt == null ? '' : txt);
    if (el.textContent !== next) {
      el.textContent = next;
    }
  }

  function setAttrIfChanged(el, attr, val) {
    if (!el) return;
    var next = String(val == null ? '' : val);
    if (el.getAttribute(attr) !== next) {
      el.setAttribute(attr, next);
    }
  }

  function setStylePropIfChanged(el, prop, val) {
    if (!el || !el.style) return;
    var next = String(val == null ? '' : val);
    if (el.style[prop] !== next) {
      el.style[prop] = next;
    }
  }

  function isOwnedZrNode(node) {
    var cur = node;
    var depth = 0;
    while (cur && depth < 14) {
      if (cur.nodeType === 1) {
        var id = cur.id || '';
        if (
          id === 'zr-application-screen' ||
          id === 'zr-application-settings-anchor' ||
          id === 'zr-nav-item-app-zr' ||
          id === 'zr-sidebar-item-app-zr' ||
          id === 'zr-update-banner' ||
          id === 'zr-ponytail-band' ||
          id === 'zr-robot-dock' ||
          id === 'zr-home-bg' ||
          id.indexOf('zr-settings-') === 0
        ) {
          return true;
        }
      }
      cur = cur.parentNode;
      depth++;
    }
    return false;
  }

  // Language & Safe Non-Blocking I18N Engine
  var LANG_OPTIONS = [
    { value: 'auto', official: '' },
    { value: 'en', official: 'en' },
    { value: 'id', official: 'id' },
    { value: 'es', official: 'es' },
    { value: 'ru', official: 'ru' },
    { value: 'ar', official: 'ar' },
    { value: 'zh-cn', official: 'zh-CN' },
    { value: 'zh-tw', official: 'zh-TW' },
  ];

  var UI_COPY = {
    en: {
      appZrNav: 'Application ZR',
      appZrHeader: 'Application ZR',
      appZrSubtitle: 'Manage Antigravity ZR Android app settings.',
      backLabel: 'Back',
      langSection: 'Language',
      langTitle: 'App Language',
      langDesc: 'Choose the display language for menus, settings, and dialogs.',
      autoLabel: 'Auto (System)',
      updSection: 'Application Updates',
      updRowTitle: 'Antigravity ZR for Android',
      updEnabled: 'Automatic GitHub Releases OTA updates enabled.',
      updCheck: 'Check for Updates',
      updChecking: 'Checking...',
      updDownloading: 'Downloading...',
      updRestart: 'Restart to Update',
      updReady: 'Update ready to install: v',
      updUpToDate: 'Up to date (latest version installed).',
      updError: 'Update check failed. Tap to retry.',
      bakSection: 'Backup & Restore',
      bakRowTitle: 'Portable User Data',
      bakScanning: 'Scanning user data...',
      bakSummary: 'Selected: {size} uncompressed ({files} files) · compressed into .zip on save.',
      bakExport: 'Export Backup',
      bakExporting: 'Exporting...',
      bakRestore: 'Restore Backup',
      bakConv: 'Conversations & Artifacts',
      bakSkills: 'Skills, Rules & Plugins',
      bakProj: 'Projects & Settings',
      bakLocation: 'Save location: default Download, or choose any folder when exporting.',
      bakLastSaved: 'Last backup: {name} ({folder})',
      bakSecurity: 'OAuth sign-in tokens, private keys (.jks, .netrc, SSH), and scratch caches are excluded.',
      barSection: 'Chat Input Bar',
      barPermTitle: 'Hide Permissions Selector',
      barPermDesc: 'Hide the agent permissions preset button from the chat input toolbar.',
      barVoiceTitle: 'Hide Voice Mode Button',
      barVoiceDesc: 'Hide the live voice mode button from the chat input toolbar.',
      pwrSection: 'Power & Background',
      pwrIdleTitle: 'Auto-Stop When Idle',
      pwrIdleDesc: 'Automatically stop the local engine after being idle in the background with no active agent runs.',
      pwrSwipeTitle: 'Stop When Swiped Away',
      pwrSwipeDesc: 'Stop the local engine when Antigravity ZR is swiped from Recents (if idle).',
      pwrWakeTitle: 'Hold CPU Wake Lock 24/7',
      pwrWakeDesc: 'Keep the CPU awake even while idle in the background. Leave off to save battery.',
      pwrCtrlTitle: 'Local Engine Control',
      pwrCtrlDesc: 'Cleanly shut down the background engine and close the app without force-stopping.',
      pwrStopExit: 'Stop & Exit',
      robotSection: 'ZR Theme Companion',
      robotTitle: 'ZR Typing Robot',
      robotDesc: 'Show the animated dual-monitor ZR typing robot in chat when the ZR Theme plugin is enabled. On by default; stops the chat canvas and animation loop when off.',
      robotNeedPlugin: 'Install and enable ZR Theme from Plugins > Marketplace to activate live Rust hook status.',
      bandTitle: 'Show ZR Ponytail Band',
      bandDesc: 'Show the compact status band above the chat input when the ZR Ponytail plugin is enabled (without typing /zrponytail band).',
      bandNeedPlugin: 'Install and enable ZR Ponytail from Plugins > Marketplace first.',
      zragySection: 'ZRagy (Gemini Web)',
      zragyConnected: 'Connected Accounts ({count})',
      zragyQuotaNote: 'Separate token & quota from local Antigravity',
      zragyEmpty: 'No Gemini Web accounts connected yet.',
      zragyBadgeActive: 'Active',
      zragyBadgeReady: 'Ready',
      zragyBadgeCooldown: 'Limit 429',
      zragyMetaFmt: ' · {models} models · {reqs} req today',
      zragyRemove: 'Remove',
      zragyRelayTitle: 'Auto-enable on new chats',
      zragyRelayDesc: 'When enabled, new chats connect directly to Gemini Web without typing /zragy.',
      zragyAddBtn: '+ Add Gemini Web Account',
      zragyImportBtn: 'Advanced: Import cookies.txt',
      zragyAccountFallback: 'account-',
      idle0: 'Never',
      idle5: '5 minutes',
      idle10: '10 minutes',
      idle15: '15 minutes',
      idle30: '30 minutes',
      idle60: '1 hour',
    },
    id: {
      appZrNav: 'Application ZR',
      appZrHeader: 'Application ZR',
      appZrSubtitle: 'Kelola pengaturan aplikasi Android Antigravity ZR.',
      backLabel: 'Kembali',
      langSection: 'Bahasa',
      langTitle: 'Bahasa Aplikasi',
      langDesc: 'Pilih bahasa tampilan untuk menu, pengaturan, dan dialog.',
      autoLabel: 'Otomatis (Sistem)',
      updSection: 'Pembaruan Aplikasi',
      updRowTitle: 'Antigravity ZR untuk Android',
      updEnabled: 'Pembaruan OTA otomatis via GitHub Releases aktif.',
      updCheck: 'Periksa Pembaruan',
      updChecking: 'Memeriksa...',
      updDownloading: 'Mengunduh...',
      updRestart: 'Mulai Ulang untuk Memperbarui',
      updReady: 'Pembaruan siap dipasang: v',
      updUpToDate: 'Sudah terbaru (versi terbaru terpasang).',
      updError: 'Gagal memeriksa pembaruan. Ketuk untuk coba lagi.',
      bakSection: 'Cadangan & Pemulihan',
      bakRowTitle: 'Data Pengguna Portabel',
      bakScanning: 'Memindai data pengguna...',
      bakSummary: 'Dipilih: {size} sebelum kompresi ({files} file) · dikompres menjadi .zip saat disimpan.',
      bakExport: 'Ekspor Cadangan',
      bakExporting: 'Mengekspor...',
      bakRestore: 'Pulihkan Cadangan',
      bakConv: 'Percakapan & Artefak',
      bakSkills: 'Skill, Aturan & Plugin',
      bakProj: 'Proyek & Pengaturan',
      bakLocation: 'Lokasi simpan: default Download, atau pilih folder sendiri saat ekspor.',
      bakLastSaved: 'Backup terakhir: {name} ({folder})',
      bakSecurity: 'Token login OAuth, kunci privat (.jks, .netrc, SSH), dan cache sementara dikecualikan.',
      barSection: 'Bilah Input Obrolan',
      barPermTitle: 'Sembunyikan Pemilih Izin',
      barPermDesc: 'Sembunyikan tombol preset izin agen dari bilah input obrolan.',
      barVoiceTitle: 'Sembunyikan Tombol Mode Suara',
      barVoiceDesc: 'Sembunyikan tombol mode suara langsung dari bilah input obrolan.',
      pwrSection: 'Daya & Latar Belakang',
      pwrIdleTitle: 'Hentikan Otomatis Saat Menganggur',
      pwrIdleDesc: 'Hentikan mesin lokal otomatis setelah menganggur di latar belakang tanpa proses agen.',
      pwrSwipeTitle: 'Hentikan Saat Ditutup dari Recents',
      pwrSwipeDesc: 'Hentikan mesin lokal saat Antigravity ZR digeser keluar dari Recents (jika menganggur).',
      pwrWakeTitle: 'Tahan CPU Wake Lock 24/7',
      pwrWakeDesc: 'Jaga CPU tetap aktif meski menganggur di latar belakang. Matikan untuk hemat baterai.',
      pwrCtrlTitle: 'Kontrol Mesin Lokal',
      pwrCtrlDesc: 'Hentikan mesin latar belakang dengan rapi dan tutup aplikasi tanpa force-stop.',
      pwrStopExit: 'Hentikan & Keluar',
      robotSection: 'Pendamping ZR Theme',
      robotTitle: 'Robot Ngetik ZR',
      robotDesc: 'Tampilkan robot ngetik interaktif dual-monitor ZR di chat saat plugin ZR Theme aktif. Default aktif; menghentikan canvas dan loop animasi saat dimatikan.',
      robotNeedPlugin: 'Pasang dan aktifkan plugin ZR Theme di Plugins > Marketplace untuk mengaktifkan status hook Rust.',
      bandTitle: 'Tampilkan ZR Ponytail Band',
      bandDesc: 'Tampilkan bilah status ringkas di atas kotak ketik chat saat plugin ZR Ponytail aktif (tanpa mengetik /zrponytail band).',
      bandNeedPlugin: 'Pasang dan aktifkan plugin ZR Ponytail di Plugins > Marketplace terlebih dulu.',
      zragySection: 'ZRagy (Gemini Web)',
      zragyConnected: 'Akun Terhubung ({count})',
      zragyQuotaNote: 'Kuota & token terpisah dari Antigravity lokal',
      zragyEmpty: 'Belum ada akun Gemini Web yang terhubung.',
      zragyBadgeActive: 'Aktif',
      zragyBadgeReady: 'Siap',
      zragyBadgeCooldown: 'Limit 429',
      zragyMetaFmt: ' · {models} model · {reqs} req hari ini',
      zragyRemove: 'Hapus',
      zragyRelayTitle: 'Aktif otomatis di chat baru',
      zragyRelayDesc: 'Bila aktif, chat baru langsung terhubung ke Gemini Web tanpa mengetik /zragy.',
      zragyAddBtn: '+ Tambah Akun Gemini Web',
      zragyImportBtn: 'Opsi lanjutan: Impor cookies.txt',
      zragyAccountFallback: 'akun-',
      idle0: 'Jangan Pernah',
      idle5: '5 menit',
      idle10: '10 menit',
      idle15: '15 menit',
      idle30: '30 menit',
      idle60: '1 jam',
    },
    es: {
      appZrNav: 'Application ZR',
      appZrHeader: 'Application ZR',
      appZrSubtitle: 'Administra los ajustes de Antigravity ZR para Android.',
      backLabel: 'Atrás',
      langSection: 'Idioma',
      langTitle: 'Idioma de la aplicación',
      langDesc: 'Elige el idioma de menús, ajustes y cuadros de diálogo.',
      autoLabel: 'Automático (Sistema)',
      updSection: 'Actualizaciones de la aplicación',
      updRowTitle: 'Antigravity ZR para Android',
      updEnabled: 'Actualizaciones OTA automáticas desde GitHub Releases activadas.',
      updCheck: 'Buscar actualizaciones',
      updChecking: 'Buscando...',
      updDownloading: 'Descargando...',
      updRestart: 'Reiniciar para actualizar',
      updReady: 'Actualización lista: v',
      updUpToDate: 'Actualizado (última versión instalada).',
      updError: 'Error al buscar actualizaciones. Toca para reintentar.',
      bakSection: 'Copia de seguridad y restauración',
      bakRowTitle: 'Datos portables de usuario',
      bakScanning: 'Escaneando datos de usuario...',
      bakSummary: 'Seleccionado: {size} sin comprimir ({files} archivos) · comprimido en .zip al guardar.',
      bakExport: 'Exportar copia',
      bakExporting: 'Exportando...',
      bakRestore: 'Restaurar copia',
      bakConv: 'Conversaciones y artefactos',
      bakSkills: 'Habilidades, reglas y plugins',
      bakProj: 'Proyectos y ajustes',
      bakLocation: 'Ubicación: Download por defecto, o elige cualquier carpeta al exportar.',
      bakLastSaved: 'Última copia: {name} ({folder})',
      bakSecurity: 'Se excluyen tokens OAuth, claves privadas (.jks, .netrc, SSH) y cachés temporales.',
      barSection: 'Barra de chat',
      barPermTitle: 'Ocultar selector de permisos',
      barPermDesc: 'Oculta el botón de permisos del agente en la barra del chat.',
      barVoiceTitle: 'Ocultar botón de modo voz',
      barVoiceDesc: 'Oculta el botón de voz en vivo en la barra del chat.',
      pwrSection: 'Energía y segundo plano',
      pwrIdleTitle: 'Detener automáticamente al estar inactivo',
      pwrIdleDesc: 'Detiene el motor local tras estar inactivo en segundo plano sin agentes activos.',
      pwrSwipeTitle: 'Detener al deslizar de Recientes',
      pwrSwipeDesc: 'Detiene el motor local al cerrar Antigravity ZR desde Recientes (si está inactivo).',
      pwrWakeTitle: 'Mantener CPU activa 24/7',
      pwrWakeDesc: 'Mantiene la CPU despierta incluso en reposo. Desactívalo para ahorrar batería.',
      pwrCtrlTitle: 'Control del motor local',
      pwrCtrlDesc: 'Apaga limpiamente el motor en segundo plano y cierra la app sin forzar detención.',
      pwrStopExit: 'Detener y salir',
      robotSection: 'Compañero ZR Theme',
      robotTitle: 'Robot ZR escribiendo',
      robotDesc: 'Muestra el robot interactivo ZR con doble monitor cuando el plugin ZR Theme está activo. Activado por defecto; detiene el lienzo y la animación al apagarlo.',
      robotNeedPlugin: 'Instala y activa ZR Theme en Plugins > Marketplace para habilitar el estado del hook Rust.',
      bandTitle: 'Mostrar ZR Ponytail Band',
      bandDesc: 'Muestra la barra compacta de estado sobre el cuadro de chat cuando ZR Ponytail está activo (sin escribir /zrponytail band).',
      bandNeedPlugin: 'Instala y activa ZR Ponytail en Plugins > Marketplace primero.',
      zragySection: 'ZRagy (Gemini Web)',
      zragyConnected: 'Cuentas conectadas ({count})',
      zragyQuotaNote: 'Cuota y tokens separados de Antigravity local',
      zragyEmpty: 'Aún no hay cuentas de Gemini Web conectadas.',
      zragyBadgeActive: 'Activa',
      zragyBadgeReady: 'Lista',
      zragyBadgeCooldown: 'Límite 429',
      zragyMetaFmt: ' · {models} modelos · {reqs} req hoy',
      zragyRemove: 'Eliminar',
      zragyRelayTitle: 'Activar automáticamente en nuevos chats',
      zragyRelayDesc: 'Si está activo, los nuevos chats se conectan a Gemini Web sin escribir /zragy.',
      zragyAddBtn: '+ Añadir cuenta de Gemini Web',
      zragyImportBtn: 'Avanzado: Importar cookies.txt',
      zragyAccountFallback: 'cuenta-',
      idle0: 'Nunca',
      idle5: '5 minutos',
      idle10: '10 minutos',
      idle15: '15 minutos',
      idle30: '30 minutos',
      idle60: '1 hora',
    },
    ru: {
      appZrNav: 'Application ZR',
      appZrHeader: 'Application ZR',
      appZrSubtitle: 'Управление настройками Android-приложения Antigravity ZR.',
      backLabel: 'Назад',
      langSection: 'Язык',
      langTitle: 'Язык приложения',
      langDesc: 'Выберите язык интерфейса для меню, настроек и диалогов.',
      autoLabel: 'Авто (система)',
      updSection: 'Обновления приложения',
      updRowTitle: 'Antigravity ZR для Android',
      updEnabled: 'Автообновления OTA через GitHub Releases включены.',
      updCheck: 'Проверить обновления',
      updChecking: 'Проверка...',
      updDownloading: 'Загрузка...',
      updRestart: 'Перезапустить для обновления',
      updReady: 'Готово к установке: v',
      updUpToDate: 'Установлена последняя версия.',
      updError: 'Ошибка проверки. Нажмите для повтора.',
      bakSection: 'Резерное копирование',
      bakRowTitle: 'Переносимые данные пользователя',
      bakScanning: 'Сканирование данных...',
      bakSummary: 'Выбрано: {size} ({files} файлов) · сжимается в .zip при сохранении.',
      bakExport: 'Создать копию',
      bakExporting: 'Экспорт...',
      bakRestore: 'Восстановить',
      bakConv: 'Диалоги и артефакты',
      bakSkills: 'Навыки, правила и плагины',
      bakProj: 'Проекты и настройки',
      bakLocation: 'Папка сохранения: Download по умолчанию или выберите любую папку при экспорте.',
      bakLastSaved: 'Последняя копия: {name} ({folder})',
      bakSecurity: 'Токены OAuth, приватные ключи (.jks, .netrc, SSH) и временный кэш исключены.',
      barSection: 'Панель ввода чата',
      barPermTitle: 'Скрыть выбор разрешений',
      barPermDesc: 'Скрывает кнопку режима разрешений агента на панели чата.',
      barVoiceTitle: 'Скрыть кнопку голосового режима',
      barVoiceDesc: 'Скрывает кнопку голосового режима на панели чата.',
      pwrSection: 'Питание и фон',
      pwrIdleTitle: 'Автоостановка при простое',
      pwrIdleDesc: 'Автоматически останавливать движок после простоя в фоне без активных задач.',
      pwrSwipeTitle: 'Останавливать при смахивании',
      pwrSwipeDesc: 'Останавливать локальный движок при закрытии из списка недавних (при простое).',
      pwrWakeTitle: 'Удерживать CPU 24/7',
      pwrWakeDesc: 'Не давать CPU засыпать в фоне. Выключите для экономии заряда.',
      pwrCtrlTitle: 'Управление локальным движком',
      pwrCtrlDesc: 'Корректно завершить фоновый движок и закрыть приложение.',
      pwrStopExit: 'Остановить и выйти',
      robotSection: 'Компаньон ZR Theme',
      robotTitle: 'Печатающий робот ZR',
      robotDesc: 'Показывает интерактивного робота ZR с двумя мониторами в чате при активном плагине ZR Theme. Включен по умолчанию; при отключении останавливает холст и анимацию.',
      robotNeedPlugin: 'Установите и включите плагин ZR Theme в Plugins > Marketplace.',
      bandTitle: 'Показать ZR Ponytail Band',
      bandDesc: 'Показывает компактную панель статуса над полем ввода чата при активном плагине ZR Ponytail (без команды /zrponytail band).',
      bandNeedPlugin: 'Сначала установите и включите плагин ZR Ponytail в Plugins > Marketplace.',
      zragySection: 'ZRagy (Gemini Web)',
      zragyConnected: 'Подключённые аккаунты ({count})',
      zragyQuotaNote: 'Отдельная квота и токены от локального Antigravity',
      zragyEmpty: 'Аккаунты Gemini Web ещё не подключены.',
      zragyBadgeActive: 'Активен',
      zragyBadgeReady: 'Готов',
      zragyBadgeCooldown: 'Лимит 429',
      zragyMetaFmt: ' · {models} мод. · {reqs} запр. сегодня',
      zragyRemove: 'Удалить',
      zragyRelayTitle: 'Автовключение в новых чатах',
      zragyRelayDesc: 'Если включено, новые чаты сразу подключаются к Gemini Web без команды /zragy.',
      zragyAddBtn: '+ Добавить аккаунт Gemini Web',
      zragyImportBtn: 'Дополнительно: импорт cookies.txt',
      zragyAccountFallback: 'аккаунт-',
      idle0: 'Никогда',
      idle5: '5 минут',
      idle10: '10 минут',
      idle15: '15 минут',
      idle30: '30 минут',
      idle60: '1 час',
    },
    ar: {
      appZrNav: 'Application ZR',
      appZrHeader: 'Application ZR',
      appZrSubtitle: 'إدارة إعدادات تطبيق أندرويد Antigravity ZR.',
      backLabel: 'رجوع',
      langSection: 'اللغة',
      langTitle: 'لغة التطبيق',
      langDesc: 'اختر لغة العرض للقوائم والإعدادات ومربعات الحوار.',
      autoLabel: 'تلقائي (النظام)',
      updSection: 'تحديثات التطبيق',
      updRowTitle: 'Antigravity ZR لأندرويد',
      updEnabled: 'التحديثات التلقائية عبر GitHub Releases مفعّلة.',
      updCheck: 'التحقق من التحديثات',
      updChecking: 'جارٍ التحقق...',
      updDownloading: 'جارٍ التنزيل...',
      updRestart: 'أعد التشغيل للتحديث',
      updReady: 'التحديث جاهز للتثبيت: v',
      updUpToDate: 'محدّث (أحدث إصدار مثبت).',
      updError: 'فشل التحقق من التحديثات. انقر لإعادة المحاولة.',
      bakSection: 'النسخ الاحتياطي والاستعادة',
      bakRowTitle: 'بيانات المستخدم المحمولة',
      bakScanning: 'جارٍ فحص البيانات...',
      bakSummary: 'المحدد: {size} ({files} ملف) · يُضغط في ملف .zip عند الحفظ.',
      bakExport: 'تصدير نسخة احتياطية',
      bakExporting: 'جارٍ التصدير...',
      bakRestore: 'استعادة نسخة',
      bakConv: 'المحادثات والملفات الناتجة',
      bakSkills: 'المهارات والقواعد والإضافات',
      bakProj: 'المشاريع والإعدادات',
      bakLocation: 'مكان الحفظ: مجلد Download افتراضيًا، أو اختر أي مجلد عند التصدير.',
      bakLastSaved: 'آخر نسخة: {name} ({folder})',
      bakSecurity: 'يتم استبعاد رموز OAuth والمفاتيح الخاصة وملفات التخزين المؤقت.',
      barSection: 'شريط إدخال الدردشة',
      barPermTitle: 'إخفاء محدد الأذونات',
      barPermDesc: 'إخفاء زر أذونات الوكيل من شريط إدخال الدردشة.',
      barVoiceTitle: 'إخفاء زر الوضع الصوتي',
      barVoiceDesc: 'إخفاء زر الصوت المباشر من شريط إدخال الدردشة.',
      pwrSection: 'الطاقة والخلفية',
      pwrIdleTitle: 'إيقاف تلقائي عند الخمول',
      pwrIdleDesc: 'إيقاف المحرك المحلي تلقائياً بعد الخمول في الخلفية دون مهام نشطة.',
      pwrSwipeTitle: 'إيقاف عند الإغلاق من التطبيقات الأخيرة',
      pwrSwipeDesc: 'إيقاف المحرك المحلي عند سحب التطبيق للإغلاق أثناء الخمول.',
      pwrWakeTitle: 'إبقاء المعالج نشطاً 24/7',
      pwrWakeDesc: 'إبقاء المعالج مستيقظاً حتى عند الخمول. أوقفه لتوفير البطارية.',
      pwrCtrlTitle: 'التحكم بالمحرك المحلي',
      pwrCtrlDesc: 'إيقاف المحرك بأمان وإغلاق التطبيق دون إغلاق إجباري.',
      pwrStopExit: 'إيقاف وخروج',
      robotSection: 'مرافق ZR Theme',
      robotTitle: 'روبوت الكتابة ZR',
      robotDesc: 'عرض روبوت ZR التفاعلي بشاشتين في المحادثة عند تفعيل إضافة ZR Theme. مفعّل افتراضياً؛ يوقف اللوحة والحركة عند إيقافه.',
      robotNeedPlugin: 'ثبّت وفعّل إضافة ZR Theme من Plugins > Marketplace.',
      bandTitle: 'إظهار شريط ZR Ponytail',
      bandDesc: 'إظهار شريط الحالة المدمج فوق مربع المحادثة عند تفعيل إضافة ZR Ponytail (دون كتابة /zrponytail band).',
      bandNeedPlugin: 'ثبّت وفعّل إضافة ZR Ponytail من Plugins > Marketplace أولاً.',
      zragySection: 'ZRagy (Gemini Web)',
      zragyConnected: 'الحسابات المتصلة ({count})',
      zragyQuotaNote: 'حصة ورموز منفصلة عن Antigravity المحلي',
      zragyEmpty: 'لا توجد حسابات Gemini Web متصلة بعد.',
      zragyBadgeActive: 'نشط',
      zragyBadgeReady: 'جاهز',
      zragyBadgeCooldown: 'حد 429',
      zragyMetaFmt: ' · {models} نماذج · {reqs} طلب اليوم',
      zragyRemove: 'إزالة',
      zragyRelayTitle: 'تفعيل تلقائي في المحادثات الجديدة',
      zragyRelayDesc: 'عند التفعيل، تتصل المحادثات الجديدة بـ Gemini Web تلقائياً دون كتابة /zragy.',
      zragyAddBtn: '+ إضافة حساب Gemini Web',
      zragyImportBtn: 'متقدم: استيراد cookies.txt',
      zragyAccountFallback: 'حساب-',
      idle0: 'أبداً',
      idle5: '5 دقائق',
      idle10: '10 دقائق',
      idle15: '15 دقيقة',
      idle30: '30 دقيقة',
      idle60: 'ساعة واحدة',
    },
    'zh-cn': {
      appZrNav: 'Application ZR',
      appZrHeader: 'Application ZR',
      appZrSubtitle: '管理 Antigravity ZR Android 应用设置。',
      backLabel: '返回',
      langSection: '语言',
      langTitle: '应用语言',
      langDesc: '选择菜单、设置和对话框的界面显示语言。',
      autoLabel: '自动（跟随系统）',
      updSection: '应用更新',
      updRowTitle: 'Antigravity ZR Android 版',
      updEnabled: '已启用 GitHub Releases 自动 OTA 更新。',
      updCheck: '检查更新',
      updChecking: '正在检查...',
      updDownloading: '正在下载...',
      updRestart: '重启以更新',
      updReady: '新版本已就绪: v',
      updUpToDate: '已是最新版本。',
      updError: '检查更新失败，点击重试。',
      bakSection: '备份与恢复',
      bakRowTitle: '便携式用户数据',
      bakScanning: '正在扫描用户数据...',
      bakSummary: '已选: {size} ({files} 个文件) · 保存时压缩为 .zip。',
      bakExport: '导出备份',
      bakExporting: '正在导出...',
      bakRestore: '恢复备份',
      bakConv: '对话与生成产物',
      bakSkills: '技能、规则与插件',
      bakProj: '项目与设置',
      bakLocation: '保存位置：默认 Download，也可在导出时自由选择任意文件夹。',
      bakLastSaved: '上次备份：{name} ({folder})',
      bakSecurity: '已自动排除 OAuth 登录令牌、私钥 (.jks, .netrc, SSH) 与临时缓存。',
      barSection: '聊天输入栏',
      barPermTitle: '隐藏权限选择器',
      barPermDesc: '在聊天输入栏隐藏智能体权限预设按钮。',
      barVoiceTitle: '隐藏语音模式按钮',
      barVoiceDesc: '在聊天输入栏隐藏实时语音模式按钮。',
      pwrSection: '电源与后台',
      pwrIdleTitle: '空闲时自动停止',
      pwrIdleDesc: '当后台空闲且无活跃智能体任务时自动停止本地引擎。',
      pwrSwipeTitle: '划掉任务时停止',
      pwrSwipeDesc: '从最近任务划掉 Antigravity ZR 且处于空闲时停止本地引擎。',
      pwrWakeTitle: '24/7 保持 CPU 唤醒锁',
      pwrWakeDesc: '后台空闲时也保持 CPU 唤醒；关闭可节省电量。',
      pwrCtrlTitle: '本地引擎控制',
      pwrCtrlDesc: '安全关闭后台引擎并退出应用，无需强行停止。',
      pwrStopExit: '停止并退出',
      robotSection: 'ZR Theme 伴侣',
      robotTitle: 'ZR 打字机器人',
      robotDesc: '启用 ZR Theme 插件时在聊天界面显示交互式双屏 ZR 打字机器人。默认开启；关闭后停止画布与动画循环。',
      robotNeedPlugin: '请先在 Plugins > Marketplace 安装并启用 ZR Theme 插件。',
      bandTitle: '显示 ZR Ponytail 状态栏',
      bandDesc: '启用 ZR Ponytail 插件时在聊天输入框上方显示紧凑状态栏（无需输入 /zrponytail band）。',
      bandNeedPlugin: '请先在 Plugins > Marketplace 安装并启用 ZR Ponytail 插件。',
      zragySection: 'ZRagy (Gemini Web)',
      zragyConnected: '已连接账号 ({count})',
      zragyQuotaNote: '与本地 Antigravity 独立的配额与令牌',
      zragyEmpty: '尚未连接任何 Gemini Web 账号。',
      zragyBadgeActive: '当前',
      zragyBadgeReady: '就绪',
      zragyBadgeCooldown: '限流 429',
      zragyMetaFmt: ' · {models} 个模型 · 今日 {reqs} 次请求',
      zragyRemove: '移除',
      zragyRelayTitle: '新建对话时自动启用',
      zragyRelayDesc: '开启后，新对话将直接连接 Gemini Web，无需输入 /zragy。',
      zragyAddBtn: '+ 添加 Gemini Web 账号',
      zragyImportBtn: '高级选项：导入 cookies.txt',
      zragyAccountFallback: '账号-',
      idle0: '从不',
      idle5: '5 分钟',
      idle10: '10 分钟',
      idle15: '15 分钟',
      idle30: '30 分钟',
      idle60: '1 小时',
    },
    'zh-tw': {
      appZrNav: 'Application ZR',
      appZrHeader: 'Application ZR',
      appZrSubtitle: '管理 Antigravity ZR Android 應用程式設定。',
      backLabel: '返回',
      langSection: '語言',
      langTitle: '應用程式語言',
      langDesc: '選擇選單、設定與對話方塊的介面顯示語言。',
      autoLabel: '自動（跟隨系統）',
      updSection: '應用程式更新',
      updRowTitle: 'Antigravity ZR Android 版',
      updEnabled: '已啟用 GitHub Releases 自動 OTA 更新。',
      updCheck: '檢查更新',
      updChecking: '正在檢查...',
      updDownloading: '正在下載...',
      updRestart: '重新啟動以更新',
      updReady: '更新已準備就緒: v',
      updUpToDate: '目前已是最新版本。',
      updError: '檢查更新失敗，點擊重試。',
      bakSection: '備份與還原',
      bakRowTitle: '可攜式使用者資料',
      bakScanning: '正在掃描使用者資料...',
      bakSummary: '已選取: {size} ({files} 個檔案) · 儲存時壓縮為 .zip。',
      bakExport: '匯出備份',
      bakExporting: '正在匯出...',
      bakRestore: '還原備份',
      bakConv: '對話與產出檔案',
      bakSkills: '技能、規則與外掛',
      bakProj: '專案與設定',
      bakLocation: '儲存位置：預設 Download，也可在匯出時自由選擇任意資料夾。',
      bakLastSaved: '上次備份：{name} ({folder})',
      bakSecurity: '已自動排除 OAuth 登入憑證、私鑰 (.jks, .netrc, SSH) 與暫存快取。',
      barSection: '聊天輸入列',
      barPermTitle: '隱藏權限選擇器',
      barPermDesc: '在聊天輸入列隱藏代理權限預設按鈕。',
      barVoiceTitle: '隱藏語音模式按鈕',
      barVoiceDesc: '在聊天輸入列隱藏即時語音模式按鈕。',
      pwrSection: '電源與背景',
      pwrIdleTitle: '閒置時自動停止',
      pwrIdleDesc: '在背景閒置且無作用中代理任務時自動停止本地引擎。',
      pwrSwipeTitle: '從最近使用滑除時停止',
      pwrSwipeDesc: '從最近使用滑除 Antigravity ZR 且處於閒置時停止本地引擎。',
      pwrWakeTitle: '24/7 維持 CPU 喚醒鎖',
      pwrWakeDesc: '背景閒置時仍保持 CPU 喚醒；關閉可節省電量。',
      pwrCtrlTitle: '本地引擎控制',
      pwrCtrlDesc: '安全關閉背景引擎並結束應用程式，無須強制停止。',
      pwrStopExit: '停止並結束',
      robotSection: 'ZR Theme 伴侶',
      robotTitle: 'ZR 打字機器人',
      robotDesc: '啟用 ZR Theme 外掛時在聊天介面顯示互動式雙螢幕 ZR 打字機器人。預設開啟；關閉後停止畫布與動畫迴圈。',
      robotNeedPlugin: '請先在 Plugins > Marketplace 安裝並啟用 ZR Theme 外掛。',
      bandTitle: '顯示 ZR Ponytail 狀態列',
      bandDesc: '啟用 ZR Ponytail 外掛時在聊天輸入框上方顯示精簡狀態列（無需輸入 /zrponytail band）。',
      bandNeedPlugin: '請先在 Plugins > Marketplace 安裝並啟用 ZR Ponytail 外掛。',
      zragySection: 'ZRagy (Gemini Web)',
      zragyConnected: '已連線帳號 ({count})',
      zragyQuotaNote: '與本機 Antigravity 獨立的配額與權杖',
      zragyEmpty: '尚未連線任何 Gemini Web 帳號。',
      zragyBadgeActive: '使用中',
      zragyBadgeReady: '就緒',
      zragyBadgeCooldown: '限流 429',
      zragyMetaFmt: ' · {models} 個模型 · 今日 {reqs} 次請求',
      zragyRemove: '移除',
      zragyRelayTitle: '新建對話時自動啟用',
      zragyRelayDesc: '開啟後，新對話將直接連線至 Gemini Web，無需輸入 /zragy。',
      zragyAddBtn: '+ 新增 Gemini Web 帳號',
      zragyImportBtn: '進階選項：匯入 cookies.txt',
      zragyAccountFallback: '帳號-',
      idle0: '永不',
      idle5: '5 分鐘',
      idle10: '10 分鐘',
      idle15: '15 分鐘',
      idle30: '30 分鐘',
      idle60: '1 小時',
    },
  };

  var EXTRA_DICT = {
    ar: {
      'General': 'عام',
      'Application': 'التطبيق',
      'Appearance': 'المظهر',
      'Voice': 'الصوت',
      'Shortcuts': 'الاختصارات',
      'Notifications': 'الإشعارات',
      'Account': 'الحساب',
      'Models': 'النماذج',
      'Permissions': 'الأذونات',
      'Browser': 'المتصفح',
      'Customizations': 'التخصيصات',
      'Agents': 'الوكلاء',
      'Back': 'رجوع',
      'Settings': 'الإعدادات',
      'Plugins': 'الإضافات',
      'Skills': 'المهارات',
      'Rules': 'القواعد',
      'Search': 'بحث',
      'Install': 'تثبيت',
      'Installed': 'مثبّت',
      'Add': 'إضافة',
      'Cancel': 'إلغاء',
      'Close': 'إغلاق',
      'Save': 'حفظ',
      'Delete': 'حذف',
      'Enable': 'تفعيل',
      'Disable': 'تعطيل',
      'Interface Layout': 'تخطيط الواجهة',
      'Prevent sleep': 'منع السكون',
      'Keep in menu bar': 'إبقاء في شريط القائمة',
      'Advanced Settings': 'إعدادات متقدمة',
      'Open System Preferences': 'فتح تفضيلات النظام',
    },
  };

  var SKIP_TAGS = { SCRIPT: 1, STYLE: 1, CODE: 1, PRE: 1, SVG: 1, NOSCRIPT: 1, TEXTAREA: 1, SELECT: 1, OPTION: 1 };
  var enMessagesPromise = null;
  var catalogCache = {};
  var activeDict = null;
  var origTextMap = new WeakMap();
  var origAttrMap = new WeakMap();
  var isApplyingI18n = false;
  var i18nObserver = null;
  var pendingMutationNodes = [];
  var mutationFlushTimer = null;

  function normalizeLangMode(raw) {
    var m = String(raw || '').trim().toLowerCase().replace(/_/g, '-');
    if (m === 'auto' || m === 'en' || m === 'id' || m === 'es' || m === 'ru' || m === 'ar' || m === 'zh-cn' || m === 'zh-tw') {
      return m;
    }
    if (m === 'in') return 'id';
    if (m.indexOf('zh') === 0) {
      return (m.indexOf('hant') >= 0 || m.indexOf('tw') >= 0 || m.indexOf('hk') >= 0) ? 'zh-tw' : 'zh-cn';
    }
    return 'auto';
  }

  function resolveLangFromMode(mode) {
    if (mode && mode !== 'auto') return mode;
    try {
      if (window.Android && typeof window.Android.getResolvedAppLanguage === 'function') {
        var nat = normalizeLangMode(window.Android.getResolvedAppLanguage());
        if (nat !== 'auto') return nat;
      }
    } catch (_) {}
    if (window.__ZR_RESOLVED_LANG__) {
      var r = normalizeLangMode(window.__ZR_RESOLVED_LANG__);
      if (r !== 'auto') return r;
    }
    var nav = String((navigator.languages && navigator.languages[0]) || navigator.language || 'en').toLowerCase();
    if (nav.indexOf('id') === 0 || nav.indexOf('in') === 0) return 'id';
    if (nav.indexOf('es') === 0) return 'es';
    if (nav.indexOf('ru') === 0) return 'ru';
    if (nav.indexOf('ar') === 0) return 'ar';
    if (nav.indexOf('zh') === 0) return (nav.indexOf('tw') >= 0 || nav.indexOf('hk') >= 0 || nav.indexOf('hant') >= 0) ? 'zh-tw' : 'zh-cn';
    return 'en';
  }

  var currentMode = (function () {
    try {
      if (window.Android && typeof window.Android.getAppLanguage === 'function') {
        return normalizeLangMode(window.Android.getAppLanguage());
      }
    } catch (_) {}
    if (window.__ZR_LANG__) return normalizeLangMode(window.__ZR_LANG__);
    try {
      var s = localStorage.getItem('zr_ui_lang');
      if (s) return normalizeLangMode(s);
    } catch (_) {}
    return 'auto';
  })();
  var currentLang = resolveLangFromMode(currentMode);

  function tCopy(key) {
    var table = UI_COPY[currentLang] || UI_COPY.en;
    return table[key] !== undefined ? table[key] : (UI_COPY.en[key] || key);
  }

  function officialLocaleFile(lang) {
    if (lang === 'zh-cn') return 'zh-CN';
    if (lang === 'zh-tw') return 'zh-TW';
    if (lang === 'id' || lang === 'es' || lang === 'ru' || lang === 'en') return lang;
    return '';
  }

  async function buildReverseDict(targetLang) {
    if (targetLang === 'en') return {};
    if (catalogCache[targetLang]) return catalogCache[targetLang];
    var dict = Object.create(null);
    var extra = EXTRA_DICT[targetLang];
    if (extra) {
      Object.keys(extra).forEach(function (k) { dict[k] = extra[k]; });
    }
    var fileCode = officialLocaleFile(targetLang);
    if (!fileCode) {
      catalogCache[targetLang] = dict;
      return dict;
    }
    try {
      if (!enMessagesPromise) {
        enMessagesPromise = fetch('/i18n/en.json').then(function (r) { return r.ok ? r.json() : {}; }).catch(function () { return {}; });
      }
      var results = await Promise.all([
        enMessagesPromise,
        fetch('/i18n/' + encodeURIComponent(fileCode) + '.json').then(function (r) { return r.ok ? r.json() : {}; }).catch(function () { return {}; }),
      ]);
      var enJson = results[0] || {};
      var tgtJson = results[1] || {};
      Object.keys(enJson).forEach(function (msgId) {
        var enEntry = enJson[msgId];
        var tgtEntry = tgtJson[msgId];
        var enMsg = enEntry && typeof enEntry.message === 'string' ? enEntry.message.trim() : '';
        var tgtMsg = tgtEntry && typeof tgtEntry.message === 'string' ? tgtEntry.message.trim() : '';
        if (enMsg && tgtMsg && enMsg !== tgtMsg && enMsg.indexOf('{') < 0 && enMsg.length <= 220) {
          if (!dict[enMsg]) dict[enMsg] = tgtMsg;
        }
      });
    } catch (_) {}
    catalogCache[targetLang] = dict;
    return dict;
  }

  function applyDocLangAttrs() {
    var docEl = document.documentElement;
    if (!docEl) return;
    var htmlLang = currentLang === 'zh-cn' ? 'zh-Hans' : (currentLang === 'zh-tw' ? 'zh-Hant' : currentLang);
    setAttrIfChanged(docEl, 'lang', htmlLang);
    setAttrIfChanged(docEl, 'dir', currentLang === 'ar' ? 'rtl' : 'ltr');
    setAttrIfChanged(docEl, 'data-zr-lang', currentLang);
    if (!document.getElementById('zr-i18n-bidi-css') && document.head) {
      var st = document.createElement('style');
      st.id = 'zr-i18n-bidi-css';
      st.textContent =
        'html[dir="rtl"] .monaco-editor, html[dir="rtl"] .xterm, html[dir="rtl"] .cm-editor, html[dir="rtl"] pre, html[dir="rtl"] code { direction: ltr; unicode-bidi: isolate; }' +
        'html[dir="rtl"] [data-lexical-editor="true"] p, html[dir="rtl"] [data-lexical-editor="true"] li { unicode-bidi: isolate; text-align: start; }';
      document.head.appendChild(st);
    }
  }

  function shouldSkipTranslation(el) {
    if (!el || el.nodeType !== 1) return true;
    var cur = el;
    var depth = 0;
    while (cur && depth < 12) {
      if (cur.nodeType === 1) {
        if (SKIP_TAGS[cur.tagName]) return true;
        if (cur.getAttribute('data-no-i18n') === '1' || cur.getAttribute('translate') === 'no') return true;
        if (cur.hasAttribute('data-icon') || cur.isContentEditable || cur.getAttribute('contenteditable') === 'true') return true;
        var id = cur.id || '';
        if (id === 'zr-application-screen' || id === 'zr-application-settings-anchor' || id === 'zr-ponytail-band' || id === 'zr-robot-dock' || id === 'zr-home-bg' || id.indexOf('zr-settings-') === 0) return true;
        var cls = typeof cur.className === 'string' ? cur.className : '';
        if (cls) {
          if (
            cls.indexOf('google-symbols') >= 0 ||
            cls.indexOf('material-symbols') >= 0 ||
            cls.indexOf('material-icons') >= 0 ||
            cls.indexOf('codicon') >= 0 ||
            cls.indexOf('monaco-editor') >= 0 ||
            cls.indexOf('xterm') >= 0 ||
            cls.indexOf('cm-editor') >= 0 ||
            cls.indexOf('prose') >= 0 ||
            cls.indexOf('markdown-body') >= 0
          ) {
            return true;
          }
        }
        var tid = cur.getAttribute('data-testid');
        if (
          tid === 'user-message' ||
          tid === 'assistant-message' ||
          tid === 'live-user-turn' ||
          (tid && (tid.indexOf('code-block') >= 0 || tid.indexOf('file-tree-item') >= 0))
        ) {
          return true;
        }
      }
      cur = cur.parentNode;
      depth++;
    }
    return false;
  }

  function translateTextStr(orig) {
    if (!activeDict || currentLang === 'en') return orig;
    var trimmed = orig.trim();
    if (!trimmed || trimmed.length <= 1) return orig;
    var hit = activeDict[trimmed];
    if (!hit) return orig;
    return orig.replace(trimmed, hit);
  }

  function processTextNode(node) {
    if (!node || node.nodeType !== 3) return;
    var parent = node.parentNode;
    if (shouldSkipTranslation(parent)) return;
    var curVal = node.data;
    if (!curVal || !curVal.trim()) return;
    var rec = origTextMap.get(node);
    var orig = rec && curVal === rec.trans ? rec.orig : curVal;
    var next = translateTextStr(orig);
    if (next !== orig || rec) {
      origTextMap.set(node, { orig: orig, trans: next });
      if (node.data !== next) node.data = next;
    }
  }

  var ATTR_NAMES = ['placeholder', 'aria-label', 'title'];
  function processElementAttrs(el) {
    if (shouldSkipTranslation(el)) return;
    var saved = origAttrMap.get(el);
    for (var i = 0; i < ATTR_NAMES.length; i++) {
      var attr = ATTR_NAMES[i];
      if (!el.hasAttribute(attr)) continue;
      var cur = el.getAttribute(attr);
      if (!cur) continue;
      var rec = saved && saved[attr];
      var orig = rec && cur === rec.trans ? rec.orig : cur;
      var next = translateTextStr(orig);
      if (next !== orig || rec) {
        if (!saved) {
          saved = {};
          origAttrMap.set(el, saved);
        }
        saved[attr] = { orig: orig, trans: next };
        if (cur !== next) el.setAttribute(attr, next);
      }
    }
  }

  function translateSubtree(root) {
    if (!root || typeof document === 'undefined') return;
    isApplyingI18n = true;
    try {
      if (root.nodeType === 3) {
        processTextNode(root);
        return;
      }
      if (root.nodeType !== 1 && root.nodeType !== 9 && root.nodeType !== 11) return;
      if (root.nodeType === 1 && isOwnedZrNode(root)) return;
      if (root.nodeType === 1) processElementAttrs(root);
      var tw = document.createTreeWalker(root, NodeFilter.SHOW_ELEMENT | NodeFilter.SHOW_TEXT, null, false);
      var n = tw.nextNode();
      while (n) {
        if (n.nodeType === 3) processTextNode(n);
        else if (n.nodeType === 1) processElementAttrs(n);
        n = tw.nextNode();
      }
    } catch (_) {
    } finally {
      isApplyingI18n = false;
    }
  }

  function ensureI18nObserver() {
    if (i18nObserver || typeof MutationObserver === 'undefined' || !document.body) return;
    i18nObserver = new MutationObserver(function (mutations) {
      if (isApplyingI18n || currentLang === 'en') return;
      for (var i = 0; i < mutations.length; i++) {
        var m = mutations[i];
        var tgt = m.target;
        if (tgt && isOwnedZrNode(tgt)) continue;
        if (m.type === 'characterData' && tgt) pendingMutationNodes.push(tgt);
        else if (m.type === 'childList' && m.addedNodes) {
          for (var j = 0; j < m.addedNodes.length; j++) {
            var an = m.addedNodes[j];
            if (an && !isOwnedZrNode(an)) pendingMutationNodes.push(an);
          }
        }
      }
      if (pendingMutationNodes.length > 0 && !mutationFlushTimer) {
        var flushMutations = function () {
          mutationFlushTimer = null;
          var batch = pendingMutationNodes.splice(0, 60);
          batch.forEach(translateSubtree);
          if (pendingMutationNodes.length > 0) {
            mutationFlushTimer = setTimeout(flushMutations, 30);
          }
        };
        mutationFlushTimer = setTimeout(flushMutations, 60);
      }
    });
    i18nObserver.observe(document.body, { childList: true, subtree: true, characterData: true });
  }

  var langChangeSeq = 0;
  function applyLanguageAsync(nextMode) {
    var seq = ++langChangeSeq;
    var mode = normalizeLangMode(nextMode);
    currentMode = mode;
    currentLang = resolveLangFromMode(mode);
    try { localStorage.setItem('zr_ui_lang', mode); } catch (_) {}
    try {
      var off = officialLocaleFile(currentLang);
      if (off) localStorage.setItem('agy.locale', off);
    } catch (_) {}
    try {
      if (window.Android && typeof window.Android.setAppLanguage === 'function') {
        window.Android.setAppLanguage(mode);
      }
    } catch (_) {}

    // Update Application ZR copy immediately without stalling Android's native picker dismissal.
    refreshApplicationScreenContent();

    return new Promise(function (resolve) {
      setTimeout(async function () {
        if (seq !== langChangeSeq) {
          resolve();
          return;
        }
        applyDocLangAttrs();
        activeDict = await buildReverseDict(currentLang);
        if (seq !== langChangeSeq) {
          resolve();
          return;
        }
        if (document.body) {
          ensureI18nObserver();
          translateSubtree(document.body);
        }
        refreshApplicationScreenContent();
        resolve();
      }, 90);
    });
  }

  // Android Notification Shim
  function installNotificationShim() {
    if (window.__zrNotificationShimInstalled) return;
    window.__zrNotificationShimInstalled = true;
    if (!window.Android || typeof window.Android.postNotification !== 'function') return;
    var ZrNotification = function (title, options) {
      options = options || {};
      this.title = String(title || '');
      this.body = String(options.body || '');
      this.tag = String(options.tag || '');
      try {
        window.Android.postNotification(this.title, this.body, this.tag);
      } catch (_) {}
    };
    ZrNotification.prototype.close = function () {
      try {
        if (this.tag && window.Android.cancelNotification) window.Android.cancelNotification(this.tag);
      } catch (_) {}
    };
    Object.defineProperty(ZrNotification, 'permission', {
      configurable: true,
      get: function () {
        try {
          return window.Android.notificationsEnabled() ? 'granted' : 'denied';
        } catch (_) {
          return 'granted';
        }
      },
    });
    ZrNotification.requestPermission = function (cb) {
      var perm = ZrNotification.permission;
      if (typeof cb === 'function') cb(perm);
      return Promise.resolve(perm);
    };
    try { window.Notification = ZrNotification; } catch (_) {}
  }

  // Shared styles (layout/positioning only; typography uses official Antigravity Tailwind classes)
  function ensureSettingsStyles() {
    if (document.getElementById('zr-app-settings-css') || !document.head) return;
    var st = document.createElement('style');
    st.id = 'zr-app-settings-css';
    st.textContent = [
      '#zr-application-screen { position: absolute; inset: 0; z-index: 40; display: none; flex-direction: column; overflow: hidden; background: var(--background, #0E1117); color: var(--foreground, #F0F6FC); font-family: inherit; font-size: inherit; line-height: inherit; }',
      ':is(html.dark,[data-theme="dark"]) #zr-application-screen { --muted-foreground: #9BA4B5; }',
      '#zr-application-screen.open { display: flex; }',
      '#zr-app-screen-scroll { flex: 1 1 auto; overflow-y: auto; -webkit-overflow-scrolling: touch; }',
      '.zr-select option { background: var(--background, #0E1117); color: var(--foreground, #F0F6FC); }',
      '.zr-switch { position: relative; display: inline-flex; align-items: center; width: 44px; height: 24px; border-radius: 9999px; border: none; padding: 0; flex-shrink: 0; cursor: pointer; transition: background-color 200ms ease-in-out, opacity 150ms ease; }',
      '.zr-switch::before { content: ""; position: absolute; inset: -10px 0; }',
      '.zr-switch:disabled { opacity: 0.45; cursor: not-allowed; }',
      '.zr-switch-knob { display: inline-block; width: 16px; height: 16px; border-radius: 9999px; background: #FFFFFF; box-shadow: 0 1px 2px rgba(0,0,0,0.28); transition: transform 200ms ease-in-out; pointer-events: none; transform: translateX(4px); }',
      '.zr-switch[aria-checked="true"] .zr-switch-knob { transform: translateX(24px); }',
      '.zr-prog-track { width: 100%; height: 6px; border-radius: 9999px; background: rgba(148,163,184,0.22); overflow: hidden; margin-top: 8px; }',
      '.zr-prog-fill { height: 100%; background: var(--primary, #38BDF8); width: 0%; transition: width 200ms ease; }',
      '#zr-nav-item-app-zr, #zr-sidebar-item-app-zr { cursor: pointer; }',
      '#zr-sidebar-item-app-zr.zr-active { background: var(--sidebar-secondary, rgba(56,189,248,0.16)); }',
      '#zr-application-screen :is(button, select, input, a):focus-visible, #zr-nav-item-app-zr:focus-visible, #zr-sidebar-item-app-zr:focus-visible { outline: 2px solid #0284C7 !important; outline-offset: 2px; }',
      ':is(html.dark,[data-theme="dark"]) #zr-application-screen :is(button, select, input, a):focus-visible, :is(html.dark,[data-theme="dark"]) #zr-nav-item-app-zr:focus-visible, :is(html.dark,[data-theme="dark"]) #zr-sidebar-item-app-zr:focus-visible { outline-color: #38BDF8 !important; }',
      'html[dir="rtl"] .zr-flip-rtl { transform: scaleX(-1); }',
      '.zr-bak-error { color: #B91C1C !important; font-weight: 600; }',
      ':is(html.dark,[data-theme="dark"]) .zr-bak-error { color: #FCA5A5 !important; }',
      '#zr-application-screen :is(button, select, input):disabled { cursor: not-allowed; }',
      '@media (prefers-reduced-motion: reduce) { #zr-application-screen, #zr-application-screen * { transition: none !important; animation: none !important; } }',
    ].join('\n');
    document.head.appendChild(st);
  }

  function el(tag, cls, text) {
    var n = document.createElement(tag);
    if (cls) n.className = cls;
    if (text !== undefined) n.textContent = text;
    return n;
  }

  function makeSwitch(id, checked, onToggle, titleId, descId) {
    var btn = document.createElement('button');
    btn.type = 'button';
    btn.id = id;
    btn.className = 'zr-switch ' + (checked ? 'bg-primary' : 'bg-secondary');
    btn.setAttribute('role', 'switch');
    btn.setAttribute('aria-checked', checked ? 'true' : 'false');
    if (titleId) btn.setAttribute('aria-labelledby', titleId);
    if (descId) btn.setAttribute('aria-describedby', descId);
    btn.appendChild(el('span', 'zr-switch-knob'));
    btn.addEventListener('click', function () {
      if (btn.disabled) return;
      var next = btn.getAttribute('aria-checked') !== 'true';
      syncSwitchState(btn, next);
      onToggle(next);
    });
    return btn;
  }

  function syncSwitchState(btn, checked) {
    if (!btn) return;
    setAttrIfChanged(btn, 'aria-checked', checked ? 'true' : 'false');
    var nextCls = 'zr-switch ' + (checked ? 'bg-primary' : 'bg-secondary');
    if (btn.className !== nextCls) btn.className = nextCls;
  }

  function formatBytes(bytes) {
    var n = Number(bytes || 0);
    if (!isFinite(n) || n <= 0) return '0 B';
    if (n < 1024) return Math.round(n) + ' B';
    if (n < 1024 * 1024) return (n / 1024).toFixed(1) + ' KB';
    if (n < 1024 * 1024 * 1024) return (n / (1024 * 1024)).toFixed(1) + ' MB';
    return (n / (1024 * 1024 * 1024)).toFixed(2) + ' GB';
  }

  // Screen Open/Close State & Navigation Injection
  var appScreenOpen = false;
  var appScreenMode = 'mobile'; // 'mobile' | 'desktop'

  function resolveSettingsSurfaceBg() {
    var dlg = document.querySelector('[role="dialog"], [data-testid="settings-main-scroller"]');
    if (dlg && typeof getComputedStyle === 'function') {
      try {
        var bg = getComputedStyle(dlg).backgroundColor;
        if (bg && bg !== 'rgba(0, 0, 0, 0)' && bg !== 'transparent') return bg;
      } catch (_) {}
    }
    var isDark = document.documentElement.classList.contains('dark');
    return isDark ? '#0B0F17' : '#FFFFFF';
  }

  function makeSvgIcon(pathD, size, cls, flipRtl) {
    var svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
    svg.setAttribute('xmlns', 'http://www.w3.org/2000/svg');
    svg.setAttribute('viewBox', '0 -960 960 960');
    svg.setAttribute('width', String(size || 20));
    svg.setAttribute('height', String(size || 20));
    svg.setAttribute('fill', 'currentColor');
    svg.setAttribute('aria-hidden', 'true');
    if (cls) svg.setAttribute('class', flipRtl ? (cls + ' zr-flip-rtl') : cls);
    else if (flipRtl) svg.setAttribute('class', 'zr-flip-rtl');
    svg.style.cssText = 'flex-shrink:0;display:block;';
    var path = document.createElementNS('http://www.w3.org/2000/svg', 'path');
    path.setAttribute('d', pathD);
    svg.appendChild(path);
    return svg;
  }

  var SVG_CHEVRON_LEFT = 'M560-253.85L333.85-480L560-706.15L602.15-664l-184,184l184,184L560-253.85Z';
  var SVG_CHEVRON_RIGHT = 'M517.85-480l-184-184L376-706.15L602.15-480L376-253.85L333.85-296l184-184Z';
  var SVG_TUNE = 'M440-120v-240h80v80h320v80H520v80h-80Zm-320-80v-80h240v80H120Zm160-160v-80H120v-80h160v-80h80v240h-80Zm160-80v-80h400v80H440Zm160-160v-240h80v80h160v80H680v80h-80Zm-480-80v-80h400v80H120Z';

  function ensureApplicationScreenDom(hostEl, showBackBar) {
    ensureSettingsStyles();
    var scr = document.getElementById('zr-application-screen');
    if (!scr) {
      scr = document.createElement('div');
      scr.id = 'zr-application-screen';
      scr.setAttribute('role', 'dialog');
      scr.setAttribute('aria-modal', 'true');
      scr.setAttribute('aria-labelledby', 'zr-app-screen-title');
      scr.setAttribute('data-no-i18n', '1');

      var topbar = document.createElement('div');
      topbar.id = 'zr-app-screen-topbar';
      topbar.className = 'sticky top-0 z-10 flex items-center border-b border-border bg-background px-1 py-1 shrink-0';

      var backBtn = document.createElement('button');
      backBtn.type = 'button';
      backBtn.id = 'zr-app-screen-back';
      backBtn.setAttribute('data-testid', 'zr-app-screen-back');
      backBtn.className = 'agy-button agy-button-md inline-flex items-center font-medium transition-colors select-none cursor-pointer justify-center bg-transparent text-muted-foreground hover:text-foreground hover:bg-secondary min-h-[44px] h-11 text-base rounded-lg gap-1.5 px-3 border-none';
      var backIcon = makeSvgIcon(SVG_CHEVRON_LEFT, 20, '', true);
      var backLbl = document.createElement('span');
      backLbl.id = 'zr-app-screen-back-lbl';
      backBtn.appendChild(backIcon);
      backBtn.appendChild(backLbl);
      backBtn.addEventListener('click', function (ev) {
        ev.preventDefault();
        ev.stopPropagation();
        closeApplicationScreen();
      });
      topbar.appendChild(backBtn);

      var scroll = document.createElement('div');
      scroll.id = 'zr-app-screen-scroll';
      scroll.className = 'w-full bg-transparent flex-1 overflow-y-auto';
      var inner = document.createElement('div');
      inner.id = 'zr-app-screen-inner';
      inner.className = 'p-4 flex flex-col gap-4 w-full max-w-2xl mx-auto';

      var hdr = document.createElement('div');
      hdr.className = 'flex flex-col gap-2 w-full mb-2 bg-transparent';
      var hdrTextCol = document.createElement('div');
      hdrTextCol.className = 'flex-1 flex flex-col gap-1 min-w-0 bg-transparent';
      var title = document.createElement('h2');
      title.id = 'zr-app-screen-title';
      title.className = 'text-xl m-0 font-medium truncate text-foreground';
      var sub = document.createElement('div');
      sub.id = 'zr-app-screen-subtitle';
      sub.className = 'text-muted-foreground bg-transparent';
      hdrTextCol.appendChild(title);
      hdrTextCol.appendChild(sub);
      hdr.appendChild(hdrTextCol);

      var anchor = document.createElement('div');
      anchor.id = 'zr-application-settings-anchor';
      anchor.className = 'space-y-6 w-full';
      anchor.setAttribute('data-no-i18n', '1');

      inner.appendChild(hdr);
      inner.appendChild(anchor);
      scroll.appendChild(inner);
      scr.appendChild(topbar);
      scr.appendChild(scroll);
    }

    if (hostEl && scr.parentElement !== hostEl) {
      hostEl.appendChild(scr);
    }
    var bg = resolveSettingsSurfaceBg();
    setStylePropIfChanged(scr, 'background', bg);
    var tb = document.getElementById('zr-app-screen-topbar');
    if (tb) {
      setStylePropIfChanged(tb, 'display', showBackBar ? 'flex' : 'none');
      setStylePropIfChanged(tb, 'background', bg);
    }
    var innerEl = document.getElementById('zr-app-screen-inner');
    var titleEl = document.getElementById('zr-app-screen-title');
    if (innerEl && titleEl) {
      if (showBackBar) {
        innerEl.className = 'p-4 flex flex-col gap-4 w-full max-w-2xl mx-auto';
        titleEl.className = 'text-xl m-0 font-medium truncate text-foreground';
      } else {
        innerEl.className = 'p-6 flex flex-col gap-4 w-full max-w-2xl mx-auto';
        titleEl.className = 'text-2xl m-0 font-medium truncate text-foreground';
      }
    }
    return scr;
  }

  var lastFocusedBeforeOpen = null;
  function openApplicationScreen(mode, hostEl) {
    lastFocusedBeforeOpen = document.activeElement || null;
    appScreenMode = mode || 'mobile';
    appScreenOpen = true;
    var scr = ensureApplicationScreenDom(hostEl, appScreenMode === 'mobile');
    if (!scr.classList.contains('open')) scr.classList.add('open');
    var sideBtn = document.getElementById('zr-sidebar-item-app-zr');
    if (sideBtn && !sideBtn.classList.contains('zr-active')) sideBtn.classList.add('zr-active');
    refreshApplicationScreenContent();
    var backBtn = document.getElementById('zr-app-screen-back');
    if (backBtn && backBtn.offsetParent !== null && typeof backBtn.focus === 'function') {
      backBtn.focus();
    }
    try {
      if (window.Android && typeof window.Android.refreshBackupStats === 'function') {
        window.Android.refreshBackupStats(false);
      }
    } catch (_) {}
  }

  function closeApplicationScreen() {
    appScreenOpen = false;
    var scr = document.getElementById('zr-application-screen');
    if (scr && scr.classList.contains('open')) scr.classList.remove('open');
    var sideBtn = document.getElementById('zr-sidebar-item-app-zr');
    if (sideBtn && sideBtn.classList.contains('zr-active')) sideBtn.classList.remove('zr-active');
    if (lastFocusedBeforeOpen && lastFocusedBeforeOpen.isConnected && typeof lastFocusedBeforeOpen.focus === 'function') {
      lastFocusedBeforeOpen.focus();
      lastFocusedBeforeOpen = null;
    }
  }

  function ensureNavHooks() {
    ensureSettingsStyles();

    // 1. Mobile Portrait Settings List (Dzd): sibling right above General / App
    var mobGen = document.querySelector('[data-testid="settings-nav-item-App"], [data-testid="settings-nav-item-General"]');
    if (mobGen && mobGen.parentElement) {
      var mobItem = document.getElementById('zr-nav-item-app-zr');
      if (!mobItem) {
        mobItem = document.createElement('button');
        mobItem.type = 'button';
        mobItem.id = 'zr-nav-item-app-zr';
        mobItem.setAttribute('data-testid', 'settings-nav-item-ApplicationZR');
        mobItem.setAttribute('data-no-i18n', '1');
        mobItem.className = 'flex items-center gap-1.5 group mx-1 px-3 py-2.5 rounded-lg cursor-pointer border-none bg-transparent text-left transition-colors hover:bg-sidebar-muted';

        var lbl = document.createElement('span');
        lbl.id = 'zr-nav-item-app-zr-lbl';
        lbl.className = 'flex-1 truncate text-foreground select-none';
        lbl.textContent = tCopy('appZrNav');

        var chev = makeSvgIcon(SVG_CHEVRON_RIGHT, 20, 'text-muted-foreground');

        mobItem.appendChild(lbl);
        mobItem.appendChild(chev);
        mobItem.addEventListener('click', function (ev) {
          ev.preventDefault();
          ev.stopPropagation();
          var host =
            mobGen.closest('.relative.h-full.w-full') ||
            mobGen.closest('[role="dialog"]') ||
            document.body;
          openApplicationScreen('mobile', host);
        });
      }
      if (mobItem.parentElement !== mobGen.parentElement) {
        mobGen.parentElement.insertBefore(mobItem, mobGen);
      }
      setTextIfChanged(document.getElementById('zr-nav-item-app-zr-lbl'), tCopy('appZrNav'));
    }

    // 2. Tablet / Desktop Settings Sidebar ([data-testid="settings-sidebar"])
    var sidebar = document.querySelector('[data-testid="settings-sidebar"]');
    if (sidebar) {
      var sideBtn = document.getElementById('zr-sidebar-item-app-zr');
      if (!sideBtn) {
        // Find General button in sidebar to match spacing/structure
        var genSide = null;
        var firstOtherBtn = null;
        var allBtns = sidebar.querySelectorAll('button');
        for (var i = 0; i < allBtns.length; i++) {
          var bt = allBtns[i];
          if (bt.id === 'zr-sidebar-item-app-zr') continue;
          if (!firstOtherBtn) firstOtherBtn = bt;
          var txt = (bt.textContent || '').trim();
          if (txt.indexOf('General') >= 0 || txt.indexOf('Umum') >= 0) {
            genSide = bt;
            break;
          }
        }
        if (!genSide) genSide = firstOtherBtn;
        if (genSide && genSide.parentElement) {
          sideBtn = document.createElement('button');
          sideBtn.type = 'button';
          sideBtn.id = 'zr-sidebar-item-app-zr';
          sideBtn.setAttribute('data-testid', 'settings-nav-item-ApplicationZR');
          sideBtn.setAttribute('data-no-i18n', '1');
          sideBtn.className = 'flex items-center gap-2 group mx-2 px-2 py-2.5 min-h-[44px] rounded-lg cursor-pointer border-none bg-transparent text-left transition-all hover:bg-sidebar-muted';

          var ic = makeSvgIcon(SVG_TUNE, 18, 'text-muted-foreground');

          var sLbl = document.createElement('span');
          sLbl.id = 'zr-sidebar-item-app-zr-lbl';
          sLbl.className = 'flex-1 truncate text-foreground select-none text-sm';
          sLbl.textContent = tCopy('appZrNav');

          sideBtn.appendChild(ic);
          sideBtn.appendChild(sLbl);
          sideBtn.addEventListener('click', function (ev) {
            ev.preventDefault();
            ev.stopPropagation();
            var scroller = document.querySelector('[data-testid="settings-main-scroller"]');
            var rightHost = (scroller && scroller.parentElement) || sidebar.closest('[role="dialog"]') || document.body;
            openApplicationScreen('desktop', rightHost);
          });
          genSide.parentElement.insertBefore(sideBtn, genSide);

          if (!sidebar.__zrClickBound) {
            sidebar.__zrClickBound = true;
            sidebar.addEventListener('click', function (ev) {
              var b = ev.target && ev.target.closest ? ev.target.closest('button') : null;
              if (b && b.id !== 'zr-sidebar-item-app-zr') {
                closeApplicationScreen();
              }
            }, true);
          }
        }
      }
      var sLblEl = document.getElementById('zr-sidebar-item-app-zr-lbl');
      if (sLblEl) setTextIfChanged(sLblEl, tCopy('appZrNav'));
    }

    // If user closed the Settings modal while Application ZR overlay was open, clean up overlay state.
    if (appScreenOpen) {
      var activeScr = document.getElementById('zr-application-screen');
      if (!activeScr || !activeScr.isConnected) {
        appScreenOpen = false;
      }
    }
  }

  // Render Application ZR sections inside #zr-application-settings-anchor.
  var BTN_SECONDARY = 'agy-button agy-button-sm inline-flex items-center font-medium transition-colors select-none cursor-pointer justify-center disabled:opacity-50 disabled:cursor-not-allowed bg-secondary text-secondary-foreground hover:text-foreground border-none min-h-[44px] h-11 text-base rounded-md gap-1.5 px-3.5 shrink-0 whitespace-nowrap';
  var BTN_PRIMARY = 'agy-button agy-button-sm inline-flex items-center font-medium transition-colors select-none cursor-pointer justify-center disabled:opacity-50 disabled:cursor-not-allowed bg-primary text-primary-foreground hover:opacity-90 shadow-sm border-none min-h-[44px] h-11 text-base rounded-md gap-1.5 px-3.5 shrink-0 whitespace-nowrap';
  var BTN_DANGER = 'agy-button agy-button-sm inline-flex items-center font-medium transition-colors select-none cursor-pointer justify-center disabled:opacity-50 disabled:cursor-not-allowed bg-red-500 hover:bg-red-600 text-white border-none min-h-[44px] h-11 text-base rounded-md gap-1.5 px-3.5 shrink-0 whitespace-nowrap';
  var ROW_BADGE = 'text-[11px] font-semibold leading-none bg-secondary text-secondary-foreground px-2 py-0.5 rounded-md select-none border border-border shrink-0';
  var SELECT_CLS = 'zr-select px-3 py-2 min-h-[44px] rounded-lg text-sm font-medium bg-secondary text-secondary-foreground border border-border cursor-pointer disabled:cursor-not-allowed shrink-0';

  function makeSectionShell(secId, h3Id) {
    var sec = el('div', 'space-y-2');
    sec.id = secId;
    var hdrWrap = el('div', 'flex flex-col gap-1');
    var hdrRow = el('div', 'flex items-center justify-between');
    var h3El = el('h3', 'm-0 font-medium');
    h3El.id = h3Id;
    hdrRow.appendChild(h3El);
    hdrWrap.appendChild(hdrRow);
    var card = el('div', 'agy-card bg-transparent rounded-xl border border-border overflow-hidden divide-y divide-border');
    sec.appendChild(hdrWrap);
    sec.appendChild(card);
    return { sec: sec, h3El: h3El, card: card };
  }

  function makeRowShell(titleId, descId, badgeId) {
    var row = el('div', 'py-2 px-3 w-full bg-transparent flex justify-between gap-4 items-center');
    var left = el('div', 'min-w-0 flex-1 flex flex-col gap-0.5');
    var tLine = el('div', 'flex min-w-0 items-center gap-1.5 flex-wrap');
    var titleEl = el('span', 'min-w-0');
    titleEl.id = titleId;
    tLine.appendChild(titleEl);
    if (badgeId) {
      var badgeEl = el('span', ROW_BADGE);
      badgeEl.id = badgeId;
      tLine.appendChild(badgeEl);
    }
    var descEl = el('span', 'text-sm text-muted-foreground whitespace-pre-wrap');
    descEl.id = descId;
    left.appendChild(tLine);
    left.appendChild(descEl);
    row.appendChild(left);
    return row;
  }

  function renderLanguageSection(anchor) {
    var sec = document.getElementById('zr-settings-language-section');
    var selectEl;
    if (!sec) {
      var sh = makeSectionShell('zr-settings-language-section', 'zr-lang-h3');
      var row = makeRowShell('zr-lang-title', 'zr-lang-desc', 'zr-lang-badge');

      selectEl = el('select', SELECT_CLS);
      selectEl.id = 'zr-lang-select';
      selectEl.setAttribute('aria-labelledby', 'zr-lang-title');
      selectEl.setAttribute('data-testid', 'zr-lang-select');
      var labels = {
        auto: tCopy('autoLabel'),
        en: 'English',
        id: 'Bahasa Indonesia',
        es: 'Español',
        ru: 'Русский',
        ar: 'العربية',
        'zh-cn': '简体中文',
        'zh-tw': '繁體中文',
      };
      LANG_OPTIONS.forEach(function (optDef) {
        var opt = document.createElement('option');
        opt.value = optDef.value;
        opt.id = 'zr-lang-opt-' + optDef.value;
        opt.textContent = labels[optDef.value];
        selectEl.appendChild(opt);
      });
      selectEl.addEventListener('change', function () {
        applyLanguageAsync(selectEl.value);
      });

      row.appendChild(selectEl);
      sh.card.appendChild(row);
      anchor.appendChild(sh.sec);
    }

    setTextIfChanged(document.getElementById('zr-lang-h3'), tCopy('langSection'));
    setTextIfChanged(document.getElementById('zr-lang-title'), tCopy('langTitle'));
    setTextIfChanged(document.getElementById('zr-lang-desc'), tCopy('langDesc'));
    setTextIfChanged(
      document.getElementById('zr-lang-badge'),
      currentMode === 'auto' ? ('AUTO · ' + currentLang.toUpperCase()) : currentLang.toUpperCase()
    );
    setTextIfChanged(document.getElementById('zr-lang-opt-auto'), tCopy('autoLabel'));
    selectEl = document.getElementById('zr-lang-select');
    if (selectEl && selectEl.value !== currentMode) selectEl.value = currentMode;
  }

  function renderUpdatesSection(anchor) {
    var sec = document.getElementById('zr-settings-updates-section');
    if (!sec) {
      var sh = makeSectionShell('zr-settings-updates-section', 'zr-upd-h3');
      var row = makeRowShell('zr-upd-title', 'zr-upd-desc', 'zr-upd-badge');

      var btn = el('button', BTN_SECONDARY);
      btn.type = 'button';
      btn.id = 'zr-upd-btn';
      btn.setAttribute('data-testid', 'zr-check-updates-btn');
      btn.addEventListener('click', function () {
        var st = window.__zrUpdater ? window.__zrUpdater.getState() : { type: 'idle' };
        if (st && st.type === 'ready' && window.__zrUpdater) window.__zrUpdater.apply();
        else if (window.__zrUpdater) window.__zrUpdater.check(true);
      });

      row.appendChild(btn);
      sh.card.appendChild(row);
      anchor.appendChild(sh.sec);
    }

    var state = (window.__zrUpdater && window.__zrUpdater.getState()) || { type: 'idle' };
    var ver = (window.__zrUpdater && window.__zrUpdater.getInstalledVersion()) || '2.42.0';
    var descEl = document.getElementById('zr-upd-desc');
    var btnEl = document.getElementById('zr-upd-btn');

    setTextIfChanged(document.getElementById('zr-upd-h3'), tCopy('updSection'));
    setTextIfChanged(document.getElementById('zr-upd-title'), tCopy('updRowTitle'));
    setTextIfChanged(document.getElementById('zr-upd-badge'), 'v' + String(ver).replace(/^v/, ''));

    if (btnEl) {
      var nextCls = BTN_SECONDARY;
      var nextDis = false;
      var nextBtnTxt = tCopy('updCheck');
      var nextDesc = tCopy('updEnabled');
      if (state.type === 'ready') {
        var rVer = (state.update && state.update.version) || state.version || '';
        nextDesc = tCopy('updReady') + rVer;
        nextBtnTxt = tCopy('updRestart');
        nextCls = BTN_PRIMARY;
      } else if (state.type === 'checking' || state.type === 'checking for updates') {
        nextDesc = tCopy('updChecking');
        nextBtnTxt = tCopy('updChecking');
        nextDis = true;
      } else if (state.type === 'downloading' || state.type === 'available for download') {
        nextDesc = tCopy('updDownloading');
        nextBtnTxt = tCopy('updDownloading');
        nextDis = true;
      }
      setTextIfChanged(descEl, nextDesc);
      setTextIfChanged(btnEl, nextBtnTxt);
      if (btnEl.className !== nextCls) btnEl.className = nextCls;
      if (btnEl.disabled !== nextDis) btnEl.disabled = nextDis;
    }
  }

  var lastBackupState = {
    busy: false, phase: 'idle', progressPercent: 0, statusText: '', error: '', lastName: '', lastFolder: '',
    optConv: true, optSkills: true, optProj: true,
    totalBytes: 0, totalFiles: 0, convBytes: 0, skillsBytes: 0, projBytes: 0, statsReady: false,
  };

  function readBackupState() {
    try {
      if (window.Android && typeof window.Android.getBackupStateJson === 'function') {
        var parsed = JSON.parse(window.Android.getBackupStateJson() || '{}');
        if (parsed && typeof parsed === 'object') lastBackupState = Object.assign({}, lastBackupState, parsed);
      }
    } catch (_) {}
    return lastBackupState;
  }

  window.__zrOnBackupStateChanged = function (rawJson) {
    try {
      var parsed = typeof rawJson === 'string' ? JSON.parse(rawJson) : rawJson;
      if (parsed && typeof parsed === 'object') {
        lastBackupState = Object.assign({}, lastBackupState, parsed);
        var anchor = document.getElementById('zr-application-settings-anchor');
        if (anchor && appScreenOpen) renderBackupSection(anchor);
      }
    } catch (_) {}
  };

  function syncBackupCheckboxesToNative() {
    var c = document.getElementById('zr-bak-chk-conv');
    var s = document.getElementById('zr-bak-chk-skills');
    var p = document.getElementById('zr-bak-chk-proj');
    try {
      if (window.Android && typeof window.Android.setBackupOptions === 'function') {
        window.Android.setBackupOptions(c ? c.checked : true, s ? s.checked : true, p ? p.checked : true);
      }
    } catch (_) {}
  }

  function renderBackupSection(anchor) {
    if (!anchor) return;
    var st = readBackupState();
    var sec = document.getElementById('zr-settings-backup-section');
    if (!sec) {
      var sh = makeSectionShell('zr-settings-backup-section', 'zr-bak-h3');
      var body = el('div', 'py-2 px-3 w-full bg-transparent flex flex-col gap-2');

      var headLine = el('div', 'flex min-w-0 items-center gap-1.5 flex-wrap');
      var rowTitle = el('span', 'min-w-0');
      rowTitle.id = 'zr-bak-title';
      var badge = el('span', ROW_BADGE);
      badge.id = 'zr-bak-badge';
      headLine.appendChild(rowTitle);
      headLine.appendChild(badge);

      var summary = el('span', 'text-sm text-muted-foreground whitespace-pre-wrap');
      summary.id = 'zr-bak-summary';

      var btnBar = el('div', 'flex flex-wrap gap-2 pt-0.5');
      var expBtn = el('button', BTN_SECONDARY);
      expBtn.type = 'button';
      expBtn.id = 'zr-bak-export-btn';
      expBtn.setAttribute('data-testid', 'zr-export-backup-btn');
      expBtn.addEventListener('click', function () {
        var c = document.getElementById('zr-bak-chk-conv');
        var s = document.getElementById('zr-bak-chk-skills');
        var p = document.getElementById('zr-bak-chk-proj');
        try {
          if (window.Android && typeof window.Android.exportBackup === 'function') {
            window.Android.exportBackup(c ? c.checked : true, s ? s.checked : true, p ? p.checked : true);
          }
        } catch (_) {}
      });
      var resBtn = el('button', BTN_SECONDARY);
      resBtn.type = 'button';
      resBtn.id = 'zr-bak-restore-btn';
      resBtn.setAttribute('data-testid', 'zr-restore-backup-btn');
      resBtn.addEventListener('click', function () {
        try {
          if (window.Android && typeof window.Android.restoreBackup === 'function') window.Android.restoreBackup();
          else if (window.Android && typeof window.Android.requestRestoreBackup === 'function') window.Android.requestRestoreBackup();
        } catch (_) {}
      });
      btnBar.appendChild(expBtn);
      btnBar.appendChild(resBtn);

      var progWrap = document.createElement('div');
      progWrap.id = 'zr-bak-prog-wrap';
      progWrap.style.display = 'none';
      var progTrack = el('div', 'zr-prog-track');
      var progFill = el('div', 'zr-prog-fill');
      progFill.id = 'zr-bak-prog-fill';
      progTrack.appendChild(progFill);
      var progMsg = el('div', 'text-sm text-muted-foreground mt-1');
      progMsg.id = 'zr-bak-prog-msg';
      progWrap.appendChild(progTrack);
      progWrap.appendChild(progMsg);

      var checksWrap = el('div', 'flex flex-col gap-1.5 pt-1');
      [
        { id: 'zr-bak-chk-conv', lblId: 'zr-bak-lbl-conv' },
        { id: 'zr-bak-chk-skills', lblId: 'zr-bak-lbl-skills' },
        { id: 'zr-bak-chk-proj', lblId: 'zr-bak-lbl-proj' },
      ].forEach(function (cfg) {
        var lbl = el('label', 'flex items-center gap-2.5 min-h-[44px] text-sm text-foreground cursor-pointer select-none');
        var inp = document.createElement('input');
        inp.type = 'checkbox';
        inp.id = cfg.id;
        inp.style.cssText = 'width:16px;height:16px;accent-color:var(--primary,#38BDF8);margin:0;cursor:pointer;';
        inp.addEventListener('change', syncBackupCheckboxesToNative);
        var sp = document.createElement('span');
        sp.id = cfg.lblId;
        lbl.appendChild(inp);
        lbl.appendChild(sp);
        checksWrap.appendChild(lbl);
      });

      var locNote = el('span', 'text-sm text-muted-foreground whitespace-pre-wrap');
      locNote.id = 'zr-bak-location';

      var secNote = el('span', 'text-sm text-muted-foreground whitespace-pre-wrap pt-0.5');
      secNote.id = 'zr-bak-security';

      body.appendChild(headLine);
      body.appendChild(summary);
      body.appendChild(btnBar);
      body.appendChild(locNote);
      body.appendChild(progWrap);
      body.appendChild(checksWrap);
      body.appendChild(secNote);
      sh.card.appendChild(body);
      anchor.appendChild(sh.sec);
    }

    setTextIfChanged(document.getElementById('zr-bak-h3'), tCopy('bakSection'));
    setTextIfChanged(document.getElementById('zr-bak-title'), tCopy('bakRowTitle'));
    setTextIfChanged(
      document.getElementById('zr-bak-badge'),
      st.statsReady ? ('.zip · ' + formatBytes(st.totalBytes)) : '.zip'
    );
    setTextIfChanged(
      document.getElementById('zr-bak-summary'),
      st.statsReady
        ? tCopy('bakSummary').replace('{size}', formatBytes(st.totalBytes)).replace('{files}', String(st.totalFiles || 0))
        : tCopy('bakScanning')
    );

    var expEl = document.getElementById('zr-bak-export-btn');
    var resEl = document.getElementById('zr-bak-restore-btn');
    var expDisabled = !!st.busy || (!st.optConv && !st.optSkills && !st.optProj);
    if (expEl) {
      if (expEl.disabled !== expDisabled) expEl.disabled = expDisabled;
      setTextIfChanged(expEl, st.busy ? tCopy('bakExporting') : tCopy('bakExport'));
    }
    if (resEl) {
      if (resEl.disabled !== !!st.busy) resEl.disabled = !!st.busy;
      setTextIfChanged(resEl, tCopy('bakRestore'));
    }

    var pw = document.getElementById('zr-bak-prog-wrap');
    var pf = document.getElementById('zr-bak-prog-fill');
    var pm = document.getElementById('zr-bak-prog-msg');
    if (pw && pf && pm) {
      if (st.busy || st.phase === 'done' || st.error) {
        setStylePropIfChanged(pw, 'display', 'block');
        setStylePropIfChanged(pf, 'width', Math.max(0, Math.min(100, Number(st.progressPercent || 0))) + '%');
        if (st.error) {
          pm.setAttribute('role', 'alert');
          if (!pm.classList.contains('zr-bak-error')) pm.classList.add('zr-bak-error');
          setTextIfChanged(pm, 'Error: ' + String(st.error));
        } else {
          pm.removeAttribute('role');
          if (pm.classList.contains('zr-bak-error')) pm.classList.remove('zr-bak-error');
          setTextIfChanged(pm, String(st.statusText || ''));
        }
      } else {
        setStylePropIfChanged(pw, 'display', 'none');
      }
    }

    var chkConv = document.getElementById('zr-bak-chk-conv');
    var chkSkills = document.getElementById('zr-bak-chk-skills');
    var chkProj = document.getElementById('zr-bak-chk-proj');
    if (chkConv && chkConv.checked !== !!st.optConv) chkConv.checked = !!st.optConv;
    if (chkSkills && chkSkills.checked !== !!st.optSkills) chkSkills.checked = !!st.optSkills;
    if (chkProj && chkProj.checked !== !!st.optProj) chkProj.checked = !!st.optProj;

    setTextIfChanged(document.getElementById('zr-bak-lbl-conv'), tCopy('bakConv') + (st.statsReady ? ' (' + formatBytes(st.convBytes) + ')' : ''));
    setTextIfChanged(document.getElementById('zr-bak-lbl-skills'), tCopy('bakSkills') + (st.statsReady ? ' (' + formatBytes(st.skillsBytes) + ')' : ''));
    setTextIfChanged(document.getElementById('zr-bak-lbl-proj'), tCopy('bakProj') + (st.statsReady ? ' (' + formatBytes(st.projBytes) + ')' : ''));
    var locText = tCopy('bakLocation');
    if (st.lastName) {
      locText += '\n' + tCopy('bakLastSaved')
        .replace('{name}', String(st.lastName))
        .replace('{folder}', String(st.lastFolder || 'Download'));
    }
    setTextIfChanged(document.getElementById('zr-bak-location'), locText);
    setTextIfChanged(document.getElementById('zr-bak-security'), tCopy('bakSecurity'));
  }

  function renderToolbarSection(anchor) {
    var sec = document.getElementById('zr-settings-toolbar-section');
    if (!sec) {
      var sh = makeSectionShell('zr-settings-toolbar-section', 'zr-bar-h3');

      var row1 = makeRowShell('zr-bar-perm-title', 'zr-bar-perm-desc');
      var sw1 = makeSwitch('zr-bar-perm-switch', readLsBool(TOOLBAR_KEYS.hidePermissions), function (val) {
        writeLsBool(TOOLBAR_KEYS.hidePermissions, val);
        applyToolbarAttrs();
      }, 'zr-bar-perm-title', 'zr-bar-perm-desc');
      sw1.setAttribute('data-testid', 'zr-hide-permissions-switch');
      row1.appendChild(sw1);

      var row2 = makeRowShell('zr-bar-voice-title', 'zr-bar-voice-desc');
      var sw2 = makeSwitch('zr-bar-voice-switch', readLsBool(TOOLBAR_KEYS.hideVoice), function (val) {
        writeLsBool(TOOLBAR_KEYS.hideVoice, val);
        applyToolbarAttrs();
      }, 'zr-bar-voice-title', 'zr-bar-voice-desc');
      sw2.setAttribute('data-testid', 'zr-hide-voice-switch');
      row2.appendChild(sw2);

      sh.card.appendChild(row1);
      sh.card.appendChild(row2);
      anchor.appendChild(sh.sec);
    }

    setTextIfChanged(document.getElementById('zr-bar-h3'), tCopy('barSection'));
    setTextIfChanged(document.getElementById('zr-bar-perm-title'), tCopy('barPermTitle'));
    setTextIfChanged(document.getElementById('zr-bar-perm-desc'), tCopy('barPermDesc'));
    setTextIfChanged(document.getElementById('zr-bar-voice-title'), tCopy('barVoiceTitle'));
    setTextIfChanged(document.getElementById('zr-bar-voice-desc'), tCopy('barVoiceDesc'));
    syncSwitchState(document.getElementById('zr-bar-perm-switch'), readLsBool(TOOLBAR_KEYS.hidePermissions));
    syncSwitchState(document.getElementById('zr-bar-voice-switch'), readLsBool(TOOLBAR_KEYS.hideVoice));
  }

  function readPowerState() {
    try {
      if (window.Android && typeof window.Android.getPowerSettingsJson === 'function') {
        var o = JSON.parse(window.Android.getPowerSettingsJson() || '{}');
        if (o && typeof o === 'object') {
          return {
            keepAwakeAlways: !!o.keepAwakeAlways,
            stopOnSwipe: !!o.stopOnSwipe,
            idleTimeoutMinutes: typeof o.idleTimeoutMinutes === 'number' ? o.idleTimeoutMinutes : 10,
          };
        }
      }
    } catch (_) {}
    return { keepAwakeAlways: false, stopOnSwipe: false, idleTimeoutMinutes: 10 };
  }

  function writePowerState(next) {
    try {
      if (window.Android && typeof window.Android.setPowerSettings === 'function') {
        window.Android.setPowerSettings(!!next.keepAwakeAlways, !!next.stopOnSwipe, Number(next.idleTimeoutMinutes) || 0);
      }
    } catch (_) {}
  }

  function renderPowerSection(anchor) {
    var pwr = readPowerState();
    var sec = document.getElementById('zr-settings-power-section');
    if (!sec) {
      var sh = makeSectionShell('zr-settings-power-section', 'zr-pwr-h3');

      var row1 = makeRowShell('zr-pwr-idle-title', 'zr-pwr-idle-desc');
      var sel = el('select', SELECT_CLS);
      sel.id = 'zr-pwr-idle-select';
      sel.setAttribute('aria-labelledby', 'zr-pwr-idle-title');
      sel.setAttribute('data-testid', 'zr-idle-timeout-select');
      [0, 5, 10, 15, 30, 60].forEach(function (m) {
        var o = document.createElement('option');
        o.value = String(m);
        o.id = 'zr-pwr-idle-opt-' + m;
        sel.appendChild(o);
      });
      sel.addEventListener('change', function () {
        var cur = readPowerState();
        cur.idleTimeoutMinutes = parseInt(sel.value, 10) || 0;
        writePowerState(cur);
      });
      row1.appendChild(sel);

      var row2 = makeRowShell('zr-pwr-swipe-title', 'zr-pwr-swipe-desc');
      var swSwipe = makeSwitch('zr-pwr-swipe-switch', pwr.stopOnSwipe, function (val) {
        var cur = readPowerState();
        cur.stopOnSwipe = val;
        writePowerState(cur);
      }, 'zr-pwr-swipe-title', 'zr-pwr-swipe-desc');
      swSwipe.setAttribute('data-testid', 'zr-stop-on-swipe-switch');
      row2.appendChild(swSwipe);

      var row3 = makeRowShell('zr-pwr-wake-title', 'zr-pwr-wake-desc');
      var swWake = makeSwitch('zr-pwr-wake-switch', pwr.keepAwakeAlways, function (val) {
        var cur = readPowerState();
        cur.keepAwakeAlways = val;
        writePowerState(cur);
      }, 'zr-pwr-wake-title', 'zr-pwr-wake-desc');
      swWake.setAttribute('data-testid', 'zr-wake-lock-switch');
      row3.appendChild(swWake);

      var row4 = makeRowShell('zr-pwr-ctrl-title', 'zr-pwr-ctrl-desc');
      var stopBtn = el('button', BTN_DANGER);
      stopBtn.type = 'button';
      stopBtn.id = 'zr-pwr-stop-btn';
      stopBtn.setAttribute('data-testid', 'zr-stop-exit-btn');
      stopBtn.addEventListener('click', function () {
        try {
          if (window.Android && typeof window.Android.stopCoreAndExit === 'function') {
            window.Android.stopCoreAndExit();
          }
        } catch (_) {}
      });
      row4.appendChild(stopBtn);

      sh.card.appendChild(row1);
      sh.card.appendChild(row2);
      sh.card.appendChild(row3);
      sh.card.appendChild(row4);
      anchor.appendChild(sh.sec);
    }

    setTextIfChanged(document.getElementById('zr-pwr-h3'), tCopy('pwrSection'));
    setTextIfChanged(document.getElementById('zr-pwr-idle-title'), tCopy('pwrIdleTitle'));
    setTextIfChanged(document.getElementById('zr-pwr-idle-desc'), tCopy('pwrIdleDesc'));
    setTextIfChanged(document.getElementById('zr-pwr-idle-opt-0'), tCopy('idle0'));
    setTextIfChanged(document.getElementById('zr-pwr-idle-opt-5'), tCopy('idle5'));
    setTextIfChanged(document.getElementById('zr-pwr-idle-opt-10'), tCopy('idle10'));
    setTextIfChanged(document.getElementById('zr-pwr-idle-opt-15'), tCopy('idle15'));
    setTextIfChanged(document.getElementById('zr-pwr-idle-opt-30'), tCopy('idle30'));
    setTextIfChanged(document.getElementById('zr-pwr-idle-opt-60'), tCopy('idle60'));
    var selEl = document.getElementById('zr-pwr-idle-select');
    if (selEl && selEl.value !== String(pwr.idleTimeoutMinutes)) selEl.value = String(pwr.idleTimeoutMinutes);

    setTextIfChanged(document.getElementById('zr-pwr-swipe-title'), tCopy('pwrSwipeTitle'));
    setTextIfChanged(document.getElementById('zr-pwr-swipe-desc'), tCopy('pwrSwipeDesc'));
    syncSwitchState(document.getElementById('zr-pwr-swipe-switch'), pwr.stopOnSwipe);

    setTextIfChanged(document.getElementById('zr-pwr-wake-title'), tCopy('pwrWakeTitle'));
    setTextIfChanged(document.getElementById('zr-pwr-wake-desc'), tCopy('pwrWakeDesc'));
    syncSwitchState(document.getElementById('zr-pwr-wake-switch'), pwr.keepAwakeAlways);

    setTextIfChanged(document.getElementById('zr-pwr-ctrl-title'), tCopy('pwrCtrlTitle'));
    setTextIfChanged(document.getElementById('zr-pwr-ctrl-desc'), tCopy('pwrCtrlDesc'));
    setTextIfChanged(document.getElementById('zr-pwr-stop-btn'), tCopy('pwrStopExit'));
  }

  function readRobotState() {
    try {
      if (window.Android && typeof window.Android.getZrRobotState === 'function') {
        var raw = window.Android.getZrRobotState();
        if (raw) return JSON.parse(raw);
      }
    } catch (_) {}
    return { installed: false, pluginEnabled: false, robotEnabled: false, phase: 'idle' };
  }

  function writeRobotEnabled(val) {
    try {
      if (window.Android && typeof window.Android.setZrRobotEnabled === 'function') {
        window.Android.setZrRobotEnabled(!!val);
      }
    } catch (_) {}
    try {
      window.dispatchEvent(new CustomEvent('zr-robot-toggle', { detail: { enabled: !!val } }));
    } catch (_) {}
  }

  function readBandState() {
    try {
      if (window.Android && typeof window.Android.getPonytailBandState === 'function') {
        var raw = window.Android.getPonytailBandState();
        if (raw) return JSON.parse(raw);
      }
    } catch (_) {}
    return { installed: false, enabled: false, bandVisible: false, mode: 'full' };
  }

  function writeBandVisible(val) {
    try {
      if (window.Android && typeof window.Android.setPonytailBandOverride === 'function') {
        var cur = readBandState();
        window.Android.setPonytailBandOverride((cur && cur.mode) ? cur.mode : 'full', !!val);
      }
    } catch (_) {}
    try {
      window.dispatchEvent(new CustomEvent('zr-band-toggle', { detail: { visible: !!val } }));
    } catch (_) {}
  }

  function renderRobotSection(anchor) {
    var st = readRobotState();
    var bst = readBandState();
    var bandReady = !!(bst.installed && bst.enabled);
    var sec = document.getElementById('zr-settings-robot-section');
    if (!sec) {
      var sh = makeSectionShell('zr-settings-robot-section', 'zr-robot-h3');
      var row = makeRowShell('zr-robot-title', 'zr-robot-desc');
      var sw = makeSwitch('zr-robot-switch', !!st.robotEnabled, function (val) {
        writeRobotEnabled(val);
        renderRobotSection(anchor);
      }, 'zr-robot-title', 'zr-robot-desc');
      sw.setAttribute('data-testid', 'zr-robot-switch');
      row.appendChild(sw);
      sh.card.appendChild(row);

      var bandRow = makeRowShell('zr-band-title', 'zr-band-desc');
      var bandSw = makeSwitch('zr-band-switch', !!(bandReady && bst.bandVisible), function (val) {
        writeBandVisible(val);
        renderRobotSection(anchor);
      }, 'zr-band-title', 'zr-band-desc');
      bandSw.setAttribute('data-testid', 'zr-band-switch');
      bandRow.appendChild(bandSw);
      sh.card.appendChild(bandRow);

      anchor.appendChild(sh.sec);
    }
    setTextIfChanged(document.getElementById('zr-robot-h3'), tCopy('robotSection'));
    setTextIfChanged(document.getElementById('zr-robot-title'), tCopy('robotTitle'));
    var desc = st.installed && st.pluginEnabled
      ? tCopy('robotDesc')
      : (tCopy('robotDesc') + ' ' + tCopy('robotNeedPlugin'));
    setTextIfChanged(document.getElementById('zr-robot-desc'), desc);
    syncSwitchState(document.getElementById('zr-robot-switch'), !!st.robotEnabled);

    setTextIfChanged(document.getElementById('zr-band-title'), tCopy('bandTitle'));
    var bDesc = bandReady
      ? tCopy('bandDesc')
      : (tCopy('bandDesc') + ' ' + tCopy('bandNeedPlugin'));
    setTextIfChanged(document.getElementById('zr-band-desc'), bDesc);
    var bandSwEl = document.getElementById('zr-band-switch');
    if (bandSwEl) bandSwEl.disabled = !bandReady;
    syncSwitchState(bandSwEl, !!(bandReady && bst.bandVisible));
  }

  function readZragyState() {
    try {
      if (window.Android && typeof window.Android.getZragyState === 'function') {
        var raw = window.Android.getZragyState();
        if (raw) return JSON.parse(raw);
      }
    } catch (_) {}
    return { installed: false, pluginEnabled: false, defaultRelay: false, activeAccountId: '', accounts: [] };
  }

  function renderZragySection(anchor) {
    var st = readZragyState();
    var existing = document.getElementById('zr-settings-zragy-section');
    // Strictly modular: hide completely when zragy plugin is not installed or disabled.
    if (!(st.installed && st.pluginEnabled)) {
      if (existing && existing.parentNode) existing.parentNode.removeChild(existing);
      return;
    }
    var sec = existing;
    var card;
    if (!sec) {
      var sh = makeSectionShell('zr-settings-zragy-section', 'zr-zragy-h3');
      sec = sh.sec;
      card = sh.card;
      card.id = 'zr-zragy-card';
      if (anchor.firstChild) anchor.insertBefore(sec, anchor.firstChild);
      else anchor.appendChild(sec);
    } else {
      card = document.getElementById('zr-zragy-card');
    }
    setTextIfChanged(document.getElementById('zr-zragy-h3'), tCopy('zragySection'));
    if (!card) return;
    while (card.firstChild) card.removeChild(card.firstChild);

    var accounts = Array.isArray(st.accounts) ? st.accounts : [];
    var header = document.createElement('div');
    header.style.cssText = 'padding:12px 14px;border-bottom:1px solid rgba(148,163,184,0.16);display:flex;justify-content:space-between;align-items:center;';
    var hTitle = document.createElement('span');
    hTitle.style.cssText = 'font-size:13px;font-weight:600;';
    hTitle.textContent = tCopy('zragyConnected').replace('{count}', String(accounts.length));
    var hSub = document.createElement('span');
    hSub.style.cssText = 'font-size:11px;opacity:0.7;';
    hSub.textContent = tCopy('zragyQuotaNote');
    header.appendChild(hTitle);
    header.appendChild(hSub);
    card.appendChild(header);

    if (accounts.length === 0) {
      var empty = document.createElement('div');
      empty.style.cssText = 'padding:12px 14px;font-size:12px;opacity:0.75;border-bottom:1px solid rgba(148,163,184,0.12);';
      empty.textContent = tCopy('zragyEmpty');
      card.appendChild(empty);
    } else {
      accounts.forEach(function (acc) {
        var isActive = acc.status === 'active';
        var isCooldown = acc.status === 'cooldown_429';
        var row = document.createElement('div');
        row.style.cssText = 'padding:10px 14px;display:flex;align-items:center;justify-content:space-between;gap:8px;border-bottom:1px solid rgba(148,163,184,0.12);' + (isActive ? 'background:rgba(34,197,94,0.08);' : '');
        var left = document.createElement('button');
        left.type = 'button';
        left.style.cssText = 'flex:1;min-height:44px;background:transparent;border:none;color:inherit;text-align:left;padding:0;display:flex;flex-direction:column;justify-content:center;cursor:pointer;';
        var label = acc.email && acc.email.length ? acc.email : (tCopy('zragyAccountFallback') + String(acc.id || '').slice(0, 6));
        var badge = isCooldown ? tCopy('zragyBadgeCooldown') : (isActive ? tCopy('zragyBadgeActive') : tCopy('zragyBadgeReady'));
        var lTop = document.createElement('span');
        lTop.style.cssText = 'font-size:13px;font-weight:' + (isActive ? '600' : '400') + ';display:flex;align-items:center;';
        var dot = document.createElement('span');
        dot.setAttribute('aria-hidden', 'true');
        if (isActive) {
          dot.style.cssText = 'width:10px;height:10px;border-radius:50%;display:inline-block;flex-shrink:0;margin-right:8px;background:#22c55e;box-shadow:0 0 0 3px rgba(34,197,94,0.22);';
        } else if (isCooldown) {
          dot.style.cssText = 'width:10px;height:10px;border-radius:50%;display:inline-block;flex-shrink:0;margin-right:8px;background:#f59e0b;';
        } else {
          dot.style.cssText = 'width:10px;height:10px;border-radius:50%;display:inline-block;flex-shrink:0;margin-right:8px;background:transparent;border:1.5px solid rgba(148,163,184,0.65);box-sizing:border-box;';
        }
        var labelEl = document.createElement('span');
        labelEl.textContent = label;
        lTop.appendChild(dot);
        lTop.appendChild(labelEl);
        var lMeta = document.createElement('span');
        lMeta.style.cssText = 'font-size:11px;opacity:0.72;padding-left:18px;';
        var badgeEl = document.createElement('span');
        badgeEl.textContent = badge;
        if (isActive) {
          badgeEl.style.cssText = 'color:#4ade80;font-weight:600;opacity:1;';
        } else if (isCooldown) {
          badgeEl.style.cssText = 'color:#f59e0b;font-weight:600;opacity:1;';
        }
        var metaRest = document.createTextNode(
          tCopy('zragyMetaFmt')
            .replace('{models}', String(Number(acc.modelsCount) || 0))
            .replace('{reqs}', String(Number(acc.requestsToday) || 0))
        );
        lMeta.appendChild(badgeEl);
        lMeta.appendChild(metaRest);
        left.appendChild(lTop);
        left.appendChild(lMeta);
        left.addEventListener('click', function () {
          try {
            if (window.Android && typeof window.Android.setZragyActiveAccount === 'function') {
              window.Android.setZragyActiveAccount(String(acc.id || ''));
            }
          } catch (_) {}
          renderZragySection(anchor);
        });

        var rmBtn = document.createElement('button');
        rmBtn.type = 'button';
        rmBtn.textContent = tCopy('zragyRemove');
        rmBtn.style.cssText = 'min-height:36px;padding:0 10px;border-radius:8px;border:1px solid rgba(248,113,113,0.4);background:transparent;color:#f87171;font-size:12px;cursor:pointer;';
        rmBtn.addEventListener('click', function () {
          try {
            if (window.Android && typeof window.Android.removeZragyAccount === 'function') {
              window.Android.removeZragyAccount(String(acc.id || ''));
            }
          } catch (_) {}
          renderZragySection(anchor);
        });
        row.appendChild(left);
        row.appendChild(rmBtn);
        card.appendChild(row);
      });
    }

    var relayRow = makeRowShell('zr-zragy-relay-title', 'zr-zragy-relay-desc');
    var relaySw = makeSwitch('zr-zragy-relay-switch', !!st.defaultRelay, function (val) {
      try {
        if (window.Android && typeof window.Android.setZragyDefaultRelay === 'function') {
          window.Android.setZragyDefaultRelay(!!val);
        }
      } catch (_) {}
      renderZragySection(anchor);
    }, 'zr-zragy-relay-title', 'zr-zragy-relay-desc');
    relayRow.appendChild(relaySw);
    card.appendChild(relayRow);
    setTextIfChanged(document.getElementById('zr-zragy-relay-title'), tCopy('zragyRelayTitle'));
    setTextIfChanged(document.getElementById('zr-zragy-relay-desc'), tCopy('zragyRelayDesc'));
    syncSwitchState(relaySw, !!st.defaultRelay);

    var actions = document.createElement('div');
    actions.style.cssText = 'padding:12px 14px;display:flex;flex-direction:column;gap:8px;';
    var addBtn = document.createElement('button');
    addBtn.type = 'button';
    addBtn.textContent = tCopy('zragyAddBtn');
    addBtn.style.cssText = 'min-height:44px;width:100%;border-radius:10px;border:none;background:#690AAE;color:#ffffff;font-size:13px;font-weight:600;cursor:pointer;';
    addBtn.addEventListener('click', function () {
      try {
        if (window.Android && typeof window.Android.openZragyLogin === 'function') {
          window.Android.openZragyLogin();
        }
      } catch (_) {}
    });
    var impBtn = document.createElement('button');
    impBtn.type = 'button';
    impBtn.textContent = tCopy('zragyImportBtn');
    impBtn.style.cssText = 'min-height:38px;width:100%;border-radius:10px;border:1px solid rgba(148,163,184,0.28);background:transparent;color:inherit;font-size:12px;opacity:0.85;cursor:pointer;';
    impBtn.addEventListener('click', function () {
      try {
        if (window.Android && typeof window.Android.importZragyCookies === 'function') {
          window.Android.importZragyCookies();
        }
      } catch (_) {}
    });
    actions.appendChild(addBtn);
    actions.appendChild(impBtn);
    card.appendChild(actions);
  }

  window.__zrOnZragyChanged = function () {
    if (appScreenOpen) {
      var anchor = document.getElementById('zr-application-settings-anchor');
      if (anchor) renderZragySection(anchor);
    }
  };

  function refreshApplicationScreenContent() {
    ensureNavHooks();
    if (!appScreenOpen) return;
    setTextIfChanged(document.getElementById('zr-app-screen-back-lbl'), tCopy('backLabel'));
    setTextIfChanged(document.getElementById('zr-app-screen-title'), tCopy('appZrHeader'));
    setTextIfChanged(document.getElementById('zr-app-screen-subtitle'), tCopy('appZrSubtitle'));
    var anchor = document.getElementById('zr-application-settings-anchor');
    if (!anchor) return;
    renderZragySection(anchor);
    renderRobotSection(anchor);
    renderLanguageSection(anchor);
    renderUpdatesSection(anchor);
    renderBackupSection(anchor);
    renderToolbarSection(anchor);
    renderPowerSection(anchor);
  }

  // Android hardware back & settings watcher
  window.__zrHandleBack = function () {
    if (appScreenOpen) {
      closeApplicationScreen();
      return 'handled';
    }
    var btns = document.querySelectorAll('button');
    for (var i = 0; i < btns.length; i++) {
      var b = btns[i];
      if (!b || b.offsetWidth <= 0 || b.offsetHeight <= 0) continue;
      var aria = b.getAttribute('aria-label') || '';
      var hasLeftSvg = false;
      var pathEl = b.querySelector ? b.querySelector('svg path') : null;
      if (pathEl && String(pathEl.getAttribute('d') || '').indexOf('M560-253.85') === 0) {
        hasLeftSvg = true;
      }
      var isBackAria = aria === 'Back' || aria === 'Kembali' || aria === 'Atrás' || aria === 'Назад' || aria === 'رجوع' || aria === '返回';
      if ((hasLeftSvg || isBackAria) && b.closest('[role="dialog"]')) {
        b.click();
        return 'handled';
      }
    }
    var closeBtns = document.querySelectorAll('[role="dialog"] button');
    for (var j = 0; j < closeBtns.length; j++) {
      var cb = closeBtns[j];
      if (!cb || cb.offsetWidth <= 0 || cb.offsetHeight <= 0) continue;
      var cAria = cb.getAttribute('aria-label') || '';
      if (cAria === 'Close' || cAria === 'Tutup' || cAria === 'Cerrar' || cAria === 'إغلاق' || cAria === 'Закрыть' || cAria === '关闭' || cAria === '關閉') {
        cb.click();
        return 'handled';
      }
    }
    return 'unhandled';
  };

  function armNavWatcher() {
    var pending = false;
    function schedule() {
      if (pending) return;
      pending = true;
      setTimeout(function () {
        pending = false;
        ensureNavHooks();
      }, 40);
    }
    ensureNavHooks();
    if (typeof MutationObserver !== 'undefined' && document.body) {
      new MutationObserver(function (mutations) {
        for (var i = 0; i < mutations.length; i++) {
          if (!isOwnedZrNode(mutations[i].target)) {
            schedule();
            return;
          }
        }
      }).observe(document.body, { childList: true, subtree: true });
    }
    window.addEventListener('zr:updater-state', function () {
      if (appScreenOpen) {
        var anchor = document.getElementById('zr-application-settings-anchor');
        if (anchor) renderUpdatesSection(anchor);
      }
    });
    document.addEventListener('keydown', function (ev) {
      if (ev.key === 'Escape' && appScreenOpen) {
        closeApplicationScreen();
        ev.stopPropagation();
      }
    });
  }

  function bootSettings() {
    installPrePaintToolbarCss();
    installNotificationShim();
    applyDocLangAttrs();
    buildReverseDict(currentLang).then(function (d) {
      activeDict = d;
      if (document.body && currentLang !== 'en') {
        ensureI18nObserver();
        translateSubtree(document.body);
      }
      armNavWatcher();
    });
  }

  window.__zrSettings = {
    openApplicationZr: function (host) {
      openApplicationScreen('mobile', host || document.body);
    },
    closeApplicationZr: closeApplicationScreen,
    refresh: refreshApplicationScreenContent,
    setLanguage: applyLanguageAsync,
    getLanguageMode: function () { return currentMode; },
    getResolvedLanguage: function () { return currentLang; },
  };

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', bootSettings, { once: true });
  } else {
    bootSettings();
  }
})();
