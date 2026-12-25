/*
 * ProxyLive — хранилище оповещений (вкладка «Оповещения»).
 *
 * Это ЕДИНСТВЕННАЯ точка, через которую ошибки попадают к пользователю.
 * Раньше ошибка sing-box показывалась одноразовым баннером (причём ошибочно
 * с зелёной галочкой) и исчезала — восстановить её было нельзя.
 * Теперь каждое событие пишется сюда, сохраняется в localStorage и
 * отображается в отдельной вкладке.
 *
 * Использование из любого места приложения (и из нативного моста):
 *   window.ProxyLive.notify({
 *     severity: 'error',           // error | warning | success | info
 *     code: 'SB-021',              // код для диагностики (необязательно)
 *     stage: 'Создание объекта параметров libbox',
 *     title: 'VPN не запустился',
 *     message: '...',
 *     source: 'sing-box',
 *     details: { ... }             // необязательно, показывается в «Подробнее»
 *   });
 */
(function (global) {
  'use strict';

  var STORAGE_KEY = 'proxylive.notifications.v1';
  var DEDUPE_WINDOW_MS = 60000;

  var SEVERITIES = {
    error:   { icon: '\u2715', label: 'Ошибка' },
    warning: { icon: '!',  label: 'Предупреждение' },
    success: { icon: '\u2713', label: 'Успешно' },
    info:    { icon: 'i',  label: 'Информация' }
  };

  /* Каталог кодов sing-box: код -> этап, на котором он возникает. */
  var SINGBOX_STAGES = [
    { code: 'SB-020', stage: 'Подготовка конфига' },
    { code: 'SB-021', stage: 'Создание объекта параметров libbox' },
    { code: 'SB-022', stage: 'Создание сервиса sing-box' },
    { code: 'SB-023', stage: 'Запуск TUN' },
    { code: 'SB-024', stage: 'Проверка соединения' },
    { code: 'SB-001', stage: 'Мост к sing-box недоступен' }
  ];

  function stageForCode(code) {
    for (var i = 0; i < SINGBOX_STAGES.length; i++) {
      if (SINGBOX_STAGES[i].code === code) return SINGBOX_STAGES[i].stage;
    }
    return null;
  }

  function memoryStorage() {
    var data = {};
    return {
      getItem: function (k) { return k in data ? data[k] : null; },
      setItem: function (k, v) { data[k] = String(v); },
      removeItem: function (k) { delete data[k]; }
    };
  }

  function safeStorage(candidate) {
    try {
      var probe = '__proxylive_probe__';
      candidate.setItem(probe, '1');
      candidate.removeItem(probe);
      return candidate;
    } catch (e) {
      return memoryStorage();
    }
  }

  function uid() {
    return 'n' + Date.now().toString(36) + Math.random().toString(36).slice(2, 8);
  }

  /* Стартовые записи: инцидент со скриншота пользователя (SB-021) больше
     не теряется — он сразу лежит во вкладке «Оповещения». */
  function seedEntries(now) {
    return [
      {
        id: uid(),
        ts: now - 4 * 60000,
        severity: 'error',
        code: 'SB-021',
        stage: 'Создание объекта параметров libbox',
        title: 'VPN не запустился',
        message: 'VPN не запустился за 45 секунд. Код и этап: SB-021 · Создание объекта параметров libbox. Сообщите этот код для диагностики.',
        source: 'sing-box',
        read: false,
        repeat: 1,
        details: {
          'Watchdog': '45 с без перехода на следующий этап',
          'Этап': 'Создание объекта параметров libbox',
          'Что делать': 'Нажмите «Копировать отчёт» в этой вкладке и отправьте текст разработчику'
        }
      },
      {
        id: uid(),
        ts: now - 9 * 60000,
        severity: 'success',
        code: null,
        stage: 'Проверка прокси',
        title: 'TCP отвечает · 295 мс',
        message: 'Сервер прокси доступен, задержка 295 мс.',
        source: 'tcp-check',
        read: true,
        repeat: 1,
        details: {}
      }
    ];
  }

  function createStore(storage, options) {
    storage = safeStorage(storage || global.localStorage || memoryStorage());
    options = options || {};
    var nowFn = options.now || function () { return Date.now(); };
    var listeners = [];
    var entries = [];

    function save() {
      try { storage.setItem(STORAGE_KEY, JSON.stringify(entries)); } catch (e) { /* переполнено — молча пропускаем */ }
    }

    function load() {
      try {
        var raw = storage.getItem(STORAGE_KEY);
        if (raw) {
          var parsed = JSON.parse(raw);
          if (Array.isArray(parsed)) { entries = parsed; return; }
        }
      } catch (e) { /* битый JSON — пересоздадим */ }
      entries = seedEntries(nowFn());
      save();
    }

    function emit(event) {
      listeners.slice().forEach(function (fn) {
        try { fn(event); } catch (e) { /* слушатель не должен ронять хранилище */ }
      });
    }

    load();

    var store = {
      subscribe: function (fn) {
        listeners.push(fn);
        return function () {
          listeners = listeners.filter(function (f) { return f !== fn; });
        };
      },

      list: function () {
        return entries.slice().sort(function (a, b) { return b.ts - a.ts; });
      },

      get: function (id) {
        for (var i = 0; i < entries.length; i++) {
          if (entries[i].id === id) return entries[i];
        }
        return null;
      },

      add: function (input) {
        var now = nowFn();
        var entry = {
          id: uid(),
          ts: now,
          severity: SEVERITIES[input.severity] ? input.severity : 'info',
          code: input.code || null,
          stage: input.stage || (input.code ? stageForCode(input.code) : null),
          title: input.title || SEVERITIES[input.severity].label,
          message: input.message || '',
          source: input.source || 'app',
          read: !!input.read,
          repeat: 1,
          details: input.details || {}
        };

        /* Дубли за минуту (повторные нажатия «Подключить») не плодят
           одинаковые карточки, а увеличивают счётчик повторов. */
        for (var i = 0; i < entries.length; i++) {
          var e = entries[i];
          if (e.severity === entry.severity && e.code === entry.code &&
              e.message === entry.message && (now - e.ts) < DEDUPE_WINDOW_MS) {
            e.repeat = (e.repeat || 1) + 1;
            e.ts = now;
            e.read = false;
            save();
            emit({ type: 'update', entry: e, isNew: false });
            return e;
          }
        }

        entries.push(entry);
        save();
        emit({ type: 'add', entry: entry, isNew: true });
        return entry;
      },

      markRead: function (id) {
        var e = store.get(id);
        if (e && !e.read) { e.read = true; save(); emit({ type: 'update', entry: e, isNew: false }); }
        return e;
      },

      markAllRead: function () {
        var changed = 0;
        entries.forEach(function (e) { if (!e.read) { e.read = true; changed++; } });
        if (changed) { save(); emit({ type: 'reset', entry: null, isNew: false }); }
        return changed;
      },

      clearRead: function () {
        var before = entries.length;
        entries = entries.filter(function (e) { return !e.read; });
        var removed = before - entries.length;
        if (removed) { save(); emit({ type: 'reset', entry: null, isNew: false }); }
        return removed;
      },

      remove: function (id) {
        var before = entries.length;
        entries = entries.filter(function (e) { return e.id !== id; });
        if (entries.length !== before) { save(); emit({ type: 'reset', entry: null, isNew: false }); }
      },

      unreadCount: function () {
        return entries.filter(function (e) { return !e.read; }).length;
      },

      stats: function () {
        return {
          total: entries.length,
          unread: store.unreadCount(),
          errors: entries.filter(function (e) { return e.severity === 'error'; }).length,
          warnings: entries.filter(function (e) { return e.severity === 'warning'; }).length,
          successes: entries.filter(function (e) { return e.severity === 'success'; }).length
        };
      },

      /* Текстовый отчёт для отправки разработчику — то, о чём просила
         сама ошибка («Сообщите этот код для диагностики»). */
      diagnosticReport: function (list) {
        var lines = ['ProxyLive — отчёт для диагностики', 'Сформировано: ' + new Date(nowFn()).toLocaleString('ru-RU'), ''];
        (list || store.list()).slice(0, 30).forEach(function (e, idx) {
          lines.push((idx + 1) + '. [' + e.severity.toUpperCase() + ']' +
            (e.code ? ' ' + e.code : '') +
            (e.stage ? ' · ' + e.stage : '') +
            ' · ' + new Date(e.ts).toLocaleString('ru-RU') +
            (e.repeat > 1 ? ' · повторено x' + e.repeat : ''));
          lines.push('   ' + e.title + (e.message ? ' — ' + e.message : ''));
          if (e.details && Object.keys(e.details).length) {
            Object.keys(e.details).forEach(function (k) {
              lines.push('   ' + k + ': ' + e.details[k]);
            });
          }
          lines.push('');
        });
        return lines.join('\n');
      }
    };

    return store;
  }

  var api = {
    STORAGE_KEY: STORAGE_KEY,
    SEVERITIES: SEVERITIES,
    SINGBOX_STAGES: SINGBOX_STAGES,
    stageForCode: stageForCode,
    createStore: createStore,
    memoryStorage: memoryStorage,
    _seedEntries: seedEntries
  };

  if (typeof module !== 'undefined' && module.exports) {
    module.exports = api;
  } else {
    global.ProxyLiveNotifications = api;
  }
})(typeof window !== 'undefined' ? window : this);
