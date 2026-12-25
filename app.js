/* ================= Интегральное приложение (build-81) =================
   Один экран подключения (big-connect + регион под ним), merged
   Серверы+Каталог в одной вкладке, упрощённый Маршрут (выбор приложений),
   обход белых списков из GitHub rule-sets, темы/обои/плотность в Настройках.
   Сохраняются все существующие ID и функции; новые ID не затирают старые. */
function syncHomeOverview() {
  let appsCount = 0;
  try { if (typeof currentRouteApps === 'function') appsCount = currentRouteApps().length || 0; } catch { appsCount = 0; }
  const el = document.getElementById('homeAppsCount');
  if (el) el.textContent = `Приложений через VPN: ${appsCount}`;
  const v = document.getElementById('appsVpnValue');
  if (v) v.textContent = String(appsCount);
  const wl = document.getElementById('homeWhitelistState');
  if (wl) wl.hidden = !(typeof whitelistBypassOn !== 'undefined' && whitelistBypassOn);
}
function syncHomeRegion() {
  const f = document.getElementById('selectedFlag');
  const l = document.getElementById('selectedLocation');
  const d = document.getElementById('selectedDetails');
  let node = null;
  try {
    if (activeCatalogNodeId && Array.isArray(catalogNodes)) node = catalogNodes.find(item => item.id === activeCatalogNodeId) || null;
  } catch { node = null; }
  if (node) {
    let flag = '🌐';
    try { flag = countryFlag(node.country) || flag; } catch {}
    if (f) f.textContent = flag;
    if (l) l.textContent = node.name;
    if (d) d.textContent = `${node.country || 'Каталог'} · ${String(node.protocol || '').toUpperCase()} · GitHub-узел`;
    return;
  }
  let cur = null;
  try { cur = typeof selected === 'function' ? selected() : null; } catch { cur = null; }
  if (!cur) {
    if (f) f.textContent = '🌐';
    if (l) l.textContent = 'Сервер не выбран';
    if (d) d.textContent = 'Нажмите, чтобы выбрать узел';
    return;
  }
  if (f) f.textContent = cur.flag || '🌐';
  if (l) l.textContent = cur.name;
  let idx = 1;
  try { idx = servers.indexOf(cur) + 1; } catch {}
  if (d) d.textContent = `${cur.country || 'Пользовательский сервер'} · #${String(idx).padStart(2, '0')}`;
}

/* build-89: пинг/задержка на главном экране. Приоритет — реальная задержка
   через туннель (Clash API внутри sing-box), иначе TCP-пинг выбранного узла
   каталога, иначе пинг своего сервера из списка. */
let lastTunnelDelayMs = null;
let lastTunnelPingAt = 0;
let tunnelPingTimer = null;
function selectedCatalogNode() {
  try {
    if (activeCatalogNodeId && Array.isArray(catalogNodes)) return catalogNodes.find(item => item.id === activeCatalogNodeId) || null;
  } catch {}
  return null;
}
function updateHomePing() {
  const statEl = document.getElementById('latencyValue');
  const pingEl = document.getElementById('homePingState');
  const node = selectedCatalogNode();
  let customPing = null;
  try { const cur = typeof selected === 'function' ? selected() : null; if (cur && Number.isFinite(cur.ping)) customPing = cur.ping; } catch { customPing = null; }
  let tunnelActive = false;
  try { tunnelActive = routeVpnActive === true; } catch {}
  let stat = '—';
  let text = 'Пинг: —';
  if (lastTunnelDelayMs != null && tunnelActive) { stat = String(lastTunnelDelayMs); text = `Пинг через туннель: ${lastTunnelDelayMs} мс${lastTunnelPingAt ? ' · ' + new Date(lastTunnelPingAt).toLocaleTimeString('ru-RU', { hour12: false }) : ''}`; }
  else if (node && node.availability === 'reachable' && Number(node.latencyMs) > 0) { stat = String(node.latencyMs); text = `Пинг узла (TCP): ${node.latencyMs} мс`; }
  else if (customPing != null) { stat = String(customPing); text = `Пинг сервера: ${customPing} мс`; }
  else if (node) { text = 'Пинг узла не проверен — нажмите «Обновить пинг»'; }
  if (pingEl) pingEl.textContent = text;
  if (statEl) statEl.textContent = stat;
}
async function probeProxyDelay(tag, timeoutMs) {
  if (!singBoxVpn || typeof singBoxVpn.proxyDelay !== 'function') return { ok: false, error: 'Clash API недоступен (нет плагина)' };
  try { return await singBoxVpn.proxyDelay({ tag: tag || 'proxy', timeoutMs: timeoutMs || 9000 }); }
  catch (error) { return { ok: false, error: String(error?.message || error) }; }
}
async function verifyTunnelDelay(candidateTags = []) {
  const attempts = [];
  if (!singBoxVpn || typeof singBoxVpn.proxyDelay !== 'function') return { delay: null, attempts, clashReachable: false };
  for (let attempt = 0; attempt < 2; attempt++) {
    const result = await probeProxyDelay('proxy', 8000);
    attempts.push({ tag: 'proxy', ...result });
    if (result.ok && Number(result.delay) > 0) return { delay: Number(result.delay), attempts, clashReachable: true };
    await new Promise(resolve => setTimeout(resolve, 1000));
  }
  // Группа не прошла: пробуем каждого кандидата по отдельности. Так видно,
  // мёртвы все узлы, DNS/конфиг сломан у всех, или жив именно резервный узел.
  for (const tag of candidateTags) {
    if (tag === 'proxy') continue;
    const result = await probeProxyDelay(tag, 4000);
    attempts.push({ tag, ...result });
    if (result.ok && Number(result.delay) > 0) return { delay: Number(result.delay), attempts, clashReachable: true, aliveTag: tag };
  }
  return { delay: null, attempts, clashReachable: attempts.some(a => a.httpStatus === 200) };
}
function startTunnelPingLoop() {
  stopTunnelPingLoop();
  tunnelPingTimer = setInterval(async () => {
    if (!routeVpnActive || activeVpnEngine !== 'singbox') return;
    const result = await probeProxyDelay('proxy', 4000);
    if (result.ok && Number(result.delay) > 0) {
      lastTunnelDelayMs = Number(result.delay);
      lastTunnelPingAt = Date.now();
      updateHomePing();
    }
  }, 5000);
}
function stopTunnelPingLoop() {
  if (tunnelPingTimer) { clearInterval(tunnelPingTimer); tunnelPingTimer = null; }
}
async function watchForLateConnect() {
  // После SB-021/ERR-STALE служба продолжает автоматические перезапуски
  // в фоне (persisted config + sticky restart до 5 попыток). Если она всё
  // же поднялась — аккуратно переводим главный экран в «подключено».
  for (let attempt = 0; attempt < 300; attempt++) {
    await new Promise(resolve => setTimeout(resolve, 1000));
    try {
      const status = await singBoxVpn.status();
      if (status.state === 'connected') {
        activeVpnEngine = 'singbox';
        routeVpnActive = true;
        renderRouteProfileState();
        finishConnectStages(true);
        $('#statusOrb').classList.add('connected');
        $('#connectText').textContent = 'Отключить';
        $('#connectButton').classList.add('is-connected');
        addConnectLog('VPN подключился после повторных попыток инициализации', 'ok', 'SB-040');
        lastTunnelPingAt = Date.now();
        startTunnelPingLoop();
        updateHomePing();
        showToast('VPN подключён после повторных попыток (подробности во вкладке «Лог»)');
        return;
      }
      if (status.state === 'error') return;
    } catch {}
  }
}
document.getElementById('homePingRefresh')?.addEventListener('click', async event => {
  const button = event.currentTarget;
  const oldText = button.textContent;
  button.disabled = true;
  button.textContent = 'Проверяем…';
  try {
    if (routeVpnActive && activeVpnEngine === 'singbox') {
      const delay = (await verifyTunnelDelay()).delay;
      lastTunnelDelayMs = delay;
      if (delay == null && typeof showToast === 'function') showToast('Туннель поднят, но проверка трафика не пройдена: узел не пропускает соединение');
    } else if (singBoxVpn && typeof singBoxVpn.probeNodes === 'function' && window.Capacitor?.isNativePlatform?.()) {
      const node = selectedCatalogNode();
      if (node && node.host && node.port) {
        const response = await singBoxVpn.probeNodes({ nodes: [{ id: node.id, host: node.host, port: Number(node.port), protocol: node.protocol }] });
        const result = (response?.results || [])[0];
        if (result) {
          node.checkedAt = new Date().toISOString();
          node.availability = result.status;
          node.availabilityDetail = result.detail || '';
          node.latencyMs = Number(result.latencyMs || 0);
          if (result.status !== 'unreachable') { try { persistCatalog(); } catch {} }
          try { renderCatalog(); } catch {}
        }
      } else if (typeof showToast === 'function') showToast('Сначала выберите узел каталога на главном экране');
    }
    updateHomePing();
  } catch { updateHomePing(); }
  finally { button.disabled = false; button.textContent = oldText; }
});

/* build-90: именованные коды ошибок, живой лог подключения (вкладка «Лог»)
   и этапы подключения с анимацией на главном экране. */
const ERROR_CODES = {
  'ERR-NO-APPS': 'Не выбраны приложения для VPN',
  'ERR-TIMEOUT': 'Истекло время ожидания запуска VPN (45 с)',
  'ERR-STALE': 'Служба перестала обновлять статус (процесс мог умереть на SB-021)',
  'ERR-TUN-TRAFFIC': 'Туннель поднят, но трафик через прокси не проходит',
  'ERR-CLASH-API': 'Внутренняя проверка Clash API недоступна (узел может быть жив)',
  'ERR-PERMISSION': 'Системное разрешение VPN не выдано',
  'ERR-NODE-DEAD': 'Узел мёртв на уровне протокола (TCP отвечает, VLESS — нет)',
  'ERR-CONFIG': 'Ошибка конфигурации sing-box',
  'SB-021': 'Создание объекта параметров libbox не вернулось (полный ход — во вкладке «Лог»)',
};
const CONNECT_LOG_KEY = 'live-tg-connect-log-v1';
let connectLogEntries = (() => {
  try {
    const v = JSON.parse(localStorage.getItem(CONNECT_LOG_KEY) || '[]');
    return Array.isArray(v) ? v.filter(e => e && typeof e.text === 'string').slice(-400) : [];
  } catch { return []; }
})();
function persistConnectLog() { try { localStorage.setItem(CONNECT_LOG_KEY, JSON.stringify(connectLogEntries.slice(-400))); } catch {} }
function addConnectLog(text, kind = 'info', code = '') {
  const entry = { ts: Date.now(), text: String(text), kind, code: code || '' };
  connectLogEntries.push(entry);
  if (connectLogEntries.length > 400) connectLogEntries = connectLogEntries.slice(-400);
  persistConnectLog();
  renderConnectLog();
  return entry;
}
function renderConnectLog() {
  const list = document.getElementById('logList');
  if (!list) return;
  list.innerHTML = connectLogEntries.length ? connectLogEntries.map(entry =>
    `<div class="log-line log-${escapeHtml(entry.kind || 'info')}"><span class="log-time">${new Date(entry.ts).toLocaleTimeString('ru-RU', { hour12: false })}</span>${entry.code ? `<span class="log-code">${escapeHtml(entry.code)}</span>` : ''}<span class="log-text">${escapeHtml(entry.text)}</span></div>`
  ).join('') : '<div class="apps-empty">Лог пуст. Нажмите «Подключить» на главном экране — здесь появятся этапы запуска, проверки и ошибки.</div>';
  list.scrollTop = list.scrollHeight;
}
document.getElementById('logCopy')?.addEventListener('click', async () => {
  const text = connectLogEntries.map(e => `[${new Date(e.ts).toLocaleString('ru-RU')}]${e.code ? ' [' + e.code + ']' : ''} ${e.text}`).join('\n');
  try { await navigator.clipboard.writeText(text); showToast('Лог подключения скопирован'); }
  catch { showToast('Браузер не разрешил доступ к буферу обмена'); }
});
document.getElementById('logClear')?.addEventListener('click', () => {
  connectLogEntries = [];
  persistConnectLog();
  renderConnectLog();
  showToast('Лог очищен');
});
const CONNECT_STEPS = [
  { codes: ['SB-000', 'SB-010'], label: 'Запуск службы VPN' },
  { codes: ['SB-020', 'SB-021', 'SB-022', 'SB-023', 'SB-024', 'SB-025', 'SB-026', 'SB-027', 'SB-028', 'SB-029', 'SB-030', 'SB-040'], label: 'Библиотека sing-box (libbox)' },
  { codes: ['SB-050', 'SB-060', 'SB-070'], label: 'Запуск ядра sing-box' },
  { codes: ['SB-080', 'SB-085', 'SB-090'], label: 'Создание VPN-интерфейса' },
  { codes: ['VERIFY'], label: 'Проверка трафика через прокси' },
];
let connectStepState = -2;
let lastLoggedPhaseCode = '';
let connectUiActive = false;
function connectStepIndexForCode(code) {
  if (!code) return -1;
  for (let i = 0; i < CONNECT_STEPS.length; i++) if (CONNECT_STEPS[i].codes.includes(code)) return i;
  return -1;
}
function showConnectStages() {
  connectUiActive = true;
  stopTunnelPingLoop();
  const hero = document.querySelector('.home-hero');
  if (hero) hero.classList.add('is-connecting');
  const orb = document.getElementById('statusOrb');
  if (orb) orb.classList.add('connecting');
  const panel = document.getElementById('connectStages');
  if (panel) {
    panel.hidden = false;
    connectStepState = -99;
    const list = document.getElementById('connectSteps');
    if (list) list.innerHTML = CONNECT_STEPS.map((step, i) => `<li data-step="${i}"><span class="step-head"><span class="step-dot">${i + 1}</span><span>${escapeHtml(step.label)}</span></span><span class="step-phase"></span></li>`).join('');
  }
  lastLoggedPhaseCode = '';
  renderConnectStage(-1);
}
function renderConnectStage(index) {
  if (index === connectStepState) return;
  connectStepState = index;
  document.querySelectorAll('#connectSteps li').forEach((li, i) => {
    li.classList.toggle('is-done', i < index);
    li.classList.toggle('is-active', i === index);
    const dot = li.querySelector('.step-dot');
    if (dot) dot.textContent = i < index ? '✓' : '';
  });
  const bar = document.getElementById('connectProgressBar');
  if (bar) bar.style.width = `${Math.max(0, Math.min(100, ((index + 1) / CONNECT_STEPS.length) * 100))}%`;
  if (connectUiActive && index >= 0 && index < CONNECT_STEPS.length) {
    const ct = document.getElementById('connectText');
    if (ct) ct.textContent = `Этап ${index + 1}/${CONNECT_STEPS.length} · ${CONNECT_STEPS[index].label.split(' (')[0]}`;
  }
}
function setConnectStage(code, phaseLabel) {
  const index = connectStepIndexForCode(code);
  if (index < 0) return;
  renderConnectStage(index);
  if (code !== lastLoggedPhaseCode) {
    lastLoggedPhaseCode = code;
    addConnectLog(String(phaseLabel || CONNECT_STEPS[index].label).replace(/^SB-\d+[a-z]?\s*·\s*/, ''), 'phase', code);
  }
  const caption = document.querySelector(`#connectSteps li[data-step="${index}"] .step-phase`);
  if (caption && phaseLabel) caption.textContent = phaseLabel;
  const sub = document.getElementById('statusSub');
  if (sub && connectUiActive && phaseLabel) sub.textContent = phaseLabel;
}
function finishConnectStages(ok) {
  const hero = document.querySelector('.home-hero');
  if (hero) hero.classList.remove('is-connecting');
  const orb = document.getElementById('statusOrb');
  if (orb) orb.classList.remove('connecting');
  const panel = document.getElementById('connectStages');
  connectUiActive = false;
  if (ok) {
    renderConnectStage(CONNECT_STEPS.length);
    setTimeout(() => { if (panel) panel.hidden = true; }, 2200);
  } else if (panel) {
    // Оставляем панель видимой и помечаем упавший этап, чтобы было видно,
    // на чём именно оборвалось подключение; панель пересоберётся при
    // следующей попытке или скроется при отключении.
    const active = document.querySelector('#connectSteps li.is-active');
    if (active) {
      active.classList.remove('is-active');
      active.classList.add('is-failed');
      const dot = active.querySelector('.step-dot');
      if (dot) dot.textContent = '✗';
    }
  }
}

/* --- Обход белых списков: GitHub rule-sets (SagerNet) --- */
const WHITELIST_RULESETS = [
  { tag: 'geoip-ru', url: 'https://raw.githubusercontent.com/SagerNet/sing-geoip/rule-set/geoip-ru.srs' },
  { tag: 'geosite-category-ru', url: 'https://raw.githubusercontent.com/SagerNet/sing-geosite/rule-set/geosite-category-ru.srs' },
  { tag: 'geosite-category-gov-ru', url: 'https://raw.githubusercontent.com/SagerNet/sing-geosite/rule-set/geosite-category-gov-ru.srs' }
];
let whitelistBypassOn = (() => { try { return localStorage.getItem('live-tg-whitelist-bypass') === '1'; } catch { return false; } })();
let whitelistUpdatedAt = (() => { try { return Number(localStorage.getItem('live-tg-whitelist-updated') || 0); } catch { return 0; } })();
function whitelistStateText() {
  if (!whitelistBypassOn) return 'Выключено';
  return whitelistUpdatedAt ? `Включено · списки обновлены ${new Date(whitelistUpdatedAt).toLocaleString('ru-RU', { dateStyle: 'short', timeStyle: 'short' })}` : 'Включено · списки встроены в приложение';
}
function renderWhitelistState() {
  const t = $('#whitelistToggle');
  if (t) {
    t.classList.toggle('on', whitelistBypassOn);
    t.setAttribute('aria-pressed', String(whitelistBypassOn));
  }
  const s = $('#whitelistState'); if (s) s.textContent = whitelistStateText();
  const u = $('#whitelistUpdatedAt');
  if (u) u.textContent = whitelistUpdatedAt ? `Обновлено ${new Date(whitelistUpdatedAt).toLocaleString('ru-RU', { dateStyle: 'short', timeStyle: 'short' })}` : 'Списки ещё не обновлялись вручную';
  syncHomeOverview();
}
function setWhitelistBypass(on, notify) {
  whitelistBypassOn = !!on;
  try { localStorage.setItem('live-tg-whitelist-bypass', whitelistBypassOn ? '1' : '0'); } catch {}
  renderWhitelistState();
  if (notify && typeof showToast === 'function') showToast(whitelistBypassOn ? 'Обход белых списков включён: RU-сервисы пойдут напрямую' : 'Обход белых списков выключен');
}

