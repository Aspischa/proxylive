/*
 * ProxyLive — интерфейс: вкладки «Прокси» и «Оповещения».
 *
 * Главный принцип после бага с SB-021: ни одна ошибка не показывается
 * только тостом. Каждая ошибка сначала пишется во вкладку «Оповещения»
 * (store.add), и лишь потом дополнительно всплывает тост со ссылкой
 * в эту вкладку. Ошибочные события больше не оформляются «зелёной галочкой».
 */
(function () {
  'use strict';

  var N = window.ProxyLiveNotifications;
  var store = N.createStore(window.localStorage);

  /* ---------- Утилиты ---------- */
  function $(id) { return document.getElementById(id); }
  function esc(s) {
    return String(s == null ? '' : s).replace(/[&<>"']/g, function (c) {
      return { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c];
    });
  }
  function delay(ms) { return new Promise(function (res) { setTimeout(res, ms); }); }

  function formatTime(ts) {
    var d = new Date(ts), now = new Date();
    var diffMin = Math.floor((Date.now() - ts) / 60000);
    if (diffMin < 1) return 'только что';
    if (diffMin < 60) return diffMin + ' мин назад';
    var hhmm = String(d.getHours()).padStart(2, '0') + ':' + String(d.getMinutes()).padStart(2, '0');
    var sameDay = d.toDateString() === now.toDateString();
    if (sameDay) return 'сегодня, ' + hhmm;
    return d.toLocaleDateString('ru-RU') + ', ' + hhmm;
  }

  function copyText(text, okTitle) {
    function done() {
      /* Копирование не пишем в журнал (иначе вкладка замусорится),
         только показываем всплывающий тост. */
      showToast({
        id: 'copy-' + Date.now(), severity: 'success',
        title: okTitle || 'Скопировано', message: 'Текст скопирован в буфер обмена.',
        code: null, source: 'clipboard'
      });
    }
    if (navigator.clipboard && navigator.clipboard.writeText) {
      return navigator.clipboard.writeText(text).then(done, function () { fallback(); done(); });
    }
    fallback(); done();
    return Promise.resolve();
  }
  function fallback() {
    var ta = document.createElement('textarea');
    ta.value = copyText._last || '';
    document.body.appendChild(ta); ta.select();
    try { document.execCommand('copy'); } catch (e) { /* noop */ }
    ta.remove();
  }

  /* ---------- Публичный API: сюда пишут весь код приложения и мост ---------- */
  window.ProxyLive = {
    notify: function (input) { return store.add(input); },
    openNotifications: function (id) { switchTab('notifications'); if (id) highlight(id); },
    store: store
  };

  /* ---------- Вкладки ---------- */
  var currentTab = 'proxy';
  function switchTab(name) {
    currentTab = name;
    $('panel-proxy').hidden = name !== 'proxy';
    $('panel-notifications').hidden = name !== 'notifications';
    $('tab-proxy').classList.toggle('active', name === 'proxy');
    $('tab-notifications').classList.toggle('active', name === 'notifications');
    $('tab-proxy').setAttribute('aria-selected', String(name === 'proxy'));
    $('tab-notifications').setAttribute('aria-selected', String(name === 'notifications'));
    if (name === 'notifications') renderNotifications();
    window.scrollTo({ top: 0 });
  }
  $('tab-proxy').addEventListener('click', function () { switchTab('proxy'); });
  $('tab-notifications').addEventListener('click', function () { switchTab('notifications'); });
  $('bellBtn').addEventListener('click', function () { switchTab('notifications'); });
  $('openNotifsFromError').addEventListener('click', function () {
    var latest = store.list().filter(function (e) { return e.severity === 'error'; })[0];
    switchTab('notifications');
    if (latest) highlight(latest.id);
  });

  function highlight(id) {
    setTimeout(function () {
      var el = document.querySelector('[data-notif-id="' + id + '"]');
      if (!el) return;
      el.scrollIntoView({ behavior: 'smooth', block: 'center' });
      el.classList.add('highlight');
      setTimeout(function () { el.classList.remove('highlight'); }, 1800);
    }, 60);
  }

  /* ---------- Бейджи и мини-блок «последняя ошибка» ---------- */
  function renderBadges() {
    var unread = store.unreadCount();
    [$('bellBadge'), $('tabBadge')].forEach(function (b) {
      b.hidden = unread === 0;
      b.textContent = unread > 99 ? '99+' : String(unread);
    });
    $('bellBtn').setAttribute('aria-label', unread ? ('Оповещения, непрочитанных: ' + unread) : 'Оповещения');

    var latestError = store.list().filter(function (e) { return e.severity === 'error'; })[0];
    $('lastErrorCard').hidden = !latestError;
    if (latestError) {
      $('lastErrorTitle').textContent = latestError.title + (latestError.code ? ' · ' + latestError.code : '');
      $('lastErrorText').textContent = latestError.message + ' (' + formatTime(latestError.ts) + ')';
    }
  }

  /* ---------- Тосты: дублируют событие, но НЕ заменяют вкладку ---------- */
  var toastTimers = {};
  function showToast(entry) {
    var box = $('toasts');
    while (box.children.length >= 3) box.firstChild.remove();

    var el = document.createElement('div');
    el.className = 'toast sev-' + entry.severity;
    el.innerHTML =
      '<span class="sev-ico">' + esc(N.SEVERITIES[entry.severity].icon) + '</span>' +
      '<div class="toast-body">' +
        '<div class="toast-title">' + esc(entry.title) + (entry.code ? ' · ' + esc(entry.code) : '') + '</div>' +
        '<div class="toast-msg">' + esc(entry.message) + '</div>' +
        (entry.source === 'clipboard' ? '' :
        '<div class="toast-actions">' +
          '<button type="button" class="toast-open">Оповещения →</button>' +
        '</div>') +
      '</div>' +
      '<button type="button" class="toast-close" aria-label="Закрыть">✕</button>';

    function close() {
      if (toastTimers[entry.id]) { clearTimeout(toastTimers[entry.id]); delete toastTimers[entry.id]; }
      el.remove();
    }
    el.querySelector('.toast-close').addEventListener('click', close);
    var openBtn = el.querySelector('.toast-open');
    if (openBtn) openBtn.addEventListener('click', function () {
      close(); switchTab('notifications'); highlight(entry.id);
    });
    box.appendChild(el);

    /* Ключевое отличие от старого поведения: ошибки НЕ исчезают сами. */
    if (entry.severity !== 'error') {
      toastTimers[entry.id] = setTimeout(close, 6000);
    }
  }

  /* ---------- Вкладка «Оповещения»: рендер, фильтры, поиск ---------- */
  var filter = 'all';
  var FILTERS = [
    { key: 'all',     label: 'Все' },
    { key: 'error',   label: 'Ошибки' },
    { key: 'warning', label: 'Предупреждения' },
    { key: 'success', label: 'Успех' },
    { key: 'info',    label: 'Инфо' },
    { key: 'unread',  label: 'Непрочитанные' }
  ];

  function filteredEntries() {
    var q = $('searchInput').value.trim().toLowerCase();
    return store.list().filter(function (e) {
      if (filter === 'unread' && e.read) return false;
      if (filter !== 'all' && filter !== 'unread' && e.severity !== filter) return false;
      if (q) {
        var hay = [e.code, e.stage, e.title, e.message, e.source].join(' ').toLowerCase();
        if (hay.indexOf(q) === -1) return false;
      }
      return true;
    });
  }

  function renderFilterChips() {
    var counts = { all: store.list().length, unread: store.unreadCount() };
    store.list().forEach(function (e) { counts[e.severity] = (counts[e.severity] || 0) + 1; });
    $('filterChips').innerHTML = FILTERS.map(function (f) {
      return '<button type="button" class="fchip' + (filter === f.key ? ' active' : '') +
        '" data-filter="' + f.key + '">' + esc(f.label) +
        '<span class="cnt">' + (counts[f.key] || 0) + '</span></button>';
    }).join('');
    Array.prototype.forEach.call($('filterChips').querySelectorAll('[data-filter]'), function (btn) {
      btn.addEventListener('click', function () { filter = btn.dataset.filter; renderNotifications(); });
    });
  }

  /* Раскрытые карточки переживают перерендер списка (иначе «Подробнее»
     сразу сворачивалось после отметки о прочтении). */
  var expandedIds = {};

  function detailsHtml(entry) {
    var rows = '';
    if (entry.code) rows += '<dt>Код</dt><dd>' + esc(entry.code) + '</dd>';
    if (entry.stage) rows += '<dt>Этап</dt><dd>' + esc(entry.stage) + '</dd>';
    rows += '<dt>Источник</dt><dd>' + esc(entry.source) + '</dd>';
    if (entry.details) {
      Object.keys(entry.details).forEach(function (k) {
        rows += '<dt>' + esc(k) + '</dt><dd>' + esc(entry.details[k]) + '</dd>';
      });
    }
    return '<div class="notif-details"' + (expandedIds[entry.id] ? '' : ' hidden') + '><dl>' + rows + '</dl></div>';
  }

  function renderNotifications() {
    var stats = store.stats();
    $('statTotal').textContent = stats.total;
    $('statUnread').textContent = stats.unread;
    $('statErrors').textContent = stats.errors;
    renderFilterChips();

    var entries = filteredEntries();
    $('emptyState').hidden = entries.length !== 0;

    $('notifList').innerHTML = entries.map(function (e) {
      var sev = N.SEVERITIES[e.severity];
      return '<article class="notif-card sev-' + e.severity + (e.read ? ' is-read' : '') + '" data-notif-id="' + e.id + '">' +
        '<div class="notif-head" data-toggle="' + e.id + '">' +
          '<span class="sev-ico" aria-hidden="true">' + esc(sev.icon) + '</span>' +
          '<div class="notif-main">' +
            '<div class="notif-title-row">' +
              '<span class="notif-title">' + esc(e.title) + '</span>' +
              (e.code ? '<span class="code-chip' + (e.severity === 'error' ? '' : ' plain') + '">' + esc(e.code) + '</span>' : '') +
              (e.repeat > 1 ? '<span class="repeat-chip">повтор ×' + e.repeat + '</span>' : '') +
              '<span class="notif-time">' + esc(formatTime(e.ts)) + '</span>' +
            '</div>' +
            (e.message ? '<p class="notif-msg">' + esc(e.message) + '</p>' : '') +
            '<div class="notif-meta">' + esc(sev.label) +
              (e.stage ? ' · ' + esc(e.stage) : '') + ' · ' + esc(e.source) + '</div>' +
          '</div>' +
          (!e.read ? '<span class="unread-dot" title="Непрочитано"></span>' : '') +
        '</div>' +
        '<div class="notif-actions">' +
          '<button type="button" class="btn btn-small" data-toggle="' + e.id + '">Подробнее</button>' +
          (e.code ? '<button type="button" class="btn btn-small btn-ghost" data-copycode="' + esc(e.code) + '">Копировать код</button>' : '') +
        '</div>' +
        detailsHtml(e) +
      '</article>';
    }).join('');

    Array.prototype.forEach.call($('notifList').querySelectorAll('[data-toggle]'), function (el) {
      el.addEventListener('click', function () {
        var id = el.getAttribute('data-toggle');
        expandedIds[id] = !expandedIds[id];
        if (!expandedIds[id]) delete expandedIds[id];
        store.markRead(id); /* перерендер по подписке сохранит раскрытие через expandedIds */
        if (currentTab === 'notifications') renderNotifications();
      });
    });
    Array.prototype.forEach.call($('notifList').querySelectorAll('[data-copycode]'), function (btn) {
      btn.addEventListener('click', function (ev) {
        ev.stopPropagation();
        copyText._last = btn.getAttribute('data-copycode');
        copyText(btn.getAttribute('data-copycode'), 'Код скопирован');
      });
    });
  }

  $('searchInput').addEventListener('input', renderNotifications);
  $('markAllBtn').addEventListener('click', function () {
    var n = store.markAllRead();
    if (!n) store.add({ severity: 'info', title: 'Непрочитанных нет', message: 'Все оповещения уже отмечены прочитанными.', source: 'ui', read: true });
  });
  $('clearReadBtn').addEventListener('click', function () {
    var n = store.clearRead();
    store.add({ severity: 'info', title: 'Очищено прочитанных: ' + n, message: 'Непрочитанные оповещения сохранены.', source: 'ui', read: true });
  });
  $('testNotifBtn').addEventListener('click', function () {
    store.add({
      severity: 'warning', code: 'SB-099', stage: 'Тестовое оповещение',
      title: 'Тестовое уведомление',
      message: 'Так выглядит оповещение во вкладке: оно сохраняется, помечается непрочитанным и подсвечивается бейджем.',
      source: 'ui-test'
    });
  });
  $('copyReportBtn').addEventListener('click', function () {
    copyText._last = store.diagnosticReport();
    copyText(store.diagnosticReport(), 'Отчёт для диагностики скопирован');
  });

  /* Подписка на хранилище: бейджи, список и тосты синхронизируются сами. */
  store.subscribe(function (event) {
    renderBadges();
    if (currentTab === 'notifications') renderNotifications();
    if (event.isNew && event.entry) showToast(event.entry);
  });

  /* ---------- Проверка TCP ---------- */
  var DEMO_LATENCY = 295;
  $('tcpBtn').addEventListener('click', function () {
    var btn = $('tcpBtn');
    btn.disabled = true; btn.textContent = 'Проверяем…';
    delay(800).then(function () {
      var ms = 180 + Math.round(Math.random() * 160);
      $('tcpChipText').textContent = 'TCP отвечает · ' + ms + ' мс';
      $('tcpChip').className = 'chip ok';
      btn.disabled = false; btn.textContent = 'Проверить TCP';
      store.add({
        severity: 'success', stage: 'Проверка прокси', title: 'TCP отвечает · ' + ms + ' мс',
        message: 'Сервер прокси доступен, задержка ' + ms + ' мс.',
        source: 'tcp-check',
        details: { 'Режим': 'демо (в браузере нет TCP-доступа к прокси)' }
      });
    });
  });

  $('copyConfigBtn').addEventListener('click', function () {
    var cfg = JSON.stringify({ server: 'less.example', server_port: 443, type: 'vless', tag: 'proxy' }, null, 2);
    copyText._last = cfg;
    copyText(cfg, 'Конфиг скопирован');
  });

  /* ---------- Подключение через sing-box ---------- */
  var PROD_WATCHDOG_MS = 45000;  /* как на устройстве */
  var DEMO_WATCHDOG_MS = 2600;   /* симуляция в браузере — быстрее, чтобы была видна ошибка */
  var connecting = false;
  var cancelRequested = false;
  var elapsedTimer = null;

  function nativeBridge() {
    return (typeof window.ProxyLiveNative !== 'undefined' && window.ProxyLiveNative) ? window.ProxyLiveNative : null;
  }

  /* В настоящем приложении этапы приходят от нативного libbox:
     ProxyLiveNative.startSingBox(configJson), а прогресс — через
     window.__proxyliveStage(stepIndex, ok, errorCode). Здесь только
     промис-ожидание следующего этапа с watchdog. */
  function waitNativeStage(stepIndex, watchdogMs) {
    return new Promise(function (resolve, reject) {
      var settled = false;
      var timer = setTimeout(function () {
        if (!settled) { settled = true; reject(new Error('stage-timeout')); }
      }, watchdogMs);
      window.__proxyliveStage = function (idx, ok, code) {
        if (settled || idx !== stepIndex) return;
        settled = true; clearTimeout(timer);
        if (ok) resolve(); else reject(Object.assign(new Error('native-error'), { code: code }));
      };
    });
  }

  function renderSteps(state) {
    $('stepsList').innerHTML = N.SINGBOX_STAGES.filter(function (s) { return s.code !== 'SB-001'; }).map(function (s, i) {
      var st = state[i] || 'pending';
      var ico = st === 'done' ? '✓' : st === 'failed' ? '✕' : st === 'active' ? '⟳' : '·';
      return '<li class="' + st + '"><span class="step-ico">' + ico + '</span>' +
        esc(s.stage) + '<span class="step-code">' + s.code + '</span></li>';
    }).join('');
  }

  $('cancelBtn').addEventListener('click', function () { cancelRequested = true; });

  $('connectBtn').addEventListener('click', function () {
    if (connecting) return;
    connecting = true;
    cancelRequested = false;
    var bridge = nativeBridge();
    var watchdogMs = bridge ? PROD_WATCHDOG_MS : DEMO_WATCHDOG_MS;
    var steps = N.SINGBOX_STAGES.filter(function (s) { return s.code !== 'SB-001'; });
    var state = steps.map(function () { return 'pending'; });
    var startedAt = Date.now();

    $('progressCard').hidden = false;
    $('connectBtn').disabled = true;
    $('watchdogNote').textContent = bridge
      ? 'Watchdog: 45 с на текущий этап (нативный libbox)'
      : 'Watchdog: 45 с на устройстве · в браузерной симуляции этап libbox «зависает», поэтому тайм-аут — ' + (DEMO_WATCHDOG_MS / 1000) + ' с';
    renderSteps(state);
    $('progressCard').scrollIntoView({ behavior: 'smooth', block: 'center' });

    elapsedTimer = setInterval(function () {
      var sec = (Date.now() - startedAt) / 1000;
      $('elapsed').textContent = sec.toFixed(1) + ' с';
      var fill = $('watchdogFill');
      fill.style.width = Math.min(100, (sec * 1000) / watchdogMs * 100) + '%';
    }, 100);

    function finish() {
      connecting = false;
      clearInterval(elapsedTimer);
      $('connectBtn').disabled = false;
      try { if (bridge && bridge.stopSingBox) bridge.stopSingBox(); } catch (e) { /* noop */ }
    }

    function failAt(i, err) {
      state[i] = 'failed'; renderSteps(state);
      var st = steps[i];
      var waited = Math.round((Date.now() - startedAt) / 1000);
      var isTimeout = err && err.message === 'stage-timeout';
      var secs = bridge ? 45 : waited;
      var secWord = secs === 1 ? 'секунду' : (secs >= 2 && secs <= 4 ? 'секунды' : 'секунд');
      var message = 'VPN не запустился за ' + secs + ' ' + secWord + '. Код и этап: ' +
        st.code + ' · ' + st.stage + '. Сообщите этот код для диагностики.';
      /* Главная правка: ошибка пишется во вкладку «Оповещения», а не только в баннер. */
      store.add({
        severity: 'error', code: st.code, stage: st.stage,
        title: 'VPN не запустился', message: message, source: 'sing-box',
        details: {
          'Причина': isTimeout ? 'Этап не завершился за отведённое время (watchdog сработал)' : 'Нативный мост вернул ошибку этапа',
          'Watchdog': (watchdogMs / 1000) + ' с' + (bridge ? '' : ' (демо-ускорение; на устройстве — 45 с)'),
          'Мост libbox': bridge ? 'подключён (ProxyLiveNative)' : 'отсутствует в браузере — симуляция',
          'Прошло до ошибки': waited + ' с'
        }
      });
      finish();
    }

    var currentStep = 1; /* по умолчанию падаем на SB-021, как на скриншоте */
    (async function run() {
      try {
        if (bridge && bridge.startSingBox) bridge.startSingBox(JSON.stringify({ tag: 'proxy' }));
        for (var i = 0; i < steps.length; i++) {
          currentStep = i;
          if (cancelRequested) throw Object.assign(new Error('cancelled'), { step: i });
          state[i] = 'active'; renderSteps(state);
          startedAt = Date.now(); $('watchdogFill').style.width = '0%';
          if (bridge) {
            await waitNativeStage(i, PROD_WATCHDOG_MS);
          } else if (steps[i].code === 'SB-021') {
            /* Воспроизводим именно ситуацию со скриншота: объект параметров
               libbox создаётся бесконечно, следующий этап не наступает. */
            await delay(DEMO_WATCHDOG_MS);
            throw new Error('stage-timeout');
          } else {
            await delay(650);
          }
          if (cancelRequested) throw Object.assign(new Error('cancelled'), { step: i });
          state[i] = 'done'; renderSteps(state);
        }
        store.add({
          severity: 'success', stage: 'Проверка соединения', title: 'VPN подключён',
          message: 'sing-box запущен, все этапы пройдены.', source: 'sing-box'
        });
        finish();
      } catch (err) {
        if (err && err.message === 'cancelled') {
          state[err.step] = 'failed'; renderSteps(state);
          store.add({
            severity: 'warning', code: 'SB-025', stage: steps[Math.min(err.step, steps.length - 1)].stage,
            title: 'Подключение отменено пользователем',
            message: 'Запуск sing-box отменён вручную на этапе ' + steps[Math.min(err.step, steps.length - 1)].code + '.',
            source: 'sing-box'
          });
          finish();
        } else {
          var byCode = err && err.code ? steps.findIndex(function (s) { return s.code === err.code; }) : -1;
          failAt(byCode >= 0 ? byCode : currentStep, err);
        }
      }
    })();
  });

  /* ---------- Любые необработанные ошибки тоже попадают во вкладку ---------- */
  var lastRuntimeErrorAt = 0, lastRuntimeMsg = '';
  function runtimeError(msg) {
    var now = Date.now();
    if (msg === lastRuntimeMsg && now - lastRuntimeErrorAt < 5000) return;
    lastRuntimeMsg = msg; lastRuntimeErrorAt = now;
    store.add({
      severity: 'error', title: 'Необработанная ошибка', message: String(msg || 'Неизвестная ошибка'),
      source: 'runtime',
      details: { 'Страница': location.pathname, 'User-Agent': navigator.userAgent }
    });
  }
  window.addEventListener('error', function (ev) { runtimeError(ev.message); });
  window.addEventListener('unhandledrejection', function (ev) {
    runtimeError(ev.reason && ev.reason.message ? ev.reason.message : ev.reason);
  });

  /* ---------- Инициализация ---------- */
  if (nativeBridge()) {
    $('bridgeHint').innerHTML = 'Обнаружен нативный мост <code>ProxyLiveNative</code>: запуск пойдёт через настоящий libbox, watchdog — 45 с на этап.';
  }
  renderBadges();
  renderNotifications();
})();