/* build-82: узел каталога, выбранный для главного экрана */
let activeCatalogNodeId = (() => { try { return localStorage.getItem('live-tg-active-node') || ''; } catch { return ''; } })();
function setActiveCatalogNode(id) {
  activeCatalogNodeId = id || '';
  try { localStorage.setItem('live-tg-active-node', activeCatalogNodeId); } catch {}
  syncHomeRegion();
  updateHomePing();
  try { renderCatalog(); } catch {}
  if (activeCatalogNodeId && typeof showToast === 'function') showToast('Этот узел теперь выбирается на главном экране');
}

/* build-83: профиль — вход по почте / Google / GitHub (локальный профиль
   на устройстве; серверной синхронизации нет, провайдер открывается в
   браузере, после чего имя подтверждается здесь). */
let profileData = (() => { try { return JSON.parse(localStorage.getItem('live-tg-profile-v1') || 'null'); } catch { return null; } })();
let pendingProvider = 'email';
function profileProviderLabel(p) { return p === 'google' ? 'Google' : p === 'github' ? 'GitHub' : p === 'email' ? 'почта' : ''; }
function renderProfile() {
  const letter = profileData && profileData.name ? profileData.name.trim().charAt(0).toUpperCase() : 'P';
  const top = document.getElementById('profileButton'); if (top) top.textContent = letter;
  const av = document.querySelector('.profile .avatar'); if (av) av.textContent = letter;
  const nm = document.querySelector('.profile strong'); if (nm) nm.textContent = profileData && profileData.name ? profileData.name : 'Мой профиль';
  const sub = document.querySelector('.profile span'); if (sub) sub.textContent = profileData ? `Вход: ${profileProviderLabel(profileData.provider)}` : 'Бесплатный план';
  const st = document.getElementById('profileStateText');
  if (st) st.textContent = profileData
    ? `Вы вошли: ${profileData.name}${profileData.email ? ' · ' + profileData.email : ''} (${profileProviderLabel(profileData.provider)})`
    : 'Вы не вошли. Выберите способ входа:';
  const lo = document.getElementById('profileLogout'); if (lo) lo.hidden = !profileData;
}
function openProfileSheet() {
  renderProfile();
  const b = document.getElementById('profileBackdrop');
  if (b) { b.classList.add('open'); b.setAttribute('aria-hidden', 'false'); }
}
function closeProfileSheet() {
  const b = document.getElementById('profileBackdrop');
  if (b) { b.classList.remove('open'); b.setAttribute('aria-hidden', 'true'); }
}
function openProviderAuth(provider) {
  pendingProvider = provider;
  const submit = document.getElementById('profileSubmit');
  if (submit) submit.textContent = provider === 'google' ? 'Войти через Google (подтвердить)' : 'Войти через GitHub (подтвердить)';
  const hint = document.getElementById('profileProviderHint');
  if (hint) { hint.hidden = false; hint.textContent = `Ручной режим: 1) войдите через ${profileProviderLabel(provider)} в открывшемся окне (если видна страница аккаунта — аккаунт уже найден устройством, это и есть вход). 2) Вернитесь в приложение. 3) Укажите имя ниже и нажмите кнопку подтверждения. Для автоматического входа вставьте Client ID в поля ниже — тогда имя и почта подтянутся сами.`; }
  const url = provider === 'google' ? 'https://accounts.google.com/signin' : 'https://github.com/login';
  try {
    if (window.Capacitor?.Plugins?.Browser?.open) window.Capacitor.Plugins.Browser.open({ url });
    else window.open(url, '_blank', 'noopener');
  } catch { window.open(url, '_blank', 'noopener'); }
  showToast('Откроется сайт провайдера — войдите там, затем укажите имя здесь и нажмите кнопку входа');
}
function saveProfile(provider, name, email) {
  profileData = { provider, name: name.trim(), email: (email || '').trim(), ts: Date.now() };
  try { localStorage.setItem('live-tg-profile-v1', JSON.stringify(profileData)); } catch {}
  renderProfile();
}
document.getElementById('profileButton')?.addEventListener('click', openProfileSheet);
document.getElementById('profileClose')?.addEventListener('click', closeProfileSheet);
document.getElementById('profileBackdrop')?.addEventListener('click', event => { if (event.target.id === 'profileBackdrop') closeProfileSheet(); });
/* build-90: настоящий вход через провайдеров.
   Google — OAuth2 + PKCE с loopback-редиректом на 127.0.0.1:8765 (слушатель
   SingBoxVpnPlugin.startOAuthListener); нужен только Client ID типа
   «Desktop app» из Google Cloud Console, секрет не используется и не хранится.
   GitHub — device flow: код на экране, подтверждение на github.com/login/device;
   нужен Client ID OAuth-приложения с включённым Device Flow.
   Без Client ID остаётся ручной режим (openProviderAuth). */
function oauthBase64Url(bytes) {
  let binary = '';
  bytes.forEach(b => { binary += String.fromCharCode(b); });
  return btoa(binary).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}
function oauthRandomBytes(count) {
  const arr = new Uint8Array(count);
  crypto.getRandomValues(arr);
  return arr;
}
let googleOAuthTimer = null;
function stopGoogleOAuth() {
  if (googleOAuthTimer) { clearInterval(googleOAuthTimer); googleOAuthTimer = null; }
  try { singBoxVpn?.stopOAuthListener?.(); } catch {}
}
async function startGoogleOAuth() {
  const clientId = (localStorage.getItem('live-tg-google-client-id') || '').trim();
  if (!clientId || !singBoxVpn?.startOAuthListener) { openProviderAuth('google'); return; }
  stopGoogleOAuth();
  const submit = document.getElementById('profileSubmit');
  if (submit) submit.textContent = 'Войти через Google (подтвердить)';
  try {
    const verifier = oauthBase64Url(oauthRandomBytes(32));
    const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(verifier));
    const challenge = oauthBase64Url(new Uint8Array(digest));
    const state = oauthBase64Url(oauthRandomBytes(16));
    try { localStorage.setItem('live-tg-oauth-verifier', verifier); } catch {}
    await singBoxVpn.startOAuthListener({ port: 8765 });
    const params = new URLSearchParams({
      client_id: clientId,
      redirect_uri: 'http://127.0.0.1:8765/oauth2redirect',
      response_type: 'code',
      scope: 'openid email profile',
      code_challenge: challenge,
      code_challenge_method: 'S256',
      state,
      prompt: 'select_account'
    });
    const hint = document.getElementById('profileProviderHint');
    if (hint) { hint.hidden = false; hint.textContent = 'Войдите через Google в открывшемся окне и выберите аккаунт. После входа браузер покажет страницу «Вход выполнен» — вернитесь в приложение, имя и почта заполнятся сами.'; }
    window.open('https://accounts.google.com/o/oauth2/v2/auth?' + params.toString(), '_blank', 'noopener');
    showToast('Войдите через Google в открывшемся окне — приложение само получит результат');
    let waitedMs = 0;
    googleOAuthTimer = setInterval(async () => {
      waitedMs += 1200;
      try {
        const result = await singBoxVpn.pollOAuth();
        if (result?.error) {
          stopGoogleOAuth();
          showToast('Вход через Google не завершён: ' + result.error);
        } else if (result?.code) {
          stopGoogleOAuth();
          await exchangeGoogleCode(result.code);
        }
      } catch {}
      if (waitedMs > 180000) {
        stopGoogleOAuth();
        showToast('Время ожидания входа через Google истекло — попробуйте ещё раз.');
      }
    }, 1200);
  } catch (error) {
    stopGoogleOAuth();
    showToast('Не удалось начать вход через Google: ' + (error?.message || error));
  }
}
async function exchangeGoogleCode(code) {
  const clientId = (localStorage.getItem('live-tg-google-client-id') || '').trim();
  const verifier = localStorage.getItem('live-tg-oauth-verifier') || '';
  try {
    const tokenResponse = await fetch('https://oauth2.googleapis.com/token', {
      method: 'POST',
      headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
      body: new URLSearchParams({
        code,
        client_id: clientId,
        redirect_uri: 'http://127.0.0.1:8765/oauth2redirect',
        grant_type: 'authorization_code',
        code_verifier: verifier
      })
    });
    const token = await tokenResponse.json();
    if (!token.access_token) throw new Error(token.error_description || token.error || 'Google не вернул access_token');
    const profileResponse = await fetch('https://openidconnect.googleapis.com/v1/userinfo', {
      headers: { Authorization: 'Bearer ' + token.access_token }
    });
    const profile = await profileResponse.json();
    const name = profile.name || profile.email || 'Пользователь Google';
    saveProfile('google', name, profile.email || '');
    renderProfile();
    showToast('Вы вошли через Google: ' + name);
    closeProfileSheet();
  } catch (error) {
    showToast('Не удалось завершить вход через Google (' + (error?.message || error) + '). Введите имя ниже и нажмите «Войти через Google (подтвердить)».');
  }
}
let githubDeviceTimer = null;
function stopGitHubDeviceFlow() {
  if (githubDeviceTimer) { clearInterval(githubDeviceTimer); githubDeviceTimer = null; }
}
async function startGitHubDeviceFlow() {
  const clientId = (localStorage.getItem('live-tg-github-client-id') || '').trim();
  if (!clientId) { openProviderAuth('github'); return; }
  stopGitHubDeviceFlow();
  const submit = document.getElementById('profileSubmit');
  if (submit) submit.textContent = 'Войти через GitHub (подтвердить)';
  try {
    const hint = document.getElementById('profileProviderHint');
    if (hint) { hint.hidden = false; hint.textContent = 'Запрашиваем код устройства у GitHub…'; }
    const codeResponse = await fetch('https://github.com/login/device/code', {
      method: 'POST',
      headers: { Accept: 'application/json', 'Content-Type': 'application/x-www-form-urlencoded' },
      body: new URLSearchParams({ client_id: clientId, scope: 'read:user user:email' })
    });
    const device = await codeResponse.json();
    if (!device.device_code) throw new Error(device.error_description || device.error || 'GitHub не вернул device_code');
    if (hint) hint.textContent = `Введите код ${device.user_code} на странице GitHub (откроется сейчас), затем вернитесь сюда — вход завершится сам. Код действует ${Math.round((device.expires_in || 600) / 60)} мин.`;
    window.open(device.verification_uri || 'https://github.com/login/device', '_blank', 'noopener');
    let intervalMs = Math.max(1, Number(device.interval || 5)) * 1000;
    let waitedMs = 0;
    const maxWaitMs = Math.min(900000, Math.max(60000, Number(device.expires_in || 600) * 1000));
    const poll = async () => {
      waitedMs += intervalMs;
      try {
        const tokenResponse = await fetch('https://github.com/login/oauth/access_token', {
          method: 'POST',
          headers: { Accept: 'application/json', 'Content-Type': 'application/x-www-form-urlencoded' },
          body: new URLSearchParams({
            client_id: clientId,
            device_code: device.device_code,
            grant_type: 'urn:ietf:params:oauth:grant-type:device_code'
          })
        });
        const token = await tokenResponse.json();
        if (token.access_token) {
          stopGitHubDeviceFlow();
          const profileResponse = await fetch('https://api.github.com/user', {
            headers: { Authorization: 'Bearer ' + token.access_token, Accept: 'application/vnd.github+json' }
          });
          const profile = await profileResponse.json();
          const name = profile.name || profile.login || 'Пользователь GitHub';
          saveProfile('github', name, profile.email || '');
          renderProfile();
          showToast('Вы вошли через GitHub: ' + name);
          closeProfileSheet();
          return;
        }
        if (token.error === 'slow_down') intervalMs += 5000;
        else if (token.error && token.error !== 'authorization_pending') {
          stopGitHubDeviceFlow();
          showToast('Вход через GitHub отменён или истёк: ' + (token.error_description || token.error));
        }
      } catch {}
      if (waitedMs > maxWaitMs) {
        stopGitHubDeviceFlow();
        showToast('Время ожидания входа через GitHub истекло — попробуйте ещё раз.');
      }
    };
    githubDeviceTimer = setInterval(poll, intervalMs);
    poll();
  } catch (error) {
    showToast('Не удалось начать вход через GitHub: ' + (error?.message || error));
  }
}
document.getElementById('profileGoogle')?.addEventListener('click', () => startGoogleOAuth());
document.getElementById('profileGithub')?.addEventListener('click', () => startGitHubDeviceFlow());
['googleClientIdInput', 'githubClientIdInput'].forEach(id => {
  const input = document.getElementById(id);
  if (!input) return;
  const key = id === 'googleClientIdInput' ? 'live-tg-google-client-id' : 'live-tg-github-client-id';
  try { input.value = localStorage.getItem(key) || ''; } catch {}
  input.addEventListener('change', () => { try { localStorage.setItem(key, input.value.trim()); } catch {} });
  input.addEventListener('blur', () => { try { localStorage.setItem(key, input.value.trim()); } catch {} });
});
document.getElementById('profileLogout')?.addEventListener('click', () => {
  profileData = null;
  pendingProvider = 'email';
  try { localStorage.removeItem('live-tg-profile-v1'); } catch {}
  const submit = document.getElementById('profileSubmit'); if (submit) submit.textContent = 'Войти по почте';
  renderProfile();
  showToast('Вы вышли из профиля');
});
document.getElementById('profileForm')?.addEventListener('submit', event => {
  event.preventDefault();
  const name = document.getElementById('profileName')?.value || '';
  const email = document.getElementById('profileEmail')?.value || '';
  const err = document.getElementById('profileError');
  if (!name.trim()) { if (err) err.textContent = 'Укажите ваше имя'; return; }
  if (pendingProvider === 'email' && !/^[^@\s]+@[^@\s]+\.[^@\s]+$/.test(email.trim())) { if (err) err.textContent = 'Укажите корректный адрес электронной почты'; return; }
  if (err) err.textContent = '';
  saveProfile(pendingProvider, name, pendingProvider === 'email' ? email : '');
  closeProfileSheet();
  showToast(`Вы вошли: ${profileData.name}`);
});
renderProfile();
/* build-86: демонстрационные «основные» локации удалены — это были
   названия без реальных серверов (ни адреса, ни ключей), подключиться
   по ним было нельзя. Остаются только пользовательские прокси
   (localStorage) и каталог GitHub. */
const baseServers = [];
const stored = (() => { try { return JSON.parse(localStorage.getItem('proxylive-servers') || '[]'); } catch { return []; } })();
let servers = [...baseServers, ...stored];
let selectedId = localStorage.getItem('proxylive-selected') || '';
if (!servers.some(server => server.id === selectedId)) selectedId = servers[0]?.id || '';
let isConnected = false;
let isConnecting = false;
let sortFast = true;
let traffic = 0;
let toastTimer;
let currentView = 'overview';
let navigationDepth = 0;
const $ = selector => document.querySelector(selector);
const selected = () => servers.find(server => server.id === selectedId) || servers[0] || null;

function renderServers() {
  const serverList = $('#serverList');
  const serverCards = $('#serverCards');
  const sorted = [...servers].sort((a, b) => sortFast ? (a.ping ?? Infinity) - (b.ping ?? Infinity) : a.name.localeCompare(b.name, 'ru'));
  if (serverList) serverList.innerHTML = sorted.slice(0, 4).map(server => `
    <div class="server-row ${server.id === selectedId ? 'selected' : ''}" data-server="${escapeAttr(server.id)}" role="button" tabindex="0" aria-label="Выбрать сервер ${escapeHtml(server.name)}">
      <span class="server-flag">${server.flag || '🌐'}</span><div class="server-details"><div class="server-name">${escapeHtml(server.name)}</div><div class="server-subtitle">${escapeHtml(server.country || 'Пользовательский сервер')}${server.tag ? ` · ${server.tag}` : ''}</div></div>
      <span class="server-ping"><span class="ping-bars"><i></i><i></i><i></i><i></i></span>${Number.isFinite(server.ping) ? `${server.ping} мс` : '—'}</span>${server.id === selectedId ? '<span class="selected-tag">ВЫБРАН</span>' : ''}
    </div>`).join('');
  if (serverCards) serverCards.innerHTML = sorted.map(server => `
    <article class="server-card ${server.id === selectedId ? 'selected' : ''} ${server.generated ? 'custom-profile' : ''}" data-server="${escapeAttr(server.id)}">
      <div class="server-card-top"><span class="server-flag">${server.flag || '🌐'}</span><div><div class="server-card-name">${escapeHtml(server.name)}</div><div class="server-card-country">${escapeHtml(server.country || 'Пользовательский сервер')}</div></div><span class="server-card-ping">◉ &nbsp;${Number.isFinite(server.ping) ? `${server.ping} мс` : '—'}</span></div>
      <div class="server-card-bottom"><span><i class="online-dot"></i> ${server.custom ? 'Добавлен вами' : 'Локация'}</span><div class="server-card-actions"><button class="card-select" data-select="${escapeAttr(server.id)}">${server.id === selectedId ? 'Выбран ✓' : 'Выбрать'}</button><button class="card-route" data-route="${escapeAttr(server.id)}">Маршрутизация ↗</button></div></div>
    </article>`).join('');
  if (!servers.length) {
    if (serverList) serverList.innerHTML = '<div class="apps-empty">Своих прокси пока нет. Добавьте прокси ниже или выберите узел из каталога GitHub на этой же вкладке.</div>';
    if (serverCards) serverCards.innerHTML = '<div class="apps-empty">Своих прокси пока нет. Сгенерируйте MTProto-профиль в форме ниже или выберите узел из каталога GitHub.</div>';
  }
  const count = String(servers.length).padStart(2, '0');
  $('#serverCount').textContent = count;
  $('#serverViewCount').textContent = `${servers.length} ${plural(servers.length, 'доступная локация', 'доступные локации', 'доступных локаций')}`;
  const current = selected();
  if (current) {
    $('#selectedFlag').textContent = current.flag || '🌐';
    $('#selectedLocation').textContent = current.name;
    $('#selectedDetails').textContent = `${current.country || 'Пользовательский сервер'} · #${String(servers.indexOf(current) + 1).padStart(2, '0')}`;
  }
  syncHomeRegion();
  $('#latencyValue').textContent = current && Number.isFinite(current.ping) ? current.ping : '—';
  updateHomePing();
  if (!isConnected && !isConnecting) {
    $('#connectText').textContent = current && current.custom ? 'В Telegram' : 'Подключить';
    $('#statusSub').textContent = current && current.custom ? 'Передайте параметры этого прокси в Telegram одним нажатием.' : (current ? 'Выберите сервер и оставайтесь на связи.' : 'Выберите узел в каталоге на вкладке «Серверы».');
  }
  document.querySelectorAll('[data-server]').forEach(el => {
    const choose = () => selectServer(el.dataset.server);
    el.addEventListener('click', event => { if (!event.target.closest('[data-select]')) choose(); });
    el.addEventListener('keydown', event => { if (event.key === 'Enter' || event.key === ' ') { event.preventDefault(); choose(); } });
  });
  document.querySelectorAll('[data-select]').forEach(button => button.addEventListener('click', event => { event.stopPropagation(); selectServer(button.dataset.select); showView('overview'); }));
  document.querySelectorAll('[data-route]').forEach(button => button.addEventListener('click', event => {
    event.stopPropagation();
    openRoutingForServer(button.dataset.route);
  }));
}
function escapeHtml(value) { return String(value).replace(/[&<>"']/g, char => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[char])); }
function escapeAttr(value) { return escapeHtml(value).replace(/`/g, '&#96;'); }
function plural(n, one, few, many) { const x = n % 100; if (x >= 11 && x <= 14) return many; switch (n % 10) { case 1: return one; case 2: case 3: case 4: return few; default: return many; } }
function selectServer(id) {
  if (!servers.some(server => server.id === id)) return;
  selectedId = id;
  localStorage.setItem('proxylive-selected', id);
  if (isConnected) disconnect();
  renderServers();
  showToast(`Выбран сервер: ${selected().name}`);
}
function showView(name, options = {}) {
  if (name === 'catalog' || name === 'generator') name = 'servers';
  if (!document.getElementById(`${name}View`)) name = 'overview';
  if (name !== currentView && options.pushHistory !== false) {
    try {
      const nextIndex = navigationDepth + 1;
      history.pushState({ proxyliveView: name, proxyliveIndex: nextIndex }, '', `${location.pathname}${location.search}#${name}`);
      navigationDepth = nextIndex;
    } catch {}
  }
  currentView = name;
  document.querySelectorAll('.view').forEach(view => {
    const active = view.id === `${name}View`;
    view.classList.toggle('active', active);
    view.style.display = active ? 'block' : 'none';
  });
  document.querySelectorAll('.nav-item').forEach(button => {
    const isActive = button.dataset.view === name || (button.dataset.view === 'servers' && (name === 'catalog' || name === 'generator'));
    button.classList.toggle('active', isActive);
  });
  const labels = { overview: 'Главная', servers: 'Серверы', generator: 'Серверы', catalog: 'Серверы', guide: 'Инструкция', routing: 'Маршрут', notifications: 'Оповещения', log: 'Лог', settings: 'Настройки' };
  $('#pageCrumb').textContent = labels[name] || 'Обзор';
  $('#backButton').classList.toggle('visible', name !== 'overview');
  $('#backButton').setAttribute('aria-hidden', String(name === 'overview'));
  if (name === 'catalog' || name === 'generator') name = 'servers';
  if (name === 'servers') openCatalog();
  if (name === 'routing') { try { renderInstalledApps(); if (!installedApps.length && nativeVpn) refreshInstalledApps(); } catch {} }
  syncHomeOverview();
  if (name === 'notifications') renderNotifications();
  if (name === 'log') renderConnectLog();
  window.scrollTo({ top: 0, behavior: 'smooth' });
}
function setConnectionState(state) {
  isConnected = state === 'connected';
  isConnecting = state === 'connecting';
  const orb = $('#statusOrb');
  const button = $('#connectButton');
  orb.classList.toggle('connected', isConnected);
  orb.classList.toggle('connecting', isConnecting);
  button.classList.toggle('is-connected', isConnected);
  if (isConnecting) {
    $('#statusKicker').textContent = 'УСТАНАВЛИВАЕМ СОЕДИНЕНИЕ';
    $('#statusTitle').textContent = 'Подключаемся…';
    $('#statusSub').textContent = `Проверяем маршрут через ${selected()?.name || 'выбранный сервер'}.`;
    $('#connectText').textContent = 'Подключение';
    button.disabled = true;
  } else if (isConnected) {
    $('#statusKicker').textContent = 'СОЕДИНЕНИЕ АКТИВНО · ДЕМО';
    $('#statusTitle').textContent = 'Вы на связи';
    $('#statusSub').textContent = `Сессия через ${selected()?.name || 'выбранный узел'}.`;
    $('#connectText').textContent = 'Отключить';
    button.disabled = false;
  } else {
    $('#statusKicker').textContent = 'СОЕДИНЕНИЕ НЕ АКТИВНО';
    $('#statusTitle').textContent = 'Готовы подключиться?';
    $('#statusSub').textContent = 'Выберите сервер и оставайтесь на связи.';
    $('#connectText').textContent = selected()?.custom ? 'В Telegram' : 'Подключить';
    button.disabled = false;
  }
}
function connect() {
  /* build-81: demo-соединение тоже должно выключаться кнопкой, как native. */
  setConnectionState('connecting');
  window.setTimeout(() => {
    if (!isConnecting) return;
    setConnectionState('connected');
    showToast('Демо-соединение активно');
    const started = Date.now();
    const interval = window.setInterval(() => {
      if (!isConnected) { window.clearInterval(interval); return; }
      traffic = Math.min(99, Math.floor((Date.now() - started) / 30000));
      $('#trafficValue').textContent = String(traffic);
      $('#chartTotal').innerHTML = `${traffic} <small>МБ</small>`;
    }, 3000);
  }, 1150);
}
function disconnect() { setConnectionState('disconnected'); }
/* ================= Оповещения: постоянный журнал ошибок =================
   Раньше любая ошибка показывалась одним зелёным тостом на 2,5 секунды
   (showToast ниже) и бесследно исчезала — как SB-021 на запуске sing-box.
   Теперь событие сначала пишется в журнал (localStorage), уже потом
   дублируется тостом. Ошибки тост не прячет сам: он висит до нажатия
   «Оповещения →» или закрытия. Вся кодовая база уведомляет через
   notifyUser()/reportError(), а не голым showToast(). */
const NOTIF_KEY = 'proxylive-notifications-v1';
const NOTIF_SEVERITIES = {
  error: { icon: '✕', label: 'Ошибка' },
  warning: { icon: '!', label: 'Предупреждение' },
  success: { icon: '✓', label: 'Успешно' },
  info: { icon: 'i', label: 'Информация' }
};
/* Фазы запуска libbox из SingBoxVpnService.publishPhase(). */
const SB_PHASE_LABELS = {
  'SB-000': 'Запуск службы sing-box', 'SB-010': 'Проверка каталогов библиотеки sing-box',
  'SB-021': 'Создание объекта параметров libbox', 'SB-022': 'Передача базового каталога libbox',
  'SB-023': 'Передача рабочего каталога libbox', 'SB-024': 'Передача временного каталога libbox',
  'SB-025': 'Настройка буфера журналов libbox', 'SB-026': 'Настройка режима отладки libbox',
  'SB-029': 'Встроенные rule-set белых списков', 'SB-030': 'Вызов libbox.setup', 'SB-040': 'Библиотека sing-box готова',
  'SB-050': 'Подготовка CommandServer', 'SB-060': 'Запуск CommandServer',
  'SB-070': 'Проверка профиля и запуск VPN-интерфейса', 'SB-080': 'Чтение параметров TUN от libbox',
  'SB-090': 'Создание Android VPN-интерфейса'
};
let notifications = (() => {
  try {
    const parsed = JSON.parse(localStorage.getItem(NOTIF_KEY) || '[]');
    return Array.isArray(parsed) ? parsed.filter(entry => entry && entry.ts) : [];
  } catch { return []; }
})();
let notifFilter = 'all';
const notifExpanded = new Set();
let toastEntryId = null;

function saveNotifications() {
  notifications = notifications.slice(0, 200);
  try { localStorage.setItem(NOTIF_KEY, JSON.stringify(notifications)); } catch {}
}
function parseSbCode(message) {
  const matches = String(message || '').match(/SB-(?!ERR\b)\d{3}/g) || [];
  return matches.length ? matches[matches.length - 1] : null;
}
function parseSbStage(message, code) {
  const fromMessage = String(message || '').match(/SB-\d{3}\s*·\s*([^.·]+)/);
  if (fromMessage && !/^\s*(IllegalState|Runtime|Exception)/i.test(fromMessage[1])) return fromMessage[1].trim();
  return code ? (SB_PHASE_LABELS[code] || null) : null;
}
function notifyUser(input = {}) {
  const severity = NOTIF_SEVERITIES[input.severity] ? input.severity : 'info';
  const now = Date.now();
  const code = input.code || parseSbCode(input.message);
  const stage = input.stage || parseSbStage(input.message, code);
  const message = String(input.message || '');
  const existing = notifications.find(entry => entry.severity === severity && (entry.code || null) === code &&
    entry.message === message && (now - entry.ts) < 60000);
  let entry;
  if (existing) {
    existing.repeat = (existing.repeat || 1) + 1;
    existing.ts = now;
    existing.read = false;
    if (input.details) existing.details = { ...(existing.details || {}), ...input.details };
    entry = existing;
  } else {
    entry = {
      id: `n${now.toString(36)}${Math.random().toString(36).slice(2, 8)}`,
      ts: now, severity, code, stage,
      title: input.title || NOTIF_SEVERITIES[severity].label,
      message, source: input.source || 'app',
      read: !!input.read, repeat: 1, details: input.details || {}
    };
    notifications.unshift(entry);
  }
  saveNotifications();
  renderNotifBadges();
  if (currentView === 'notifications') renderNotifications();
  if (input.toast !== false) {
    showToast(entry.message || entry.title, {
      severity,
      icon: NOTIF_SEVERITIES[severity].icon,
      entryId: entry.id,
      sticky: severity === 'error',
      duration: severity === 'warning' ? 8000 : 3500
    });
  }
  return entry;
}
function reportError(error, fallbackTitle, source = 'app', details = {}) {
  const message = (error && error.message) || String(error || fallbackTitle || 'Неизвестная ошибка');
  const code = parseSbCode(message);
  const entryDetails = { ...details };
  if (code && !entryDetails['Код'] && SB_PHASE_LABELS[code]) entryDetails['Этап libbox'] = SB_PHASE_LABELS[code];
  return notifyUser({
    severity: 'error',
    title: fallbackTitle || 'Ошибка',
    message, code, source, details: entryDetails
  });
}
window.ProxyliveNotifications = {
  notify: notifyUser,
  reportError,
  open: entryId => { showView('notifications'); if (entryId) setTimeout(() => highlightNotification(entryId), 60); },
  list: () => notifications.slice()
};
function showToast(text, options = {}) {
  const toast = $('#toast');
  if (!toast) return;
  const severity = NOTIF_SEVERITIES[options.severity] ? options.severity : 'success';
  toastEntryId = options.entryId || null;
  if ($('#toastText')) $('#toastText').textContent = text;
  if ($('#toastIcon')) $('#toastIcon').textContent = options.icon || NOTIF_SEVERITIES[severity].icon;
  const openButton = $('#toastOpen');
  if (openButton) openButton.hidden = !toastEntryId;
  toast.className = `toast show sev-${severity}`;
  clearTimeout(toastTimer);
  if (!options.sticky) {
    toastTimer = setTimeout(() => { toast.classList.remove('show'); toastEntryId = null; }, options.duration || 2500);
  }
}
function hideToast() { clearTimeout(toastTimer); const toast = $('#toast'); if (toast) toast.classList.remove('show'); toastEntryId = null; }
function renderNotifBadges() {
  const unread = notifications.filter(entry => !entry.read).length;
  [['#navNotifBadge'], ['#bellNotifBadge']].forEach(([selector]) => {
    const badge = $(selector);
    if (!badge) return;
    badge.hidden = unread === 0;
    badge.textContent = unread > 99 ? '99+' : String(unread);
  });
  const bell = $('#notifications');
  if (bell) bell.setAttribute('aria-label', unread ? `Оповещения, непрочитанных: ${unread}` : 'Оповещения');
}
function formatNotifTime(ts) {
  const date = new Date(ts);
  const diffMin = Math.floor((Date.now() - ts) / 60000);
  if (diffMin < 1) return 'только что';
  if (diffMin < 60) return `${diffMin} мин назад`;
  const hhmm = `${String(date.getHours()).padStart(2, '0')}:${String(date.getMinutes()).padStart(2, '0')}`;
  return date.toDateString() === new Date().toDateString() ? `сегодня, ${hhmm}` : `${date.toLocaleDateString('ru-RU')}, ${hhmm}`;
}
function notifDiagnosticReport() {
  const lines = ['Live-TG-Proxy — отчёт для диагностики', `Сформировано: ${new Date().toLocaleString('ru-RU')}`, ''];
  notifications.slice(0, 30).forEach((entry, index) => {
    lines.push(`${index + 1}. [${entry.severity.toUpperCase()}]${entry.code ? ` ${entry.code}` : ''}${entry.stage ? ` · ${entry.stage}` : ''} · ${new Date(entry.ts).toLocaleString('ru-RU')}${entry.repeat > 1 ? ` · повторено x${entry.repeat}` : ''}`);
    lines.push(`   ${entry.title}${entry.message ? ` — ${entry.message}` : ''}`);
    Object.entries(entry.details || {}).forEach(([key, value]) => lines.push(`   ${key}: ${value}`));
    lines.push('');
  });
  return lines.join('\n');
}
function highlightNotification(id) {
  const card = document.querySelector(`[data-notif-id="${id}"]`);
  if (!card) return;
  card.scrollIntoView({ behavior: 'smooth', block: 'center' });
  card.classList.add('highlight');
  setTimeout(() => card.classList.remove('highlight'), 1800);
}
function renderNotifications() {
  const totalEl = $('#notifStatTotal');
  if (!totalEl) return;
  const unread = notifications.filter(entry => !entry.read).length;
  const errors = notifications.filter(entry => entry.severity === 'error').length;
  totalEl.textContent = notifications.length;
  $('#notifStatUnread').textContent = unread;
  $('#notifStatErrors').textContent = errors;

  const counts = { all: notifications.length, unread };
  notifications.forEach(entry => { counts[entry.severity] = (counts[entry.severity] || 0) + 1; });
  const filters = [
    ['all', 'Все'], ['error', 'Ошибки'], ['warning', 'Предупреждения'],
    ['success', 'Успех'], ['info', 'Инфо'], ['unread', 'Непрочитанные']
  ];
  $('#notifFilters').innerHTML = filters.map(([key, label]) =>
    `<button type="button" class="notif-fchip${notifFilter === key ? ' active' : ''}" data-notif-filter="${key}">${label}<span class="cnt">${counts[key] || 0}</span></button>`).join('');
  document.querySelectorAll('[data-notif-filter]').forEach(button => button.addEventListener('click', () => {
    notifFilter = button.dataset.notifFilter;
    renderNotifications();
  }));

  const query = ($('#notifSearch')?.value || '').trim().toLowerCase();
  const shown = notifications.filter(entry => {
    if (notifFilter === 'unread' && entry.read) return false;
    if (notifFilter !== 'all' && notifFilter !== 'unread' && entry.severity !== notifFilter) return false;
    if (!query) return true;
    return [entry.code, entry.stage, entry.title, entry.message, entry.source].join(' ').toLowerCase().includes(query);
  });

  $('#notifEmpty').hidden = shown.length !== 0;
  $('#notifList').innerHTML = shown.map(entry => {
    const sev = NOTIF_SEVERITIES[entry.severity] || NOTIF_SEVERITIES.info;
    const detailRows = [
      entry.code ? `<dt>Код</dt><dd>${escapeHtml(entry.code)}</dd>` : '',
      entry.stage ? `<dt>Этап</dt><dd>${escapeHtml(entry.stage)}</dd>` : '',
      `<dt>Источник</dt><dd>${escapeHtml(entry.source || 'app')}</dd>`,
      ...Object.entries(entry.details || {}).map(([key, value]) => `<dt>${escapeHtml(key)}</dt><dd>${escapeHtml(value)}</dd>`)
    ].join('');
    return `<article class="notif-card sev-${escapeAttr(entry.severity)}${entry.read ? ' is-read' : ''}" data-notif-id="${escapeAttr(entry.id)}">
      <div class="notif-head" data-notif-toggle="${escapeAttr(entry.id)}">
        <span class="notif-ico">${escapeHtml(sev.icon)}</span>
        <div class="notif-main">
          <div class="notif-title-row"><span class="notif-title">${escapeHtml(entry.title)}</span>${entry.code ? `<span class="notif-code${entry.severity === 'error' ? '' : ' plain'}">${escapeHtml(entry.code)}</span>` : ''}${entry.repeat > 1 ? `<span class="notif-repeat">повтор ×${entry.repeat}</span>` : ''}<span class="notif-time">${escapeHtml(formatNotifTime(entry.ts))}</span></div>
          ${entry.message ? `<p class="notif-msg">${escapeHtml(entry.message)}</p>` : ''}
          <div class="notif-meta">${escapeHtml(sev.label)}${entry.stage ? ` · ${escapeHtml(entry.stage)}` : ''} · ${escapeHtml(entry.source || 'app')}</div>
        </div>
        ${entry.read ? '' : '<span class="notif-unread" title="Непрочитано"></span>'}
      </div>
      <div class="notif-row-actions">
        <button type="button" data-notif-toggle="${escapeAttr(entry.id)}">Подробнее</button>
        ${entry.code ? `<button type="button" data-notif-copycode="${escapeAttr(entry.code)}">Копировать код</button>` : ''}
        <button type="button" class="ghost" data-notif-delete="${escapeAttr(entry.id)}">Удалить</button>
      </div>
      <div class="notif-details" ${notifExpanded.has(entry.id) ? '' : 'hidden'}><dl>${detailRows}</dl></div>
    </article>`;
  }).join('');

  document.querySelectorAll('[data-notif-toggle]').forEach(el => el.addEventListener('click', () => {
    const id = el.dataset.notifToggle;
    if (notifExpanded.has(id)) notifExpanded.delete(id); else notifExpanded.add(id);
    const entry = notifications.find(item => item.id === id);
    if (entry && !entry.read) { entry.read = true; saveNotifications(); renderNotifBadges(); }
    renderNotifications();
  }));
  document.querySelectorAll('[data-notif-copycode]').forEach(button => button.addEventListener('click', async event => {
    event.stopPropagation();
    try { await navigator.clipboard.writeText(button.dataset.notifCopycode); showToast(`Код ${button.dataset.notifCopycode} скопирован`, { severity: 'success' }); }
    catch { showToast('Браузер не разрешил доступ к буферу обмена', { severity: 'warning', icon: '!' }); }
  }));
  document.querySelectorAll('[data-notif-delete]').forEach(button => button.addEventListener('click', () => {
    notifications = notifications.filter(entry => entry.id !== button.dataset.notifDelete);
    notifExpanded.delete(button.dataset.notifDelete);
    saveNotifications(); renderNotifBadges(); renderNotifications();
  }));
}
/* Привязка управления журналом и кнопки тоста (DOM уже разобран: скрипт в конце body). */
$('#toastOpen')?.addEventListener('click', () => {
  const id = toastEntryId;
  hideToast();
  showView('notifications');
  if (id) setTimeout(() => highlightNotification(id), 80);
});
$('#notifSearch')?.addEventListener('input', renderNotifications);
$('#notifMarkAll')?.addEventListener('click', () => {
  const unread = notifications.filter(entry => !entry.read);
  if (!unread.length) { showToast('Непрочитанных оповещений нет', { severity: 'info', icon: 'i' }); return; }
  unread.forEach(entry => { entry.read = true; });
  saveNotifications(); renderNotifBadges(); renderNotifications();
  showToast(`Отмечено прочитанными: ${unread.length}`, { severity: 'success' });
});
$('#notifClearRead')?.addEventListener('click', () => {
  const before = notifications.length;
  notifications = notifications.filter(entry => !entry.read);
  saveNotifications(); renderNotifBadges(); renderNotifications();
  showToast(`Очищено прочитанных: ${before - notifications.length}`, { severity: 'info', icon: 'i' });
});
$('#notifTest')?.addEventListener('click', () => notifyUser({
  severity: 'warning', code: 'TEST-001', stage: 'Проверка журнала',
  title: 'Тестовое оповещение',
  message: 'Журнал работает: это предупреждение сохранилось во вкладке, отмечено непрочитанным и подсвечивается бейджем.',
  source: 'ui-test'
}));
$('#notifCopyReport')?.addEventListener('click', async () => {
  try { await navigator.clipboard.writeText(notifDiagnosticReport()); showToast('Отчёт для диагностики скопирован', { severity: 'success' }); }
  catch { showToast('Браузер не разрешил доступ к буферу обмена', { severity: 'warning', icon: '!' }); }
});
/* Необработанные ошибки тоже попадают в журнал, а не теряются в консоли. */
let lastRuntimeError = '';
let lastRuntimeAt = 0;
function reportRuntimeError(message, details = {}) {
  const now = Date.now();
  if (message === lastRuntimeError && now - lastRuntimeAt < 5000) return;
  lastRuntimeError = message; lastRuntimeAt = now;
  reportError(new Error(message), 'Необработанная ошибка', 'runtime', details);
}
window.addEventListener('error', event => { if (event.message) reportRuntimeError(event.message, { Файл: event.filename || location.pathname }); });
window.addEventListener('unhandledrejection', event => reportRuntimeError((event.reason && event.reason.message) || String(event.reason || 'Неизвестная ошибка')));
renderNotifBadges();
function openModal() { $('#modalBackdrop').classList.add('open'); $('#modalBackdrop').setAttribute('aria-hidden', 'false'); setTimeout(() => $('#proxyLink').focus(), 80); }
function closeModal() { $('#modalBackdrop').classList.remove('open'); $('#modalBackdrop').setAttribute('aria-hidden', 'true'); $('#formError').textContent = ''; }
function parseProxyLink(raw) {
  const value = raw.trim();
  if (!value) return null;
  try {
    const url = new URL(value.replace(/^tg:/, 'https:'));
    const params = url.searchParams;
    if (!params.has('server') && !params.has('host')) return null;
    return { host: params.get('server') || params.get('host') || '', port: params.get('port') || '', secret: params.get('secret') || '', name: params.get('name') || '' };
  } catch { return null; }
}

renderServers();
$('#connectButton').addEventListener('click', () => {
  if (nativeVpn) {
    if (routeVpnActive) { disconnectNativeVpn(); return; }
    if (activeCatalogNodeId) { connectCatalogNode(activeCatalogNodeId); return; }
    if (vpnProfiles[selectedId] && currentRouteApps().length) connectNativeVpn(selectedId);
    else openRoutingForServer(selectedId);
    return;
  }
  if (isConnected || isConnecting) return disconnect();
  const server = selected();
  if (!server) { showView('servers'); showToast('Сначала выберите узел в каталоге или добавьте свой прокси'); return; }
  if (server.custom) {
    const params = new URLSearchParams({ server: server.host, port: server.port, secret: server.secret });
    const telegramUrl = `https://t.me/proxy?${params.toString()}`;
    const nativeTelegramUrl = `tg://proxy?${params.toString()}`;
    if (window.Telegram?.WebApp?.openTelegramLink) window.Telegram.WebApp.openTelegramLink(telegramUrl);
    else if (window.Capacitor?.isNativePlatform?.()) window.location.href = nativeTelegramUrl;
    else window.open(telegramUrl, '_blank', 'noopener,noreferrer');
    showToast('Открываем ссылку прокси в Telegram');
    return;
  }
  connect();
});
try { history.replaceState({ proxyliveView: 'overview', proxyliveIndex: 0 }, '', `${location.pathname}${location.search}${location.hash}`); } catch {}
window.addEventListener('popstate', event => {
  navigationDepth = Math.max(0, Number(event.state?.proxyliveIndex) || 0);
  showView(event.state?.proxyliveView || 'overview', { pushHistory: false });
});
$('#backButton').addEventListener('click', () => {
  if (navigationDepth > 0) history.back();
  else showView('overview', { pushHistory: false });
});
document.querySelectorAll('.nav-item').forEach(button => button.addEventListener('click', () => showView(button.dataset.view)));
document.querySelectorAll('[data-goto]').forEach(button => button.addEventListener('click', () => showView(button.dataset.goto)));
$('#chooseServer').addEventListener('click', () => showView('servers'));
$('#autoSelect').addEventListener('click', () => { const fastest = [...servers].sort((a, b) => (a.ping ?? Infinity) - (b.ping ?? Infinity))[0]; if (fastest) selectServer(fastest.id); else { showView('servers'); showToast('Своих прокси пока нет — выберите узел из каталога GitHub'); } });
$('#sortServers').addEventListener('click', event => { sortFast = !sortFast; event.currentTarget.innerHTML = sortFast ? 'Сначала быстрые <span>⌄</span>' : 'По названию <span>⌄</span>'; renderServers(); });
$('#quickAdd')?.addEventListener('click', openModal);
$('#addServer').addEventListener('click', openModal);
$('#modalClose').addEventListener('click', closeModal);
$('#modalBackdrop').addEventListener('click', event => { if (event.target === $('#modalBackdrop')) closeModal(); });
document.addEventListener('keydown', event => { if (event.key === 'Escape') closeModal(); });
$('#proxyLink').addEventListener('input', event => {
  const parsed = parseProxyLink(event.target.value);
  if (parsed) {
    $('#proxyHost').value = parsed.host;
    $('#proxyPort').value = parsed.port;
    $('#proxySecret').value = parsed.secret;
    if (parsed.name) $('#proxyName').value = parsed.name;
    $('#formError').textContent = '';
  }
});
$('#proxyForm').addEventListener('submit', event => {
  event.preventDefault();
  const host = $('#proxyHost').value.trim();
  const port = $('#proxyPort').value.trim();
  const secret = $('#proxySecret').value.trim();
  const name = $('#proxyName').value.trim() || host;
  const location = $('#proxyLocation').value.trim() || 'Пользовательский сервер';
  const error = $('#formError');
  if (!host || !port || !secret) { error.textContent = 'Укажите адрес, порт и секрет MTProto-прокси.'; return; }
  if (!/^\d{1,5}$/.test(port) || Number(port) < 1 || Number(port) > 65535) { error.textContent = 'Порт должен быть числом от 1 до 65535.'; return; }
  if (secret.length < 8) { error.textContent = 'Проверьте секрет прокси — он выглядит слишком коротким.'; return; }
  const custom = { id: `custom-${Date.now()}`, name, country: location, flag: '🌐', ping: null, host, port, secret, custom: true };
  servers.push(custom);
  try { localStorage.setItem('proxylive-servers', JSON.stringify(servers.filter(server => server.custom))); }
  catch { error.textContent = 'Не удалось сохранить в браузере. Возможно, хранилище заполнено.'; servers.pop(); return; }
  selectedId = custom.id;
  localStorage.setItem('proxylive-selected', selectedId);
  renderServers();
  closeModal();
  $('#proxyForm').reset();
  showView('overview');
  showToast('Прокси добавлен в демо-интерфейс');
});
document.querySelectorAll('.toggle:not(#whitelistToggle):not(#densityToggle)').forEach(toggle => toggle.addEventListener('click', () => {
  const isOn = toggle.classList.toggle('on');
  toggle.setAttribute('aria-pressed', String(isOn));
  showToast(isOn ? 'Настройка включена' : 'Настройка отключена');
}));
  $('#helpButton').addEventListener('click', () => showView('guide'));
$('#notifications').addEventListener('click', () => showView('notifications'));
/* build-81: обработчики [data-goto]/chooseServer/quickAdd зарегистрированы выше один раз; здесь только UI обхода белых списков. */
(function initWhitelistUi() {
  const t = document.getElementById('whitelistToggle');
  t?.addEventListener('click', () => setWhitelistBypass(!whitelistBypassOn, true));
  document.getElementById('whitelistUpdate')?.addEventListener('click', () => {
    if (!whitelistBypassOn) setWhitelistBypass(true, false);
    whitelistUpdatedAt = Date.now();
    try { localStorage.setItem('live-tg-whitelist-updated', String(whitelistUpdatedAt)); } catch {}
    renderWhitelistState();
    if (typeof showToast === 'function') showToast('Списки белых списков встроены в приложение (rule-sets с GitHub на момент сборки)');
  });
  renderWhitelistState();
})();
document.querySelector('.more-button')?.addEventListener('click', () => { if (typeof openProfileSheet === 'function') openProfileSheet(); else showToast('Профиль: бесплатный план'); });
document.querySelector('.dots').addEventListener('click', () => showToast('Статистика сбрасывается ежедневно'));

// Appearance is stored independently from proxy/server configuration.
function setTheme(theme) {
  const allowed = ['violet', 'ocean', 'rose', 'forest', 'amber', 'ice'];
  if (!allowed.includes(theme)) theme = 'violet';
  document.documentElement.dataset.theme = theme;
  localStorage.setItem('live-tg-proxy-theme', theme);
  document.querySelectorAll('[data-theme-option]').forEach(button => button.classList.toggle('selected', button.dataset.themeOption === theme));
}
function setWallpaper(dataUrl) {
  if (dataUrl) {
    document.body.classList.add('has-wallpaper');
    document.body.style.setProperty('--wallpaper-image', `url("${dataUrl}")`);
    $('#wallpaperPreview').style.backgroundImage = `linear-gradient(#080a10aa,#080a10aa),url("${dataUrl}")`;
    $('#wallpaperPreview').classList.add('has-preview');
    $('#wallpaperPreview').innerHTML = '<span>Ваши обои применены</span>';
    $('#wallpaperStatus').textContent = 'Обои включены';
    $('#removeWallpaper').disabled = false;
  } else {
    document.body.classList.remove('has-wallpaper');
    document.body.style.removeProperty('--wallpaper-image');
    $('#wallpaperPreview').style.backgroundImage = '';
    $('#wallpaperPreview').classList.remove('has-preview');
    $('#wallpaperPreview').innerHTML = '<span>Предпросмотр появится здесь</span>';
    $('#wallpaperStatus').textContent = 'Не выбраны';
    $('#removeWallpaper').disabled = true;
  }
}
setTheme(localStorage.getItem('live-tg-proxy-theme') || 'violet');
try { setWallpaper(localStorage.getItem('live-tg-wallpaper')); } catch { setWallpaper(null); }
document.querySelectorAll('[data-theme-option]').forEach(button => button.addEventListener('click', () => {
  setTheme(button.dataset.themeOption);
  showToast(`Стиль «${button.querySelector('strong').textContent}» применён`);
}));
$('#wallpaperInput').addEventListener('change', event => {
  const file = event.target.files?.[0];
  if (!file) return;
  if (!file.type.startsWith('image/')) { showToast('Выберите файл изображения'); event.target.value = ''; return; }
  if (file.size > 10 * 1024 * 1024) { showToast('Файл слишком большой — максимум 10 МБ'); event.target.value = ''; return; }
  const image = new Image();
  const objectUrl = URL.createObjectURL(file);
  image.onload = () => {
    const scale = Math.min(1, 1440 / Math.max(image.width, image.height));
    const canvas = document.createElement('canvas');
    canvas.width = Math.max(1, Math.round(image.width * scale));
    canvas.height = Math.max(1, Math.round(image.height * scale));
    const context = canvas.getContext('2d');
    context.fillStyle = '#10121b';
    context.fillRect(0, 0, canvas.width, canvas.height);
    context.drawImage(image, 0, 0, canvas.width, canvas.height);
    URL.revokeObjectURL(objectUrl);
    const dataUrl = canvas.toDataURL('image/jpeg', 0.76);
    try {
      localStorage.setItem('live-tg-wallpaper', dataUrl);
      setWallpaper(dataUrl);
      showToast('Обои сохранены на этом устройстве');
    } catch {
      showToast('Не удалось сохранить изображение. Попробуйте файл поменьше.');
    }
    event.target.value = '';
  };
  image.onerror = () => { URL.revokeObjectURL(objectUrl); showToast('Не удалось прочитать изображение'); event.target.value = ''; };
  image.src = objectUrl;
});
$('#removeWallpaper').addEventListener('click', () => {
  localStorage.removeItem('live-tg-wallpaper');
  setWallpaper(null);
  showToast('Обои убраны');
});

// A generated secret is only useful after the user deploys a matching MTProxy server.
let generatedProfile = null;
function randomMtprotoSecret() {
  const bytes = new Uint8Array(16);
  if (!window.crypto?.getRandomValues) throw new Error('Secure random generator unavailable');
  window.crypto.getRandomValues(bytes);
  return [...bytes].map(value => value.toString(16).padStart(2, '0')).join('');
}
function telegramProxyLink(host, port, secret) {
  const params = new URLSearchParams({ server: host, port: String(port), secret });
  return `https://t.me/proxy?${params.toString()}`;
}
$('#generatorForm').addEventListener('submit', event => {
  event.preventDefault();
  const host = $('#generatorHost').value.trim();
  const port = $('#generatorPort').value.trim();
  const name = $('#generatorName').value.trim() || 'Мой прокси';
  const error = $('#generatorError');
  error.textContent = '';
  if (!host || host.length > 253 || !/^[A-Za-z0-9.:[\]-]+$/.test(host)) {
    error.textContent = 'Введите домен или IP-адрес без протокола и пути.';
    return;
  }
  if (!/^\d{1,5}$/.test(port) || Number(port) < 1 || Number(port) > 65535) {
    error.textContent = 'Порт должен быть числом от 1 до 65535.';
    return;
  }
  let secret;
  try { secret = randomMtprotoSecret(); }
  catch { error.textContent = 'Генератор случайных ключей недоступен в этой среде.'; return; }
  const telegramLink = telegramProxyLink(host, port, secret);
  const dockerCommand = `docker run -d --name live-tg-proxy --restart unless-stopped -p ${port}:${port} -e SECRET=${secret} -e PORT=${port} telegrammessenger/proxy:latest`;
  generatedProfile = { id: `generated-${Date.now()}`, name, country: 'Свой VPS', flag: '🛡️', ping: null, host, port, secret, custom: true, generated: true };
  $('#generatedSecret').textContent = secret;
  $('#generatedTelegramLink').value = telegramLink;
  $('#deployCommand').value = dockerCommand;
  $('#generatorOutput').classList.add('visible');
  showToast('Конфигурация MTProto подготовлена');
});
async function copyValue(id) {
  const element = document.getElementById(id);
  const value = element.value ?? element.textContent;
  try {
    await navigator.clipboard.writeText(value);
  } catch {
    const helper = document.createElement('textarea');
    helper.value = value;
    helper.style.position = 'fixed';
    helper.style.opacity = '0';
    document.body.appendChild(helper);
    helper.select();
    const copied = document.execCommand('copy');
    helper.remove();
    if (!copied) { showToast('Не удалось скопировать'); return; }
  }
  showToast('Скопировано в буфер обмена');
}
document.querySelectorAll('[data-copy]').forEach(button => button.addEventListener('click', () => copyValue(button.dataset.copy)));
$('#saveGeneratedProxy').addEventListener('click', () => {
  if (!generatedProfile) return;
  const duplicate = servers.find(server => server.custom && server.host === generatedProfile.host && server.port === generatedProfile.port && server.secret === generatedProfile.secret);
  if (duplicate) { selectServer(duplicate.id); showView('servers'); return; }
  servers.push(generatedProfile);
  try { localStorage.setItem('proxylive-servers', JSON.stringify(servers.filter(server => server.custom))); }
  catch { servers.pop(); showToast('Не удалось сохранить профиль — проверьте память устройства'); return; }
  selectedId = generatedProfile.id;
  localStorage.setItem('proxylive-selected', selectedId);
  renderServers();
  showView('servers');
  document.getElementById('serverCards')?.scrollIntoView({ behavior: 'smooth', block: 'start' });
  showToast('Профиль сохранён в списке серверов');
});
$('#openGeneratedTelegram').addEventListener('click', () => {
  if (!generatedProfile) return;
  const link = telegramProxyLink(generatedProfile.host, generatedProfile.port, generatedProfile.secret);
  const params = new URLSearchParams({ server: generatedProfile.host, port: generatedProfile.port, secret: generatedProfile.secret });
  if (window.Telegram?.WebApp?.openTelegramLink) window.Telegram.WebApp.openTelegramLink(link);
  else if (window.Capacitor?.isNativePlatform?.()) window.location.href = `tg://proxy?${params.toString()}`;
  else window.open(link, '_blank', 'noopener,noreferrer');
});

// Android-only WireGuard integration. Profile contents never enter browser storage.
const nativeVpn = window.Capacitor?.Plugins?.WireGuardVpn || null;
const singBoxVpn = window.Capacitor?.Plugins?.SingBoxVpn || null;
let activeVpnEngine = 'wireguard';
let installedApps = [];
let vpnProfiles = {};
let routeVpnActive = false;
function loadAppSelections() {
  try { return JSON.parse(localStorage.getItem('live-tg-vpn-apps') || '{}'); } catch { return {}; }
}
let appSelections = loadAppSelections();
function currentRouteServer() { return $('#routeServer')?.value || selectedId; }
function currentRouteApps() { return appSelections[currentRouteServer()] || []; }
function persistAppSelections() {
  try { localStorage.setItem('live-tg-vpn-apps', JSON.stringify(appSelections)); }
  catch { showToast('Не удалось сохранить выбор приложений'); }
}
function renderRouteServers() {
  const select = $('#routeServer');
  if (!select) return;
  const previous = select.value || selectedId;
  const profileOnly = Object.keys(vpnProfiles).filter(id => !servers.some(server => server.id === id)).map(id => ({ id, name: (vpnProfiles[id] && vpnProfiles[id].name) || id, flag: '🌐' }));
  const options = [...servers, ...profileOnly];
  select.innerHTML = options.map(server => `<option value="${escapeAttr(server.id)}">${escapeHtml(server.flag || '🌐')} ${escapeHtml(server.name)}${vpnProfiles[server.id] ? ' · WireGuard ✓' : ''}</option>`).join('');
  select.value = options.some(server => server.id === previous) ? previous : (options.some(server => server.id === selectedId) ? selectedId : (options[0]?.id || ''));
  renderRouteProfileState();
  renderInstalledApps();
}
function renderRouteProfileState() {
  const id = currentRouteServer();
  const profile = vpnProfiles[id];
  $('#routeProfileState').textContent = profile ? `✓ ${profile.name || 'WireGuard'} сохранён в зашифрованном хранилище Android.` : 'Профиль не импортирован для выбранной локации.';
  $('#deleteWireguardProfile').disabled = !profile || !nativeVpn;
  $('#routeStateTitle').textContent = routeVpnActive ? `${activeVpnEngine === 'singbox' ? 'sing-box' : 'WireGuard'} подключён` : 'VPN выключен';
  $('#routeStateDescription').textContent = routeVpnActive ? `Туннель активен · выбранных приложений: ${currentRouteApps().length}` : (profile ? 'Профиль WireGuard готов. Либо запустите узел sing-box из каталога.' : 'Импортируйте WireGuard .conf или выберите узел sing-box в каталоге.');
  $('#routeStateIcon').classList.toggle('active', routeVpnActive);
  $('#routeConnectButton').textContent = routeVpnActive ? 'Отключить VPN' : 'Подключить выбранные приложения →';
  $('#routeConnectButton').classList.toggle('disconnect', routeVpnActive);
}
function renderInstalledApps() {
  const container = $('#installedApps');
  if (!nativeVpn) {
    container.innerHTML = '<div class="apps-empty">Выбор приложений и VPN-маршрутизация доступны в установленной Android-версии.</div>';
    $('#appSelectionCount').textContent = 'Только в Android-приложении';
    return;
  }
  if (!installedApps.length) {
    container.innerHTML = '<div class="apps-empty">Список пуст. Нажмите «Обновить список» или убедитесь, что на устройстве есть приложения с иконкой запуска.</div>';
    $('#appSelectionCount').textContent = 'Приложения не найдены';
    return;
  }
  const savedSelection = currentRouteApps();
  syncHomeOverview();
  const selectedApps = new Set(Array.isArray(savedSelection) ? savedSelection : []);
  const query = ($('#appSearch')?.value || '').trim().toLocaleLowerCase('ru');
  const filteredApps = installedApps.filter(app => !query || `${app.label} ${app.packageName}`.toLocaleLowerCase('ru').includes(query));
  if (!filteredApps.length) {
    container.innerHTML = `<div class="apps-empty">${query ? 'Ничего не найдено. Проверьте запрос.' : 'Приложения не найдены.'}</div>`;
    updateAppSelectionCount();
    return;
  }
  const previousScrollTop = container.scrollTop;
  const sortedApps = [...filteredApps].sort((a, b) => {
    const sa = selectedApps.has(a.packageName) ? 0 : 1;
    const sb = selectedApps.has(b.packageName) ? 0 : 1;
    return sa - sb || (a.label || '').localeCompare(b.label || '', 'ru');
  });
  container.innerHTML = sortedApps.map(app => {
    const iconData = typeof app.iconData === 'string' && /^data:image\/png;base64,[A-Za-z0-9+/=]+$/.test(app.iconData) ? app.iconData : '';
    return `<label class="installed-app"><input type="checkbox" data-app-package="${escapeAttr(app.packageName)}" ${selectedApps.has(app.packageName) ? 'checked' : ''}><span class="app-icon-wrap"><span class="app-letter">${escapeHtml((app.label || '?').trim().slice(0,1).toUpperCase())}</span>${iconData ? `<img class="app-icon" src="${iconData}" alt="" loading="lazy">` : ''}</span><span class="app-meta"><strong>${escapeHtml(app.label)}</strong><small>${escapeHtml(app.packageName)}</small></span><span class="app-checkmark">✓</span></label>`;
  }).join('');
  container.scrollTop = previousScrollTop;
  container.querySelectorAll('[data-app-package]').forEach(input => input.addEventListener('change', () => {
    const oldScrollTop = container.scrollTop;
    const pageY = window.scrollY;
    const saved = currentRouteApps();
    const chosen = new Set(Array.isArray(saved) ? saved : []);
    if (input.checked) chosen.add(input.dataset.appPackage); else chosen.delete(input.dataset.appPackage);
    appSelections[currentRouteServer()] = [...chosen];
    persistAppSelections();
    updateAppSelectionCount();
    renderRouteProfileState();
    requestAnimationFrame(() => { container.scrollTop = oldScrollTop; window.scrollTo(window.scrollX, pageY); });
  }));
  updateAppSelectionCount();
}
function updateAppSelectionCount() {
  const count = currentRouteApps().length;
  syncHomeOverview();
  $('#appSelectionCount').textContent = `${count} выбрано из ${installedApps.length}`;
  const query = ($('#appSearch')?.value || '').trim().toLocaleLowerCase('ru');
  const visible = installedApps.filter(app => !query || `${app.label} ${app.packageName}`.toLocaleLowerCase('ru').includes(query));
  const allVisibleSelected = visible.length > 0 && visible.every(app => currentRouteApps().includes(app.packageName));
  $('#selectAllApps').textContent = allVisibleSelected ? 'Снять выбор' : 'Выбрать все';
}
async function refreshWireGuardProfiles() {
  if (!nativeVpn) { renderRouteServers(); return; }
  try {
    const result = await nativeVpn.listProfiles();
    vpnProfiles = {};
    for (const profile of result.profiles || []) vpnProfiles[profile.id] = profile;
    renderRouteServers();
    const wgStatus = await nativeVpn.status();
    let sbStatus = { state: 'disconnected' };
    if (singBoxVpn) sbStatus = await singBoxVpn.status();
    activeVpnEngine = sbStatus.state === 'connected' ? 'singbox' : 'wireguard';
    routeVpnActive = wgStatus.state === 'connected' || sbStatus.state === 'connected';
    renderRouteProfileState();
  } catch (error) {
    renderRouteServers();
    reportError(error, 'Не удалось проверить сохранённые VPN-профили', 'wireguard');
  }
}
async function refreshInstalledApps() {
  if (!nativeVpn) { renderInstalledApps(); return; }
  $('#appSelectionCount').textContent = 'Загружаем приложения…';
  try {
    const result = await nativeVpn.getInstalledApps();
    installedApps = result.apps || [];
    renderInstalledApps();
  } catch (error) {
    installedApps = [];
    renderInstalledApps();
    reportError(error, 'Не удалось получить список приложений', 'android');
  }
}
$('#routeServer').addEventListener('change', () => { renderRouteProfileState(); renderInstalledApps(); });
$('#refreshApps').addEventListener('click', refreshInstalledApps);
$('#selectAllApps').addEventListener('click', () => {
  if (!nativeVpn || !installedApps.length) return;
  const selected = new Set(currentRouteApps());
  const query = ($('#appSearch')?.value || '').trim().toLocaleLowerCase('ru');
  const visiblePackages = installedApps
    .filter(app => !query || `${app.label} ${app.packageName}`.toLocaleLowerCase('ru').includes(query))
    .map(app => app.packageName);
  const allVisibleSelected = visiblePackages.length > 0 && visiblePackages.every(packageName => selected.has(packageName));
  for (const packageName of visiblePackages) {
    if (allVisibleSelected) selected.delete(packageName); else selected.add(packageName);
  }
  appSelections[currentRouteServer()] = [...selected];
  persistAppSelections();
  renderInstalledApps();
  renderRouteProfileState();
});
$('#appSearch').addEventListener('input', () => {
  const list = $('#installedApps');
  if (list) list.scrollTop = 0;
  renderInstalledApps();
});
$('#wireguardFile').addEventListener('change', async event => {
  const file = event.target.files?.[0];
  if (!file) return;
  if (!nativeVpn) { showToast('Импорт WireGuard доступен только в Android-приложении'); event.target.value = ''; return; }
  if (!file.name.toLowerCase().endsWith('.conf') || file.size > 65536) {
    showToast('Нужен файл WireGuard .conf размером до 64 КБ'); event.target.value = ''; return;
  }
  try {
    const config = await file.text();
    const id = currentRouteServer();
    const server = servers.find(item => item.id === id);
    await nativeVpn.saveProfile({ id, name: server?.name || file.name.replace(/\.conf$/i, ''), config });
    vpnProfiles[id] = { id, name: server?.name || file.name };
    renderRouteServers();
    showToast('WireGuard-профиль сохранён зашифрованно на устройстве');
  } catch (error) {
    reportError(error, 'Не удалось импортировать WireGuard .conf', 'wireguard');
  }
  event.target.value = '';
});
$('#deleteWireguardProfile').addEventListener('click', async () => {
  const id = currentRouteServer();
  if (!nativeVpn || !vpnProfiles[id]) return;
  try {
    if (routeVpnActive && activeVpnEngine === 'wireguard') {
      await nativeVpn.disconnect();
      routeVpnActive = false;
    }
    await nativeVpn.deleteProfile({ id });
    delete vpnProfiles[id];
    renderRouteServers();
    showToast('WireGuard-профиль удалён');
  } catch (error) { reportError(error, 'Не удалось удалить профиль', 'wireguard'); }
});
function openRoutingForServer(id) {
  if (servers.some(server => server.id === id)) {
    selectedId = id;
    localStorage.setItem('proxylive-selected', id);
    renderServers();
  }
  showView('routing');
  $('#routeServer').value = servers.some(server => server.id === id) ? id : selectedId;
  renderRouteProfileState();
  renderInstalledApps();
}
async function connectNativeVpn(profileId) {
  if (!nativeVpn) { showToast('WireGuard VPN доступен только в Android APK'); return; }
  if (!vpnProfiles[profileId]) { openRoutingForServer(profileId); showToast('Сначала импортируйте .conf для этой локации'); return; }
  const includedApplications = appSelections[profileId] || [];
  if (!includedApplications.length) { openRoutingForServer(profileId); showToast('Отметьте приложения, которые должны идти через VPN'); return; }
  $('#routeConnectButton').disabled = true;
  $('#routeStateTitle').textContent = 'Подключаем WireGuard…';
  $('#routeStateDescription').textContent = 'Android может запросить системное разрешение на VPN.';
  try {
    await nativeVpn.connect({ profileId, includedApplications });
    activeVpnEngine = 'wireguard';
    routeVpnActive = true;
    renderRouteProfileState();
    $('#statusKicker').textContent = 'WIREGUARD VPN АКТИВЕН';
    $('#statusTitle').textContent = `VPN · ${servers.find(server => server.id === profileId)?.name || 'Подключено'}`;
    $('#statusSub').textContent = `Через VPN идут выбранные приложения (${includedApplications.length}). Остальные — напрямую.`;
    $('#statusOrb').classList.add('connected');
    $('#connectText').textContent = 'Отключить';
    $('#connectButton').classList.add('is-connected');
    showToast(`VPN подключён · ${includedApplications.length} приложений`);
  } catch (error) {
    routeVpnActive = false;
    renderRouteProfileState();
    reportError(error, 'Не удалось подключить WireGuard', 'wireguard', { 'Приложений через VPN': includedApplications.length });
  } finally { $('#routeConnectButton').disabled = false; }
}
async function disconnectNativeVpn() {
  if (!nativeVpn && !singBoxVpn) return;
  const engineName = activeVpnEngine === 'singbox' ? 'sing-box' : 'WireGuard';
  try {
    if (activeVpnEngine === 'singbox' && singBoxVpn) await singBoxVpn.disconnect();
    else if (nativeVpn) await nativeVpn.disconnect();
    else await singBoxVpn.disconnect();
    routeVpnActive = false;
    activeVpnEngine = 'wireguard';
    renderRouteProfileState();
    lastTunnelDelayMs = null;
    lastTunnelPingAt = 0;
    stopTunnelPingLoop();
    updateHomePing();
    $('#statusKicker').textContent = 'СОЕДИНЕНИЕ НЕ АКТИВНО';
    $('#statusTitle').textContent = 'Готовы подключиться?';
    $('#statusSub').textContent = 'Выберите сервер и оставайтесь на связи.';
    $('#statusOrb').classList.remove('connected');
    $('#connectText').textContent = 'Подключить';
    $('#connectButton').classList.remove('is-connected');
    addConnectLog('VPN отключён пользователем', 'ok');
    { const stagesPanel = document.getElementById('connectStages'); if (stagesPanel) stagesPanel.hidden = true; }
    showToast(`${engineName} отключён; приложения идут напрямую`);
  } catch (error) { reportError(error, 'Не удалось отключить VPN', activeVpnEngine === 'singbox' ? 'sing-box' : 'wireguard'); }
}
$('#routeConnectButton').addEventListener('click', async () => {
  if (!nativeVpn) { showToast('WireGuard VPN доступен только в Android APK'); return; }
  if (routeVpnActive) return disconnectNativeVpn();
  return connectNativeVpn(currentRouteServer());
});
refreshWireGuardProfiles();
refreshInstalledApps();

// Public GitHub subscription feeds are treated as untrusted data: only parse known
// proxy URI schemes; never execute content from a feed.
const BUILTIN_GITHUB_SOURCES = [
  { id: 'gh-free-nodes', name: 'free-nodes / v2rayfree', url: 'https://raw.githubusercontent.com/free-nodes/v2rayfree/main/sub' },
  { id: 'gh-free18', name: 'free18 / v2ray', url: 'https://raw.githubusercontent.com/free18/v2ray/main/v.txt' }
];
const BUILTIN_SOURCE_URLS = new Set(BUILTIN_GITHUB_SOURCES.map(source => source.url));
let catalogSources = (() => {
  try {
    const custom = JSON.parse(localStorage.getItem('live-tg-github-sources') || '[]');
    const safeCustom = Array.isArray(custom) ? custom.filter(item => item && typeof item.url === 'string' && item.url.startsWith('https://') && !BUILTIN_GITHUB_SOURCES.some(b => b.url === item.url)) : [];
    return [...BUILTIN_GITHUB_SOURCES, ...safeCustom];
  } catch { return [...BUILTIN_GITHUB_SOURCES]; }
})();
let catalogNodes = (() => {
  try { return JSON.parse(localStorage.getItem('live-tg-github-nodes') || '[]'); } catch { return []; }
})();
// Don't leave credentials from user-added feeds/files in plaintext WebView storage.
catalogNodes = (Array.isArray(catalogNodes) ? catalogNodes : []).filter(node => node && typeof node === 'object' && BUILTIN_SOURCE_URLS.has(node.sourceUrl) && typeof node.id === 'string' && typeof node.protocol === 'string' && typeof node.name === 'string' && typeof node.host === 'string').slice(0, 3000);
try { localStorage.setItem('live-tg-github-nodes', JSON.stringify(catalogNodes)); } catch {}
let catalogSourceStatus = (() => {
  try {
    const status = JSON.parse(localStorage.getItem('live-tg-github-status') || '{}');
    return status && typeof status === 'object' && !Array.isArray(status) ? status : {};
  } catch { return {}; }
})();
let catalogRefreshPromise = null;
let singBoxConnectInFlight = false;
let catalogLastProbeAt = Number(localStorage.getItem('live-tg-github-last-probe') || 0);
/* build-82: белый/чёрный списки узлов каталога (хранятся локально) */
const NODE_LISTS_KEY = 'live-tg-node-lists-v1';
let nodeLists = (() => {
  try {
    const v = JSON.parse(localStorage.getItem(NODE_LISTS_KEY) || '{}');
    const white = Array.isArray(v.white) ? v.white.filter(x => typeof x === 'string') : [];
    const black = Array.isArray(v.black) ? v.black.filter(x => typeof x === 'string') : [];
    return { white, black };
  } catch { return { white: [], black: [] }; }
})();
let catalogListFilter = 'all';
function persistNodeLists() { try { localStorage.setItem(NODE_LISTS_KEY, JSON.stringify(nodeLists)); } catch {} }
function nodeListState(id) {
  const w = nodeLists.white.includes(id);
  const b = nodeLists.black.includes(id);
  return w && b ? 'universal' : w ? 'white' : b ? 'black' : 'none';
}
function toggleNodeList(id, kind) {
  const arr = nodeLists[kind];
  const idx = arr.indexOf(id);
  if (idx >= 0) arr.splice(idx, 1);
  else arr.push(id);
  persistNodeLists();
  const state = nodeListState(id);
  if ((state === 'black' || state === 'universal') && id === activeCatalogNodeId) setActiveCatalogNode('');
  renderCatalog();
  showToast(state === 'universal'
    ? 'Узел универсальный: теперь и в белом, и в чёрном списках'
    : state === 'white' ? 'Узел в белом списке'
    : state === 'black' ? 'Узел в чёрном списке и скрыт'
    : 'Узел убран из списков');
}
const COUNTRY_ALIASES = {
  FI: ['finland', 'suomi', 'финляндия', 'финляндии'], SE: ['sweden', 'швеция', 'швеции'],
  NO: ['norway', 'норвегия', 'норвегии'], DK: ['denmark', 'дания'], IS: ['iceland', 'исландия'],
  DE: ['germany', 'deutschland', 'германия', 'германии'], NL: ['netherlands', 'holland', 'нидерланды', 'голландия'],
  FR: ['france', 'франция'], GB: ['uk', 'united kingdom', 'britain', 'англия', 'великобритания'],
  IE: ['ireland', 'ирландия'], ES: ['spain', 'испания'], PT: ['portugal', 'португалия'],
  IT: ['italy', 'италия'], CH: ['switzerland', 'швейцария'], AT: ['austria', 'австрия'],
  PL: ['poland', 'польша'], CZ: ['czech', 'чехия'], RO: ['romania', 'румыния'],
  TR: ['turkey', 'turkiye', 'турция'], RU: ['russia', 'россия'], UA: ['ukraine', 'украина'],
  US: ['united states', 'america', 'сша', 'соединённые штаты'], CA: ['canada', 'канада'],
  BR: ['brazil', 'бразилия'], MX: ['mexico', 'мексика'], JP: ['japan', 'япония'],
  KR: ['korea', 'южная корея'], SG: ['singapore', 'сингапур'], HK: ['hong kong', 'гонконг'],
  TW: ['taiwan', 'тайвань'], IN: ['india', 'индия'], AU: ['australia', 'австралия'],
  AE: ['uae', 'united arab emirates', 'оаэ', 'дубай'], IL: ['israel', 'израиль']
};
function detectCountry(text) {
  const normalized = String(text || '').toLowerCase();
  for (const [code, aliases] of Object.entries(COUNTRY_ALIASES)) {
    if (new RegExp(`(?:^|[\\s|_-])${code}(?:[\\s|_.-]|$)`, 'i').test(text)) return code;
    if (aliases.some(alias => new RegExp(`(?:^|[^\\p{L}\\p{N}])${alias.replace(/ /g, '\\\\s+')}(?:$|[^\\p{L}\\p{N}])`, 'u').test(normalized))) return code;
  }
  return '';
}
function countryFlag(code) {
  if (!/^[A-Z]{2}$/.test(String(code || '').toUpperCase())) return '🌐';
  return [...String(code).toUpperCase()].map(letter => String.fromCodePoint(127397 + letter.charCodeAt(0))).join('');
}
function decodeBase64Text(value) {
  try {
    const normalized = value.replace(/\s/g, '').replace(/-/g, '+').replace(/_/g, '/');
    const binary = atob(normalized.padEnd(Math.ceil(normalized.length / 4) * 4, '='));
    return new TextDecoder().decode(Uint8Array.from(binary, char => char.charCodeAt(0)));
  } catch { return ''; }
}
function parseProxyUri(line, sourceUrl) {
  const raw = line.trim().replace(/^['"]|['"]$/g, '');
  const match = raw.match(/^(vless|vmess|trojan|ss|ssr|hy2|hysteria2|tuic|socks|http):\/\//i);
  if (!match) return null;
  const protocol = match[1].toLowerCase();
  let name = '';
  let host = '';
  let port = '';
  try {
    if (protocol === 'vmess') {
      const payload = decodeBase64Text(raw.slice(raw.indexOf('://') + 3).split('#')[0]);
      const vmess = JSON.parse(payload);
      name = vmess.ps || '';
      host = vmess.add || '';
      port = String(vmess.port || '');
    } else {
      const parsed = new URL(raw);
      name = parsed.hash ? decodeURIComponent(parsed.hash.slice(1)) : '';
      host = parsed.hostname || '';
      port = parsed.port || '';
      if (protocol === 'ss' && !host) {
        const afterScheme = raw.slice(raw.indexOf('://') + 3).split('#')[0];
        const serverPart = afterScheme.slice(afterScheme.lastIndexOf('@') + 1);
        const address = serverPart.match(/^\[?([^\]:?#]+)\]?:?(\d+)?/);
        if (address) { host = address[1]; port = port || address[2] || ''; }
      }
    }
  } catch { return null; }
  if (!host || host.length > 253) return null;
  const country = detectCountry(`${name} ${host}`);
  const cleanName = name.replace(/[\u0000-\u001f<>]/g, '').trim().slice(0, 100);
  return { id: `${protocol}:${stableNodeProfileId(raw)}`, protocol: protocol === 'hysteria2' ? 'hy2' : protocol, host, port, name: cleanName || `${protocol.toUpperCase()} · ${host}`, country, sourceUrl, uri: raw };
}
function queryValue(params, ...keys) {
  for (const key of keys) { const value = params.get(key); if (value != null && value !== '') return value; }
  return '';
}
function boolParam(value) { return /^(1|true|yes)$/i.test(String(value || '')); }
function proxyUriToOutbound(uri) {
  const raw = String(uri || '').trim();
  const scheme = raw.slice(0, raw.indexOf('://')).toLowerCase();
  if (scheme === 'vmess' && !raw.includes('@')) {
    const payload = JSON.parse(decodeBase64Text(raw.slice(raw.indexOf('://') + 3).split('#')[0]));
    const outbound = { type: 'vmess', tag: 'proxy', server: payload.add, server_port: Number(payload.port), uuid: payload.id, alter_id: Number(payload.aid || 0), security: payload.scy || 'auto' };
    if (/^(tls|true)$/i.test(payload.tls || '')) outbound.tls = { enabled: true, server_name: payload.sni || payload.host || payload.add, insecure: false };
    if (payload.net === 'ws') outbound.transport = { type: 'ws', path: payload.path || '/', headers: payload.host ? { Host: payload.host } : {} };
    else if (payload.net === 'httpupgrade') outbound.transport = { type: 'httpupgrade', path: payload.path || '/', headers: payload.host ? { Host: payload.host } : {} };
    else if (payload.net === 'grpc') outbound.transport = { type: 'grpc', service_name: payload.path || '' };
    return outbound;
  }
  let rawUrl = raw;
  if (scheme === 'ss') {
    let body = raw.slice(raw.indexOf('://') + 3).split('#')[0];
    if (!body.includes('@')) {
      const decoded = decodeBase64Text(body);
      if (decoded.includes('@')) body = decoded;
    }
    const at = body.lastIndexOf('@');
    if (at < 0) throw new Error('Некорректная Shadowsocks-ссылка');
    let credentials = body.slice(0, at);
    try { credentials = decodeURIComponent(credentials); } catch {}
    if (!credentials.includes(':')) credentials = decodeBase64Text(credentials);
    const separator = credentials.indexOf(':');
    if (separator < 1) throw new Error('Не найден метод/пароль Shadowsocks');
    const address = new URL(`ss://${body.slice(at + 1)}`);
    return { type: 'shadowsocks', tag: 'proxy', server: address.hostname, server_port: Number(address.port), method: credentials.slice(0, separator), password: credentials.slice(separator + 1) };
  }
  const parsed = new URL(rawUrl);
  const host = parsed.hostname;
  const port = Number(parsed.port || (scheme === 'hy2' || scheme === 'hysteria2' ? 443 : 443));
  const params = parsed.searchParams;
  const tls = () => {
    const security = queryValue(params, 'security');
    const enabled = ['vless','vmess','trojan','hy2','hysteria2','tuic'].includes(scheme) && (scheme !== 'vless' && scheme !== 'vmess' || security === 'tls' || security === 'reality' || boolParam(params.get('tls')));
    if (!enabled) return null;
    const value = { enabled: true, server_name: queryValue(params, 'sni', 'peer') || host, insecure: boolParam(queryValue(params, 'allowInsecure', 'insecure')) };
    const alpn = queryValue(params, 'alpn'); if (alpn) value.alpn = alpn.split(',').map(x => x.trim()).filter(Boolean);
    const fp = queryValue(params, 'fp', 'fingerprint'); if (fp) value.utls = { enabled: true, fingerprint: fp };
    if (security === 'reality') value.reality = { enabled: true, public_key: queryValue(params, 'pbk', 'publicKey'), short_id: queryValue(params, 'sid', 'shortId') };
    if (security === 'reality' && !value.utls) value.utls = { enabled: true, fingerprint: 'chrome' };
    return value;
  };
  const transport = () => {
    const network = queryValue(params, 'type', 'network');
    if (network === 'ws') { const item = { type: 'ws', path: queryValue(params, 'path') || '/' }; const h = queryValue(params, 'host'); if (h) item.headers = { Host: h }; return item; }
    if (network === 'grpc') return { type: 'grpc', service_name: queryValue(params, 'serviceName', 'service_name') };
    if (network === 'http' || network === 'h2') return { type: 'http', path: queryValue(params, 'path') || '/', host: queryValue(params, 'host').split(',').filter(Boolean) };
    if (network === 'httpupgrade') { const item = { type: 'httpupgrade', path: queryValue(params, 'path') || '/' }; const h = queryValue(params, 'host'); if (h) item.headers = { Host: h }; return item; }
    return null;
  };
  if (scheme === 'vless' || scheme === 'vmess') {
    const result = { type: scheme, tag: 'proxy', server: host, server_port: port, uuid: decodeURIComponent(parsed.username), flow: queryValue(params, 'flow') };
    const t = tls(); if (t) result.tls = t;
    const x = transport(); if (x) result.transport = x;
    return result;
  }
  if (scheme === 'trojan') {
    const result = { type: 'trojan', tag: 'proxy', server: host, server_port: port, password: decodeURIComponent(parsed.username), tls: tls() || { enabled: true, server_name: host, insecure: false } };
    const x = transport(); if (x) result.transport = x;
    return result;
  }
  if (scheme === 'hy2' || scheme === 'hysteria2') {
    const result = { type: 'hysteria2', tag: 'proxy', server: host, server_port: port, password: decodeURIComponent(parsed.username), tls: tls() || { enabled: true, server_name: host, insecure: false } };
    const obfs = queryValue(params, 'obfs'); if (obfs) result.obfs = { type: obfs, password: queryValue(params, 'obfs-password', 'obfs_password') };
    return result;
  }
  if (scheme === 'tuic') {
    const credentials = decodeURIComponent(parsed.username).split(':');
    return { type: 'tuic', tag: 'proxy', server: host, server_port: port, uuid: credentials[0], password: decodeURIComponent(parsed.password || credentials.slice(1).join(':')), congestion_control: queryValue(params, 'congestion_control') || 'bbr', udp_relay_mode: queryValue(params, 'udp_relay_mode') || 'native', tls: tls() || { enabled: true, server_name: host, insecure: false } };
  }
  throw new Error(`Пока не поддержан sing-box-протокол: ${scheme}`);
}
function outboundFromClash(proxy) {
  const type = String(proxy.type || '').toLowerCase();
  const server = proxy.server;
  const port = Number(proxy.port);
  if (!server || !port) throw new Error('В Clash-профиле отсутствует server/port');
  const outbound = { type: type === 'ss' ? 'shadowsocks' : (type === 'hy2' ? 'hysteria2' : type), tag: 'proxy', server, server_port: port };
  if (['vless','vmess'].includes(type)) {
    outbound.uuid = proxy.uuid;
    if (type === 'vmess') { outbound.alter_id = Number(proxy.alterId || 0); outbound.security = proxy.cipher || 'auto'; }
    if (proxy.flow) outbound.flow = proxy.flow;
    if (proxy.tls || proxy.servername || proxy['skip-cert-verify']) outbound.tls = { enabled: true, server_name: proxy.servername || server, insecure: Boolean(proxy['skip-cert-verify']) };
    if (proxy.network === 'ws') outbound.transport = { type: 'ws', path: proxy['ws-opts.path'] || '/', headers: proxy['ws-opts.headers.Host'] ? { Host: proxy['ws-opts.headers.Host'] } : {} };
    if (proxy.network === 'grpc') outbound.transport = { type: 'grpc', service_name: proxy['grpc-opts.grpc-service-name'] || '' };
    if (proxy['reality-opts.public-key']) outbound.tls = { ...(outbound.tls || { enabled: true, server_name: proxy.servername || server }), reality: { enabled: true, public_key: proxy['reality-opts.public-key'], short_id: proxy['reality-opts.short-id'] || '' } };
  } else if (type === 'trojan') {
    outbound.password = proxy.password;
    outbound.tls = { enabled: true, server_name: proxy.sni || proxy.servername || server, insecure: Boolean(proxy['skip-cert-verify']) };
  } else if (type === 'ss') {
    outbound.method = proxy.cipher;
    outbound.password = proxy.password;
  } else if (type === 'hysteria2' || type === 'hy2') {
    outbound.password = proxy.password;
    outbound.tls = { enabled: true, server_name: proxy.sni || server, insecure: Boolean(proxy['skip-cert-verify']) };
    if (proxy['obfs'] || proxy['obfs-password']) outbound.obfs = { type: proxy['obfs'] || 'salamander', password: proxy['obfs-password'] || '' };
  } else if (type === 'tuic') {
    outbound.uuid = proxy.uuid; outbound.password = proxy.password;
    outbound.tls = { enabled: true, server_name: proxy.sni || server, insecure: Boolean(proxy['skip-cert-verify']) };
    outbound.congestion_control = proxy['congestion-controller'] || 'bbr';
    outbound.udp_relay_mode = proxy['udp-relay-mode'] || 'native';
  } else throw new Error(`Clash-протокол ${type} не поддержан`);
  return outbound;
}
function parseSimpleClash(text) {
  const lines = text.replace(/^\uFEFF/, '').split(/\r?\n/);
  const start = lines.findIndex(line => /^proxies\s*:\s*(?:#.*)?$/.test(line.trim()));
  if (start < 0) return [];
  const proxies = []; let current = null; const parents = [];
  const unquote = value => { let v = value.trim().replace(/\s+#.*$/, ''); if ((v.startsWith('"') && v.endsWith('"')) || (v.startsWith("'") && v.endsWith("'"))) v = v.slice(1,-1); if (/^(true|false)$/i.test(v)) return v.toLowerCase() === 'true'; if (/^-?\d+(?:\.\d+)?$/.test(v)) return Number(v); return v; };
  for (let i = start + 1; i < lines.length; i++) {
    const line = lines[i];
    if (line.trim() && !/^\s/.test(line)) break;
    const item = line.match(/^(\s*)-\s*(.*)$/);
    if (item) {
      current = {}; proxies.push(current); parents.length = 0;
      const pair = item[2].match(/^([\w-]+)\s*:\s*(.*)$/);
      if (pair) current[pair[1]] = unquote(pair[2]);
      continue;
    }
    if (!current || !line.trim() || /^\s*#/.test(line)) continue;
    const pair = line.match(/^(\s*)([\w-]+)\s*:\s*(.*)$/);
    if (!pair) continue;
    const indent = pair[1].length;
    while (parents.length && parents[parents.length - 1].indent >= indent) parents.pop();
    const path = [...parents.map(p => p.key), pair[2]].join('.');
    if (pair[3].trim()) current[path] = unquote(pair[3]);
    else parents.push({ indent, key: pair[2] });
  }
  return proxies;
}
function buildSingBoxConfig(candidateOutbounds, includedPackages = []) {
  const packages = [...new Set(includedPackages)].filter(value => /^[A-Za-z0-9_.]+$/.test(value));
  const candidates = (Array.isArray(candidateOutbounds) ? candidateOutbounds : [candidateOutbounds])
    .filter(outbound => outbound && typeof outbound === 'object' && outbound.server && Number(outbound.server_port) > 0)
    .slice(0, 8)
    .map((outbound, index) => ({ ...JSON.parse(JSON.stringify(outbound)), tag: `proxy-${index + 1}` }));
  if (!candidates.length) throw new Error('Нет корректных прокси-профилей для sing-box');
  const proxyGroup = candidates.length > 1
    ? { type: 'urltest', tag: 'proxy', outbounds: candidates.map(outbound => outbound.tag), url: 'https://www.gstatic.com/generate_204', interval: '20s', tolerance: 80, idle_timeout: '90s', interrupt_exist_connections: true }
    : { ...candidates[0], tag: 'proxy' };
  const bootstrapDomains = [...new Set(['www.gstatic.com', ...candidates.map(outbound => String(outbound.server || '').toLowerCase())])]
    .filter(host => host && !(/^[0-9.]+$/.test(host) && host.split('.').length === 4) && !host.includes(':'));
  return {
    log: { level: 'warn' },
    dns: {
      servers: [
        { type: 'https', tag: 'remote-dns', server: '1.1.1.1', path: '/dns-query', detour: 'proxy' },
        { type: 'https', tag: 'bootstrap-dns', server: '1.1.1.1', path: '/dns-query', detour: 'direct' }
      ],
      rules: bootstrapDomains.length ? [{ domain: bootstrapDomains, action: 'route', server: 'bootstrap-dns' }] : [],
      final: 'remote-dns',
      strategy: 'ipv4_only'
    },
    inbounds: [{ type: 'tun', tag: 'tun-in', interface_name: 'tun0', address: ['172.19.0.1/30', 'fdfe:dcba:9876::1/126'], mtu: 1500, auto_route: true, strict_route: true, stack: 'gvisor', include_package: packages }],
    outbounds: candidates.length > 1
      ? [...candidates, { type: 'direct', tag: 'direct', domain_resolver: 'bootstrap-dns' }, proxyGroup]
      : [proxyGroup, { type: 'direct', tag: 'direct', domain_resolver: 'bootstrap-dns' }],
    route: {
      auto_detect_interface: true,
      override_android_vpn: true,
      rules: [
        { inbound: 'tun-in', action: 'sniff', sniffer: ['http', 'tls', 'quic', 'dns'] },
        { protocol: 'dns', action: 'hijack-dns' },
        ...(whitelistBypassOn ? [{ rule_set: WHITELIST_RULESETS.map(r => r.tag), action: 'route', outbound: 'direct' }] : [])
      ],
      ...(whitelistBypassOn ? { rule_set: WHITELIST_RULESETS.map(r => ({ type: 'local', tag: r.tag, format: 'binary', path: `rule-sets/${r.tag}.srs` })) } : {}),
      final: 'proxy'
    },
    experimental: { clash_api: { external_controller: '127.0.0.1:19090', secret: 'proxylive-local' } }
  };
}
function collectSingBoxFailoverOutbounds(selectedNode) {
  const supported = new Set(['vless', 'vmess', 'trojan', 'shadowsocks', 'hysteria2', 'tuic']);
  const others = catalogNodes
    .filter(node => node && node.id !== selectedNode.id && node.availability !== 'unreachable' && !nodeLists.black.includes(node.id))
    .sort((a, b) => {
      const aReachable = a.availability === 'reachable';
      const bReachable = b.availability === 'reachable';
      if (aReachable !== bReachable) return aReachable ? -1 : 1;
      if (aReachable && bReachable && Number(a.latencyMs || 0) !== Number(b.latencyMs || 0)) return Number(a.latencyMs || 0) - Number(b.latencyMs || 0);
      return (a.country || 'ZZ').localeCompare(b.country || 'ZZ') || a.name.localeCompare(b.name, 'ru');
    });
  const candidates = [];
  const seen = new Set();
  for (const node of [selectedNode, ...others]) {
    if (candidates.length >= 8) break;
    try {
      const outbound = node.outbound || (node.uri ? proxyUriToOutbound(node.uri) : null);
      if (!outbound || !supported.has(String(outbound.type || '').toLowerCase())) continue;
      const identityProfile = JSON.parse(JSON.stringify(outbound));
      delete identityProfile.tag;
      const identity = JSON.stringify(identityProfile);
      if (seen.has(identity)) continue;
      seen.add(identity);
      candidates.push({ ...JSON.parse(JSON.stringify(outbound)), tag: `proxy-${candidates.length + 1}` });
    } catch { /* An invalid feed entry should not prevent a valid node from being used. */ }
  }
  return candidates;
}
function extractProxyLines(text) {
  const normalized = text.replace(/^\uFEFF/, '').trim();
  if (/^\s*proxies\s*:/m.test(normalized)) {
    const fromClash = [];
    for (const item of parseSimpleClash(normalized).slice(0, 3000)) {
      try {
        const outbound = outboundFromClash(item);
        const name = String(item.name || `${outbound.type} · ${outbound.server}`).slice(0,100);
        fromClash.push({ id: `clash:${stableNodeProfileId(JSON.stringify(outbound))}`, protocol: outbound.type === 'shadowsocks' ? 'ss' : outbound.type === 'hysteria2' ? 'hy2' : outbound.type, host: outbound.server, port: String(outbound.server_port), name, country: '', sourceUrl: '', uri: '', outbound, format: 'Clash YAML' });
      } catch (e) { console.warn('Skipping unsupported Clash proxy', e); }
    }
    if (fromClash.length) return [...new Map(fromClash.map(node => [node.id,node])).values()].slice(0, 3000);
  }
  try {
    const singbox = JSON.parse(normalized);
    if (Array.isArray(singbox.outbounds)) {
      const supported = new Set(['vless','vmess','trojan','shadowsocks','hysteria2','tuic']);
      const imported = singbox.outbounds.filter(outbound => outbound && supported.has(outbound.type) && outbound.server && outbound.server_port).slice(0, 3000).map((outbound, index) => {
        const copy = { ...outbound, tag: 'proxy' };
        delete copy.detour;
        delete copy.domain_resolver;
        const name = String(outbound.tag || `${outbound.type} · ${outbound.server}`).slice(0,100);
        return { id: `singbox:${stableNodeProfileId(JSON.stringify(copy))}:${index}`, protocol: outbound.type === 'shadowsocks' ? 'ss' : outbound.type === 'hysteria2' ? 'hy2' : outbound.type, host: outbound.server, port: String(outbound.server_port), name, country: '', sourceUrl: '', uri: '', outbound: copy, format: 'sing-box JSON' };
      });
      if (imported.length) return imported;
    }
  } catch {}
  const candidates = [normalized];
  if (!/^[a-z][a-z0-9+.-]*:\/\//im.test(normalized)) {
    const decoded = decodeBase64Text(normalized);
    if (decoded && decoded !== normalized) {
      if (/^\s*(?:proxies\s*:|\{)/.test(decoded)) {
        const unpacked = extractProxyLines(decoded);
        if (unpacked.length) return unpacked;
      }
      candidates.push(decoded);
    }
  }
  const result = [];
  for (const candidate of candidates) {
    const lines = candidate.split(/[\r\n\s]+/);
    for (const line of lines) {
      if (result.length >= 3000) break;
      const parsed = parseProxyUri(line, '');
      if (parsed) {
        try { parsed.outbound = proxyUriToOutbound(parsed.uri); } catch {}
        result.push(parsed);
      }
    }
  }
  return [...new Map(result.map(node => [node.id, node])).values()].slice(0, 3000);
}
function renderCatalogSources() {
  $('#catalogSourcesList').innerHTML = catalogSources.map(source => {
    const status = catalogSourceStatus[source.id] || {};
    const nodeCount = catalogNodes.filter(node => node.sourceUrl === source.url).length;
    const time = status.updatedAt ? new Date(status.updatedAt).toLocaleString('ru-RU', { dateStyle: 'short', timeStyle: 'short' }) : 'не обновлялся';
    return `<div class="catalog-source-row"><span class="source-dot ${status.error ? 'error' : status.updatedAt ? 'ready' : ''}"></span><div class="source-copy"><strong>${escapeHtml(source.name)}</strong><small><a class="source-link" href="${escapeAttr(source.url)}" target="_blank" rel="noopener noreferrer">${escapeHtml(source.url)}</a></small></div><span class="source-count">${nodeCount} узлов</span><span class="source-time">${escapeHtml(time)}</span>${status.error ? `<small class="source-error">${escapeHtml(status.error)}</small>` : ''}<button class="source-fetch" data-refresh-source="${escapeAttr(source.id)}">Скачать / обновить</button>${source.custom ? `<button class="source-remove" data-remove-source="${escapeAttr(source.id)}" aria-label="Удалить источник">×</button>` : ''}</div>`;
  }).join('') + '<div class="source-group-label">Белые списки · встроены в приложение</div>' + WHITELIST_RULESETS.map(rule => `<div class="catalog-source-row"><span class="source-dot ready"></span><div class="source-copy"><strong>${escapeHtml(rule.tag)} · белый список</strong><small><a class="source-link" href="${escapeAttr(rule.url)}" target="_blank" rel="noopener noreferrer">${escapeHtml(rule.url)}</a></small></div><span class="source-count">встроено в APK</span><span class="source-time">обновляется при сборке</span></div>`).join('');
  document.querySelectorAll('[data-refresh-source]').forEach(button => button.addEventListener('click', () => refreshCatalog(true, button.dataset.refreshSource)));
  document.querySelectorAll('[data-remove-source]').forEach(button => button.addEventListener('click', () => {
    const source = catalogSources.find(item => item.id === button.dataset.removeSource);
    catalogSources = catalogSources.filter(item => item.id !== button.dataset.removeSource);
    catalogNodes = catalogNodes.filter(node => node.sourceUrl !== source?.url);
    localStorage.setItem('live-tg-github-sources', JSON.stringify(catalogSources.filter(item => item.custom)));
    persistCatalog();
    renderCatalog();
    showToast('Источник удалён');
  }));
}
function persistCatalog() {
  try {
    localStorage.setItem('live-tg-github-nodes', JSON.stringify(catalogNodes.filter(node => BUILTIN_SOURCE_URLS.has(node.sourceUrl)).slice(0, 3000)));
    localStorage.setItem('live-tg-github-status', JSON.stringify(catalogSourceStatus));
  } catch { showToast('Каталог не помещается в память браузера — удалите лишние источники'); }
}
function renderCatalog() {
  renderCatalogSources();
  for (const node of catalogNodes) {
    if (!node.outbound && node.uri) { try { node.outbound = proxyUriToOutbound(node.uri); } catch {} }
  }
  const sorted = [...catalogNodes].sort((a, b) => {
    const aReachable = a.availability === 'reachable';
    const bReachable = b.availability === 'reachable';
    if (aReachable !== bReachable) return aReachable ? -1 : 1;
    if (aReachable && bReachable && Number(a.latencyMs || 0) !== Number(b.latencyMs || 0)) return Number(a.latencyMs || 0) - Number(b.latencyMs || 0);
    return (a.country || 'ZZ').localeCompare(b.country || 'ZZ') || a.name.localeCompare(b.name, 'ru');
  });
  $('#catalogNodeTitle').textContent = `Найденные узлы · ${sorted.length}`;
  const latest = Object.values(catalogSourceStatus).map(item => item.updatedAt).filter(Boolean).sort().at(-1);
  $('#catalogUpdatedAt').textContent = latest ? `Обновлено ${new Date(latest).toLocaleString('ru-RU', { dateStyle: 'short', timeStyle: 'short' })}` : 'Ещё не обновлялись';
  const protocol = $('#catalogProtocolFilter').value;
  const query = $('#catalogSearch').value.trim().toLowerCase();
  const whiteSet = new Set(nodeLists.white);
  const blackSet = new Set(nodeLists.black);
  const matchesSearch = node => (protocol === 'all' || node.protocol === protocol) && (!query || `${node.name} ${node.country} ${node.host}`.toLowerCase().includes(query));
  const matchesList = node => {
    const w = whiteSet.has(node.id);
    const b = blackSet.has(node.id);
    if (catalogListFilter === 'white') return w && !b;
    if (catalogListFilter === 'black') return b && !w;
    if (catalogListFilter === 'universal') return w && b;
    return !b;
  };
  const shown = sorted.filter(node => matchesSearch(node) && matchesList(node)).slice(0, 500);
  $('#catalogNodesList').innerHTML = shown.length ? shown.map(node => {
    const isWhite = whiteSet.has(node.id);
    const isBlack = blackSet.has(node.id);
    const isMain = node.id === activeCatalogNodeId;
    const isUniversal = isWhite && isBlack;
    const badges = `${isMain ? '<span class="node-badge badge-main">ГЛАВНАЯ</span>' : ''}${isUniversal ? '<span class="node-badge badge-universal">УНИВЕРСАЛЬНЫЙ</span>' : isWhite ? '<span class="node-badge badge-white">БЕЛЫЙ</span>' : isBlack ? '<span class="node-badge badge-black">ЧЁРНЫЙ</span>' : ''}`;
    return `
    <article class="catalog-node"><span class="node-flag" title="${escapeAttr(node.country || 'Страна не определена')}">${countryFlag(node.country)}</span><div class="node-protocol ${escapeAttr(node.protocol)}">${escapeHtml(node.protocol.toUpperCase())}</div><div class="node-copy"><strong>${escapeHtml(node.name)}${badges}</strong><small>${escapeHtml(node.country ? `${node.country} · ` : '')}${escapeHtml(node.host)}${node.port ? `:${escapeHtml(node.port)}` : ''}</small></div><span class="node-status ${escapeAttr(node.availability || 'untested')}">${node.availability === 'reachable' ? 'TCP ОТВЕЧАЕТ · ' + (node.latencyMs || 0) + 'мс' : node.availability === 'udp-unknown' ? 'UDP НЕ ПРОВЕРЕН' : node.availability === 'unreachable' ? 'НЕТ ОТВЕТА' : 'НЕ ПРОВЕРЕН'}</span>${node.outbound ? `<button class="copy-button connect-node-button" data-connect-node="${escapeAttr(node.id)}">Подключить через sing-box</button>` : ''}<span class="node-list-actions"><button class="copy-button node-main-btn${isMain ? ' active' : ''}" data-main-node="${escapeAttr(node.id)}" title="Выбирать этот узел большой кнопкой на главном экране">${isMain ? 'На главной ✓' : 'На главный экран'}</button><button class="copy-button node-white-btn${isWhite ? ' active' : ''}" data-list-white="${escapeAttr(node.id)}" title="Белый список: доверенные узлы. Если узел также в чёрном списке — он универсальный">${isWhite ? 'В белом списке ✓' : 'В белый список'}</button><button class="copy-button node-black-btn${isBlack ? ' active' : ''}" data-list-black="${escapeAttr(node.id)}" title="Чёрный список: скрывать везде. Если узел также в белом списке — он универсальный">${isBlack ? 'В чёрном списке ✓' : 'В чёрный список'}</button></span><button class="copy-button" data-copy-node="${escapeAttr(node.id)}">${node.uri ? 'Копировать ссылку' : 'Копировать профиль'}</button></article>`;
  }).join('') : `<div class="apps-empty">${catalogNodes.length ? (catalogListFilter === 'white' ? 'Белый список пуст. Во вкладке «Каталог» нажмите «В белый список» у нужного узла.' : catalogListFilter === 'black' ? 'Чёрный список пуст. Во вкладке «Каталог» нажмите «В чёрный список» у узла, который нужно скрыть.' : catalogListFilter === 'universal' ? 'Нет универсальных узлов. Чтобы узел стал универсальным, добавьте его и в белый, и в чёрный список кнопками у узла во вкладке «Каталог».' : 'По текущим фильтрам ничего не найдено. Попробуйте другой запрос.') : 'Нажмите «Скачать / обновить источники», чтобы загрузить узлы из GitHub.'}</div>`;
  document.querySelectorAll('[data-copy-node]').forEach(button => button.addEventListener('click', () => {
    const node = catalogNodes.find(item => item.id === button.dataset.copyNode);
    if (node) copyText(node.uri || JSON.stringify(node.outbound, null, 2));
  }));
  document.querySelectorAll('[data-connect-node]').forEach(button => button.addEventListener('click', () => connectCatalogNode(button.dataset.connectNode)));
  document.querySelectorAll('[data-main-node]').forEach(button => button.addEventListener('click', () => setActiveCatalogNode(button.dataset.mainNode === activeCatalogNodeId ? '' : button.dataset.mainNode)));
  document.querySelectorAll('[data-list-white]').forEach(button => button.addEventListener('click', () => toggleNodeList(button.dataset.listWhite, 'white')));
  document.querySelectorAll('[data-list-black]').forEach(button => button.addEventListener('click', () => toggleNodeList(button.dataset.listBlack, 'black')));
  const nfW = document.getElementById('nfWhiteCount'); if (nfW) nfW.textContent = nodeLists.white.filter(id => !blackSet.has(id)).length;
  const nfB = document.getElementById('nfBlackCount'); if (nfB) nfB.textContent = nodeLists.black.filter(id => !whiteSet.has(id)).length;
  const nfU = document.getElementById('nfUniversalCount'); if (nfU) nfU.textContent = nodeLists.white.filter(id => blackSet.has(id)).length;
  updateHomePing();
}
async function copyText(value) {
  try { await navigator.clipboard.writeText(value); showToast('Ссылка скопирована'); }
  catch { showToast('Браузер не разрешил доступ к буферу обмена'); }
}
function stableNodeProfileId(id) {
  let hash = 2166136261;
  for (const char of String(id)) { hash ^= char.charCodeAt(0); hash = Math.imul(hash, 16777619); }
  return `catalog-${(hash >>> 0).toString(16)}`;
}
async function connectCatalogNode(nodeId) {
  if (!singBoxVpn || !window.Capacitor?.isNativePlatform?.()) {
    notifyUser({ severity: 'warning', code: 'SB-001', stage: 'Мост к sing-box недоступен', title: 'sing-box доступен только в Android-приложении', message: 'Подключение sing-box доступно в установленном Android-приложении (Capacitor-плагин SingBoxVpn не найден).', source: 'sing-box' });
    return;
  }
  if (singBoxConnectInFlight) {
    notifyUser({ severity: 'warning', title: 'Подключение уже выполняется', message: 'Подождите: предыдущий запуск sing-box ещё не завершился.', source: 'sing-box' });
    return;
  }
  const node = catalogNodes.find(item => item.id === nodeId);
  if (!node) {
    notifyUser({ severity: 'warning', title: 'Узел не найден', message: 'Узел уже удалён из каталога; обновите список.', source: 'catalog' });
    return;
  }
  let outbound = node.outbound;
  try { if (!outbound && node.uri) outbound = proxyUriToOutbound(node.uri); }
  catch (error) {
    reportError(error, 'Не удалось разобрать конфигурацию узла', 'sing-box', {
      Узел: node.name, Протокол: node.protocol, Адрес: `${node.host}:${node.port || ''}`
    });
    return;
  }
  if (!outbound) {
    notifyUser({ severity: 'warning', title: 'Формат узла не поддерживается для подключения', message: 'Этот формат пока можно только просмотреть или скопировать.', source: 'sing-box', details: { Узел: node.name, Протокол: node.protocol } });
    return;
  }
  const savedApplications = currentRouteApps();
  let includedApplications = [...new Set(Array.isArray(savedApplications) ? savedApplications : [])].filter(value => typeof value === 'string' && /^[A-Za-z0-9_.]+$/.test(value));
  if (!includedApplications.length && typeof appSelections === 'object' && appSelections) {
    const fallback = appSelections[selectedId] || Object.values(appSelections).find(v => Array.isArray(v) && v.length);
    if (Array.isArray(fallback)) includedApplications = [...new Set(fallback)].filter(value => typeof value === 'string' && /^[A-Za-z0-9_.]+$/.test(value));
  }
  if (!includedApplications.length) {
    showView('routing');
    addConnectLog('Подключение остановлено: не выбраны приложения для VPN', 'error', 'ERR-NO-APPS');
    notifyUser({ severity: 'warning', code: 'ERR-NO-APPS', title: 'Не выбраны приложения для VPN', message: 'Сначала отметьте приложения в разделе «Маршрутизация», затем вернитесь в каталог и нажмите подключение ещё раз.', source: 'sing-box', details: { Узел: node.name } });
    return;
  }
  const button = [...document.querySelectorAll('[data-connect-node]')].find(item => item.dataset.connectNode === nodeId);
  singBoxConnectInFlight = true;
  if (button) { button.disabled = true; button.textContent = 'Подключаем…'; }
  addConnectLog(`Подключение узла «${node.name}» (${node.host}:${node.port || ''}, ${node.protocol})`, 'info', 'CONNECT');
  showConnectStages();
  let startRequested = false;
  try {
    // Android permits only one active VPN at a time. Stop any existing tunnel cleanly first.
    const wgStatus = nativeVpn ? await nativeVpn.status() : { state: 'disconnected' };
    const sbStatus = await singBoxVpn.status();
    if (wgStatus.state === 'connected' || wgStatus.state === 'connecting') await nativeVpn.disconnect();
    if (sbStatus.state === 'connected' || sbStatus.state === 'connecting') await singBoxVpn.disconnect();
    if (wgStatus.state === 'connected' || wgStatus.state === 'connecting' || sbStatus.state === 'connected' || sbStatus.state === 'connecting') {
      await new Promise(resolve => setTimeout(resolve, 400));
    }
    const id = stableNodeProfileId(node.id);
    const failoverOutbounds = collectSingBoxFailoverOutbounds(node);
    if (!failoverOutbounds.length) failoverOutbounds.push({ ...JSON.parse(JSON.stringify(outbound)), tag: 'proxy-1' });
    const config = buildSingBoxConfig(failoverOutbounds, includedApplications);
    await singBoxVpn.saveNode({ id, name: node.name, config: JSON.stringify(config) });
    addConnectLog(`Приложений через VPN: ${includedApplications.length}; резервных узлов: ${Math.max(0, failoverOutbounds.length - 1)}`, 'info');
    const attemptStart = Date.now();
    await singBoxVpn.connect({ id, includedApplications });
    startRequested = true;
    let engineStatus = { state: 'connecting' };
    let lastPhaseSignature = '';
    let lastPhaseChangeAt = Date.now();
    for (let attempt = 0; attempt < 240; attempt++) {
      await new Promise(resolve => setTimeout(resolve, 500));
      engineStatus = await singBoxVpn.status();
      if (engineStatus.state === 'connected') break;
      if (engineStatus.state === 'error') throw new Error(engineStatus.error || 'sing-box не смог запустить этот профиль');
      if (engineStatus.state === 'disconnected') {
        const statusUpdatedAt = Number(engineStatus.updatedAt || 0);
        // Ignore a stale "disconnected" written before this attempt (previous
        // session) while the service is still starting up.
        if (!statusUpdatedAt || statusUpdatedAt < attemptStart - 2000) continue;
        throw new Error(engineStatus.error || 'Android остановил VPN-службу до установления туннеля. Разрешение VPN при этом могло быть уже выдано — подробности и фаза остановки смотрите в отчёте для диагностики ниже.');
      }
      const phaseMatch = String(engineStatus.error || '').match(/SB-\d{3}[a-z]?/);
      const phaseCode = phaseMatch ? phaseMatch[0] : '';
      const phaseLine = String(engineStatus.error || '').split('\n')[0].replace(/· ЗАВИСЛО.*$/, '').trim();
      const signature = phaseCode + '|' + phaseLine;
      if (signature !== lastPhaseSignature) {
        const previousPhase = lastPhaseSignature.split('|')[0];
        lastPhaseSignature = signature;
        lastPhaseChangeAt = Date.now();
        if (phaseCode === 'SB-000' && previousPhase && previousPhase !== 'SB-000') {
          addConnectLog('Процесс службы перезапущен, инициализация libbox повторяется', 'warn', 'SB-021');
        }
        if (phaseCode) setConnectStage(phaseCode, phaseLine);
      } else if (attempt > 10 && Date.now() - lastPhaseChangeAt > 20000) {
        const code = phaseCode === 'SB-021' ? 'SB-021' : 'ERR-STALE';
        addConnectLog('Служба перестала обновлять статус дольше 20 секунд на фазе ' + (phaseCode || 'неизвестна'), 'error', code);
        String(engineStatus.error || '').split('\n').slice(0, 40).forEach(line => { const text = line.trim(); if (text) addConnectLog(text.slice(0, 240), 'warn', code); });
        finishConnectStages(false);
        const staleMessage = `Служба sing-box перестала обновлять статус на фазе ${phaseLine || 'SB-UNKNOWN'}. Код: ${code}. Процесс службы мог умереть при создании объекта libbox — полный ход подключения смотрите во вкладке «Лог».`;
        throw new Error(staleMessage + '\n' + String(engineStatus.error || '').split('\n').slice(0, 14).join('\n').slice(0, 900));
      }
    }
    setConnectStage('VERIFY', 'VPN-интерфейс создан, проверяем трафик через прокси');
    if (engineStatus.state !== 'connected') throw new Error(`VPN не запустился за 120 секунд (с учётом автоматических перезапусков службы). Код и этап: ${engineStatus.error || 'SB-UNKNOWN · приложение не получило состояние службы'}. Полный ход — во вкладке «Лог».`);
    // Check once more so immediate libbox errors after TUN creation are shown to the user.
    await new Promise(resolve => setTimeout(resolve, 1000));
    engineStatus = await singBoxVpn.status();
    if (engineStatus.state === 'error' || engineStatus.state === 'disconnected') {
      throw new Error(engineStatus.error || 'VPN-служба завершилась сразу после запуска. Узел или его профиль может быть несовместим.');
    }
    // Туннель поднят — теперь проверяем, что узел реально пропускает трафик
    // (generate_204 через прокси по Clash API). Мёртвый бесплатный узел часто
    // отвечает на TCP, но не работает на уровне VLESS: без этой проверки
    // приложения бесконечно «подключаются», а sing-box рапортует SUCCESS.
    const tunnelCheck = await verifyTunnelDelay(failoverOutbounds.map(outbound => outbound.tag));
    const tunnelDelay = tunnelCheck.delay;
    lastTunnelDelayMs = tunnelDelay;
    if (tunnelDelay) lastTunnelPingAt = Date.now();
    finishConnectStages(true);
    tunnelCheck.attempts.filter(attempt => !attempt.ok).forEach(attempt => addConnectLog(`Проверка ${attempt.tag}: ${attempt.httpStatus ? 'HTTP ' + attempt.httpStatus : 'нет ответа'} ${String(attempt.error || attempt.body || '').slice(0, 160)}`, 'warn', tunnelCheck.clashReachable ? 'ERR-TUN-TRAFFIC' : 'ERR-CLASH-API'));
    if (tunnelCheck.aliveTag) addConnectLog(`Живой узел найден: ${tunnelCheck.aliveTag} (${tunnelDelay} мс)`, 'ok');
    addConnectLog(tunnelDelay ? `Туннель работает, задержка через прокси: ${tunnelDelay} мс` : 'Туннель поднят, но проверка трафика через прокси не пройдена', tunnelDelay ? 'ok' : 'error', tunnelDelay ? '' : (tunnelCheck.clashReachable ? 'ERR-TUN-TRAFFIC' : 'ERR-CLASH-API'));
    activeVpnEngine = 'singbox';
    routeVpnActive = true;
    renderRouteProfileState();
    updateHomePing();
    if (tunnelDelay) startTunnelPingLoop();
    $('#statusKicker').textContent = failoverOutbounds.length > 1 ? 'SING-BOX VPN · АВТОПЕРЕКЛЮЧЕНИЕ' : 'SING-BOX VPN · ОДИН УЗЕЛ';
    $('#statusTitle').textContent = failoverOutbounds.length > 1 ? 'Автопереключение включено' : `VPN · ${node.name}`;
    $('#statusSub').textContent = (failoverOutbounds.length > 1
      ? `sing-box проверяет резервные узлы и переключается при сбое; приложений через VPN: ${includedApplications.length}.`
      : `В каталоге нет резервного узла; приложений через VPN: ${includedApplications.length}.`)
      + (tunnelDelay ? ` Задержка через туннель: ${tunnelDelay} мс.` : ' Проверка трафика через туннель не пройдена — узел может быть мёртв.');
    $('#statusOrb').classList.add('connected');
    $('#connectText').textContent = 'Отключить';
    $('#connectButton').classList.add('is-connected');
    notifyUser({
      severity: 'success', title: 'Подключено через sing-box',
      message: `sing-box запущен · приложений через VPN: ${includedApplications.length}`,
      source: 'sing-box',
      details: { Узел: node.name, Протокол: node.protocol, 'Резервных узлов': Math.max(0, failoverOutbounds.length - 1), 'Задержка через туннель': tunnelDelay ? `${tunnelDelay} мс` : 'не пройдена', ...(engineStatus.tunDiag ? { TUN: String(engineStatus.tunDiag).slice(0, 600) } : {}) }
    });
    if (!tunnelDelay) {
      notifyUser({
        severity: 'error', code: tunnelCheck.clashReachable ? 'ERR-TUN-TRAFFIC' : 'ERR-CLASH-API', title: 'Туннель поднят, но трафик не идёт',
        message: 'sing-box запущен и VPN-интерфейс создан, но проверка через прокси (generate_204) не пройдена. Чаще всего такой бесплатный узел мёртв на уровне протокола: TCP-порт отвечает, а VLESS-соединение не устанавливается. Либо у узла не работает DNS. Попробуйте подключить другой узел кнопкой «Подключить через sing-box» у другого узла в каталоге.',
        source: 'sing-box',
        details: { Узел: node.name, Протокол: node.protocol, Адрес: `${node.host}:${node.port || ''}`, 'Приложений через VPN': includedApplications.length, 'Проверка Clash API': tunnelCheck.attempts.map(attempt => attempt.tag + ': ' + (attempt.ok ? attempt.delay + 'мс' : (attempt.httpStatus ? 'HTTP ' + attempt.httpStatus : String(attempt.error || 'нет ответа').slice(0, 60)))).join('; ').slice(0, 500), ...(engineStatus.tunDiag ? { TUN: String(engineStatus.tunDiag).slice(0, 600) } : {}) }
      });
    }
  } catch (error) {
    console.error('sing-box catalog connect failed', error);
    const failedText = error?.message || '';
    const derivedCode = failedText.includes('SB-021') ? 'SB-021'
      : /перестала обновлять статус/.test(failedText) ? 'ERR-STALE'
      : /120 секунд|45 секунд/.test(failedText) ? 'ERR-TIMEOUT'
      : /разрешение VPN|Системное разрешение/.test(failedText) ? 'ERR-PERMISSION'
      : 'ERR-CONFIG';
    // При флаки-инициализации libbox (SB-021/ERR-STALE) НЕ гасим службу:
    // она сама перезапускается с сохранённым конфигом до 5 раз, а
    // watchForLateConnect подхватит успех в фоне.
    if (startRequested && derivedCode !== 'SB-021' && derivedCode !== 'ERR-STALE') { try { await singBoxVpn.disconnect(); } catch {} }
    finishConnectStages(false);
    addConnectLog(failedText.split('\n')[0].slice(0, 300), 'error', derivedCode);
    if (startRequested && (derivedCode === 'SB-021' || derivedCode === 'ERR-STALE')) watchForLateConnect();
    /* Раньше сюда падал только зелёный тост на 2,5 с — например
       «VPN не запустился за 45 секунд. Код и этап: SB-021 · …».
       Теперь это постоянная запись во вкладке «Оповещения». */
    const failedMessage = error?.message || 'Не удалось запустить sing-box; приложение продолжает работать';
    /* Watchdog-дамп зависшего нативного потока («ЗАВИСЛО Nс …\n<стек>») тоже
       выносим в детали карточки, чтобы он не потерялся в длинном сообщении. */
    const dumpStart = failedMessage.indexOf('\n');
    const stackDump = dumpStart > 0
      ? failedMessage.slice(dumpStart + 1).replace(/\n\. Сообщите[^\n]*$/, '').trim()
      : '';
    reportError(error, /VPN не запустился/.test(failedMessage) ? 'VPN не запустился' : 'Ошибка запуска sing-box', 'sing-box', {
      Узел: node.name, Протокол: node.protocol, Адрес: `${node.host}:${node.port || ''}`,
      'Приложений через VPN': includedApplications.length,
      ...(stackDump ? { 'Стек зависшего потока': stackDump.slice(0, 1800) } : {}),
      'Logcat': 'adb logcat -s LiveTGProxySingBox (фазы SB-010…SB-090 покажут, где поток остановился)'
    });
  } finally {
    singBoxConnectInFlight = false;
    if (button) { button.disabled = false; button.textContent = 'Подключить через sing-box'; }
  }
}
async function probeCatalogNodes(force = false) {
  if (!singBoxVpn || !window.Capacitor?.isNativePlatform?.()) return { checked: 0, removed: 0, skipped: catalogNodes.length, pending: 0, unavailable: true };
  const now = Date.now();
  if (!force && now - catalogLastProbeAt < 20 * 60 * 1000) return { checked: 0, removed: 0, skipped: 0 };
  const allCandidates = catalogNodes.filter(node => node.host && node.port && !nodeLists.black.includes(node.id)).sort((a, b) => Date.parse(a.checkedAt || 0) - Date.parse(b.checkedAt || 0));
  const candidates = allCandidates.slice(0, 12);
  if (!candidates.length) return { checked: 0, removed: 0, skipped: 0, udpSkipped: 0, pending: 0 };
  $('#catalogNodeTitle').textContent = `Проверяем доступность · ${candidates.length}`;
  const results = [];
  for (let offset = 0; offset < candidates.length; offset += 100) {
    const batch = candidates.slice(offset, offset + 100).map(node => ({ id: node.id, host: node.host, port: Number(node.port), protocol: node.protocol }));
    const response = await singBoxVpn.probeNodes({ nodes: batch });
    results.push(...(response.results || []));
  }
  const byId = new Map(results.map(result => [result.id, result]));
  let removed = 0;
  const kept = [];
  for (const node of catalogNodes) {
    const result = byId.get(node.id);
    if (!result) { kept.push(node); continue; }
    node.checkedAt = new Date(now).toISOString();
    node.availability = result.status;
    node.availabilityDetail = result.detail || '';
    node.latencyMs = Number(result.latencyMs || 0);
    if (result.status === 'unreachable') { removed++; continue; }
    kept.push(node);
  }
  catalogNodes = kept;
  catalogLastProbeAt = now;
  try { localStorage.setItem('live-tg-github-last-probe', String(now)); } catch {}
  persistCatalog();
  renderCatalog();
  const udpSkipped = results.filter(result => result.status === 'udp-unknown').length;
  return { checked: results.length - udpSkipped, removed, skipped: Math.max(0, catalogNodes.length - allCandidates.length), udpSkipped, pending: Math.max(0, allCandidates.length - candidates.length) };
}
async function refreshCatalog(force = true, onlySourceId = null) {
  if (catalogRefreshPromise) return catalogRefreshPromise;
  const dueSources = catalogSources.filter(source => {
    if (onlySourceId && source.id !== onlySourceId) return false;
    const updatedAt = catalogSourceStatus[source.id]?.updatedAt;
    return force || !updatedAt || Date.now() - Date.parse(updatedAt) >= 6 * 60 * 60 * 1000 || (source.custom && !catalogNodes.some(node => node.sourceUrl === source.url));
  });
  if (!dueSources.length) { renderCatalog(); return; }
  const refreshButton = $('#refreshCatalog');
  catalogRefreshPromise = (async () => {
    refreshButton.disabled = true;
    refreshButton.innerHTML = '<span>↻</span> Скачиваем источники…';
    let added = 0;
    let successful = 0;
    let failed = 0;
    try {
      for (const source of dueSources) {
        const existing = new Map(catalogNodes.map(node => [node.id, node]));
        try {
          const parsedUrl = new URL(source.url);
          if (parsedUrl.protocol !== 'https:') throw new Error('Подписки должны использовать HTTPS');
          let text;
          if (singBoxVpn && window.Capacitor?.isNativePlatform?.()) {
            const response = await singBoxVpn.fetchSubscription({ url: source.url });
            text = response.content;
          } else {
            const response = await fetch(source.url, { cache: 'no-store', redirect: 'follow', headers: { Accept: 'text/plain, application/yaml, application/json' } });
            if (!response.ok) throw new Error(`Сервер ответил ${response.status}`);
            if (new URL(response.url).protocol !== 'https:') throw new Error('Небезопасное перенаправление заблокировано');
            text = await response.text();
          }
          if (typeof text !== 'string' || !text.trim()) throw new Error('Источник вернул пустой список; прежние узлы сохранены');
          if (text.length > 2_000_000) throw new Error('Файл источника больше 2 МБ');
          const nodes = extractProxyLines(text);
          if (!nodes.length) throw new Error('Источник скачан, но поддерживаемые узлы не найдены; прежний список сохранён');
          for (const node of nodes) {
            node.sourceUrl = source.url;
            node.availability = 'untested';
            node.checkedAt = '';
            if (!existing.has(node.id) || existing.get(node.id).sourceUrl !== source.url) added++;
          }
          // Only replace this source after a complete, successful parse.
          const merged = new Map(catalogNodes.filter(node => node.sourceUrl !== source.url).map(node => [node.id, node]));
          for (const node of nodes) merged.set(node.id, node);
          catalogNodes = [...merged.values()].slice(0, 3000);
          catalogSourceStatus[source.id] = { updatedAt: new Date().toISOString(), count: nodes.length, error: '' };
          successful++;
        } catch (error) {
          failed++;
          catalogSourceStatus[source.id] = { ...(catalogSourceStatus[source.id] || {}), error: error?.message || 'Ошибка загрузки' };
        }
        persistCatalog();
        renderCatalog();
      }
      showToast(`Источников загружено: ${successful}/${dueSources.length} · новых узлов: ${added} · всего: ${catalogNodes.length}${failed ? ` · ошибок: ${failed}` : ''}`);
    } catch (error) {
      console.error('Catalog refresh failed', error);
      reportError(error, 'Не удалось обновить каталог', 'catalog', { Примечание: 'Сохранённые узлы оставлены без изменений' });
    } finally {
      refreshButton.disabled = false;
      refreshButton.innerHTML = '<span>↻</span> Скачать / обновить источники';
      catalogRefreshPromise = null;
    }
  })();
  return catalogRefreshPromise;
}
$('#refreshCatalog').addEventListener('click', () => refreshCatalog(true));
$('#probeCatalog').addEventListener('click', async event => {
  const button = event.currentTarget;
  button.disabled = true;
  button.textContent = 'Проверяем пинг…';
  try {
    const result = await probeCatalogNodes(true);
    if (result.unavailable) {
      showToast('Проверка пинга узлов доступна в Android-приложении');
      return;
    }
    const parts = [`TCP-проверено: ${result.checked}`, `без ответа удалено: ${result.removed}`];
    if (result.udpSkipped) parts.push(`UDP пропущено: ${result.udpSkipped}`);
    if (result.pending) parts.push(`осталось проверить: ${result.pending}`);
    if (result.skipped) parts.push(`без адреса/порта: ${result.skipped}`);
    showToast(parts.join(' · '));
  } catch (error) { reportError(error, 'Не удалось обновить пинг', 'catalog'); }
  finally { button.disabled = false; button.innerHTML = '<span>◉</span> Обновить пинг'; }
});
$('#catalogProtocolFilter').addEventListener('change', renderCatalog);
document.querySelectorAll('[data-nodefilter]').forEach(button => button.addEventListener('click', () => {
  catalogListFilter = button.dataset.nodefilter;
  document.querySelectorAll('[data-nodefilter]').forEach(b => b.classList.toggle('active', b === button));
  renderCatalog();
}));
$('#catalogSearch').addEventListener('input', renderCatalog);
$('#subscriptionFile').addEventListener('change', async event => {
  const file = event.target.files?.[0];
  if (!file) return;
  try {
    if (file.size > 2_000_000) throw new Error('Файл больше 2 МБ');
    const text = await file.text();
    const nodes = extractProxyLines(text);
    if (!nodes.length) throw new Error('Не найдено поддерживаемых URI, Clash YAML или sing-box JSON');
    const sourceUrl = `file:${file.name}`;
    const existing = new Map(catalogNodes.map(node => [node.id, node]));
    for (const node of nodes) { node.sourceUrl = sourceUrl; existing.set(node.id, node); }
    catalogNodes = [...existing.values()].slice(0, 3000);
    catalogSourceStatus[sourceUrl] = { updatedAt: new Date().toISOString(), count: nodes.length, error: '' };
    persistCatalog(); renderCatalog();
    showToast(`Импортировано профилей: ${nodes.length}`);
  } catch (error) { reportError(error, 'Не удалось импортировать файл', 'catalog'); }
  event.target.value = '';
});
$('#addCatalogSourceForm').addEventListener('submit', event => {
  event.preventDefault();
  const url = $('#catalogSourceUrl').value.trim();
  try {
    const parsed = new URL(url);
    if (parsed.protocol !== 'https:' || !parsed.hostname || parsed.username || parsed.password) throw new Error();
  } catch {
    showToast('Добавьте ссылку на подписку по HTTPS без логина и пароля в URL');
    return;
  }
  if (catalogSources.some(source => source.url === url)) { showToast('Такая подписка уже добавлена'); return; }
  const parsed = new URL(url);
  const source = { id: `custom-${Date.now()}`, name: `${parsed.hostname} · ${parsed.pathname.split('/').filter(Boolean).at(-1) || 'subscription'}`, url, custom: true };
  catalogSources.push(source);
  localStorage.setItem('live-tg-github-sources', JSON.stringify(catalogSources.filter(item => item.custom)));
  $('#catalogSourceUrl').value = '';
  renderCatalog();
  refreshCatalog(true);
});
function openCatalog() {
  // Keep navigation lightweight: network downloads and endpoint probes run only after
  // the user explicitly taps a catalog action, never just by opening this tab.
  try { renderCatalog(); }
  catch (error) {
    console.error('Could not render the local catalog', error);
    showToast('Не удалось показать каталог. Попробуйте очистить его список и открыть снова.');
  }
  /* build-82: если каталог пуст (первый запуск) — сразу скачать источники с GitHub. */
  if (!catalogNodes.length) refreshCatalog(false);
}
/* build-81: разовая инициализация на загрузке (не внутри showView — иначе
   слушатели плотности плодились бы при каждой навигации). */
syncHomeOverview();
syncHomeRegion();
renderWhitelistState();
try { renderCatalog(); } catch {}
(function initDensity() {
  let compact = false;
  try { compact = localStorage.getItem('live-tg-compact') === '1'; } catch {}
  const apply = () => {
    document.body.classList.toggle('compact-mode', compact);
    const t = document.getElementById('densityToggle');
    if (t) { t.classList.toggle('on', compact); t.setAttribute('aria-pressed', String(compact)); }
  };
  apply();
  document.getElementById('densityToggle')?.addEventListener('click', () => {
    compact = !compact;
    try { localStorage.setItem('live-tg-compact', compact ? '1' : '0'); } catch {}
    apply();
    showToast(compact ? 'Компактный вид включён' : 'Компактный вид выключен');
  });
})();
