const baseServers = [
  { id: 'hel', name: 'Хельсинки', country: 'Финляндия', flag: '🇫🇮', ping: 24, city: 'Helsinki', tag: 'Популярный' },
  { id: 'sto', name: 'Стокгольм', country: 'Швеция', flag: '🇸🇪', ping: 38, city: 'Stockholm' },
  { id: 'fra', name: 'Франкфурт', country: 'Германия', flag: '🇩🇪', ping: 52, city: 'Frankfurt' },
  { id: 'ams', name: 'Амстердам', country: 'Нидерланды', flag: '🇳🇱', ping: 67, city: 'Amsterdam' }
];
const stored = (() => { try { return JSON.parse(localStorage.getItem('proxylive-servers') || '[]'); } catch { return []; } })();
let servers = [...baseServers, ...stored];
let selectedId = localStorage.getItem('proxylive-selected') || 'hel';
if (!servers.some(server => server.id === selectedId)) selectedId = 'hel';
let isConnected = false;
let isConnecting = false;
let sortFast = true;
let traffic = 0;
let toastTimer;
const $ = selector => document.querySelector(selector);
const selected = () => servers.find(server => server.id === selectedId) || servers[0];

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
  const count = String(servers.length).padStart(2, '0');
  $('#serverCount').textContent = count;
  $('#serverViewCount').textContent = `${servers.length} ${plural(servers.length, 'доступная локация', 'доступные локации', 'доступных локаций')}`;
  const current = selected();
  $('#selectedFlag').textContent = current.flag || '🌐';
  $('#selectedLocation').textContent = current.name;
  $('#selectedDetails').textContent = `${current.country || 'Пользовательский сервер'} · #${String(servers.indexOf(current) + 1).padStart(2, '0')}`;
  $('#latencyValue').textContent = Number.isFinite(current.ping) ? current.ping : '—';
  if (!isConnected && !isConnecting) {
    $('#connectText').textContent = current.custom ? 'В Telegram' : 'Подключить';
    $('#statusSub').textContent = current.custom ? 'Передайте параметры этого прокси в Telegram одним нажатием.' : 'Выберите сервер и оставайтесь на связи.';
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
function showView(name) {
  document.querySelectorAll('.view').forEach(view => {
    const active = view.id === `${name}View`;
    view.classList.toggle('active', active);
    view.style.display = active ? 'block' : 'none';
  });
  document.querySelectorAll('.nav-item').forEach(button => button.classList.toggle('active', button.dataset.view === name));
  const labels = { overview: 'Обзор', servers: 'Серверы', generator: 'Генератор', catalog: 'Каталог узлов', routing: 'Маршрутизация', settings: 'Настройки' };
  $('#pageCrumb').textContent = labels[name] || 'Обзор';
  if (name === 'catalog') openCatalog();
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
    $('#statusSub').textContent = `Проверяем маршрут через ${selected().name}.`;
    $('#connectText').textContent = 'Подключение';
    button.disabled = true;
  } else if (isConnected) {
    $('#statusKicker').textContent = 'СОЕДИНЕНИЕ АКТИВНО · ДЕМО';
    $('#statusTitle').textContent = 'Вы на связи';
    $('#statusSub').textContent = `Демонстрационная сессия через ${selected().name}.`;
    $('#connectText').textContent = 'Отключить';
    button.disabled = false;
  } else {
    $('#statusKicker').textContent = 'СОЕДИНЕНИЕ НЕ АКТИВНО';
    $('#statusTitle').textContent = 'Готовы подключиться?';
    $('#statusSub').textContent = 'Выберите сервер и оставайтесь на связи.';
    $('#connectText').textContent = selected().custom ? 'В Telegram' : 'Подключить';
    button.disabled = false;
  }
}
function connect() {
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
function showToast(text) { $('#toastText').textContent = text; const toast = $('#toast'); toast.classList.add('show'); clearTimeout(toastTimer); toastTimer = setTimeout(() => toast.classList.remove('show'), 2500); }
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
    if (vpnProfiles[selectedId] && currentRouteApps().length) connectNativeVpn(selectedId);
    else openRoutingForServer(selectedId);
    return;
  }
  if (isConnected) return disconnect();
  const server = selected();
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
document.querySelectorAll('.nav-item').forEach(button => button.addEventListener('click', () => showView(button.dataset.view)));
document.querySelectorAll('[data-goto]').forEach(button => button.addEventListener('click', () => showView(button.dataset.goto)));
$('#chooseServer').addEventListener('click', () => showView('servers'));
$('#autoSelect').addEventListener('click', () => { const fastest = [...servers].sort((a, b) => a.ping - b.ping)[0]; selectServer(fastest.id); });
$('#sortServers').addEventListener('click', event => { sortFast = !sortFast; event.currentTarget.innerHTML = sortFast ? 'Сначала быстрые <span>⌄</span>' : 'По названию <span>⌄</span>'; renderServers(); });
$('#quickAdd').addEventListener('click', openModal);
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
document.querySelectorAll('.toggle').forEach(toggle => toggle.addEventListener('click', () => {
  const isOn = toggle.classList.toggle('on');
  toggle.setAttribute('aria-pressed', String(isOn));
  showToast(isOn ? 'Настройка включена' : 'Настройка отключена');
}));
$('#helpButton').addEventListener('click', () => showToast('Центр поддержки скоро появится'));
$('#notifications').addEventListener('click', () => showToast('Уведомлений пока нет'));
document.querySelector('.more-button').addEventListener('click', () => showToast('Профиль: бесплатный план'));
document.querySelector('.dots').addEventListener('click', () => showToast('Статистика сбрасывается ежедневно'));

// Appearance is stored independently from proxy/server configuration.
function setTheme(theme) {
  const allowed = ['violet', 'ocean', 'rose', 'forest'];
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
  select.innerHTML = servers.map(server => `<option value="${escapeAttr(server.id)}">${escapeHtml(server.flag || '🌐')} ${escapeHtml(server.name)}${vpnProfiles[server.id] ? ' · WireGuard ✓' : ''}</option>`).join('');
  select.value = servers.some(server => server.id === previous) ? previous : selectedId;
  renderRouteProfileState();
  renderInstalledApps();
}
function renderRouteProfileState() {
  const id = currentRouteServer();
  const profile = vpnProfiles[id];
  $('#routeProfileState').textContent = profile ? `✓ ${profile.name || 'WireGuard'} сохранён в зашифрованном хранилище Android.` : 'Профиль не импортирован для выбранной локации.';
  $('#deleteWireguardProfile').disabled = !profile || !nativeVpn;
  $('#routeStateTitle').textContent = routeVpnActive ? 'WireGuard подключён' : 'VPN выключен';
  $('#routeStateDescription').textContent = routeVpnActive ? `Туннель активен · выбранных приложений: ${currentRouteApps().length}` : (profile ? 'Профиль готов. Выберите приложения для маршрутизации.' : 'Сначала импортируйте WireGuard .conf для этой локации.');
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
  const selectedApps = new Set(currentRouteApps());
  container.innerHTML = installedApps.map(app => `
    <label class="installed-app"><input type="checkbox" data-app-package="${escapeAttr(app.packageName)}" ${selectedApps.has(app.packageName) ? 'checked' : ''}><span class="app-letter">${escapeHtml((app.label || '?').trim().slice(0,1).toUpperCase())}</span><span class="app-meta"><strong>${escapeHtml(app.label)}</strong><small>${escapeHtml(app.packageName)}</small></span><span class="app-checkmark">✓</span></label>`).join('');
  container.querySelectorAll('[data-app-package]').forEach(input => input.addEventListener('change', () => {
    const chosen = new Set(currentRouteApps());
    if (input.checked) chosen.add(input.dataset.appPackage); else chosen.delete(input.dataset.appPackage);
    appSelections[currentRouteServer()] = [...chosen];
    persistAppSelections();
    updateAppSelectionCount();
    renderRouteProfileState();
  }));
  updateAppSelectionCount();
}
function updateAppSelectionCount() {
  const count = currentRouteApps().length;
  $('#appSelectionCount').textContent = `${count} выбрано из ${installedApps.length}`;
  $('#selectAllApps').textContent = count === installedApps.length ? 'Снять выбор' : 'Выбрать все';
}
async function refreshWireGuardProfiles() {
  if (!nativeVpn) { renderRouteServers(); return; }
  try {
    const result = await nativeVpn.listProfiles();
    vpnProfiles = {};
    for (const profile of result.profiles || []) vpnProfiles[profile.id] = profile;
    renderRouteServers();
    const status = await nativeVpn.status();
    routeVpnActive = status.state === 'connected';
    renderRouteProfileState();
  } catch (error) {
    renderRouteServers();
    showToast(error?.message || 'Не удалось проверить сохранённые VPN-профили');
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
    showToast(error?.message || 'Android не предоставил список приложений');
  }
}
$('#routeServer').addEventListener('change', () => { renderRouteProfileState(); renderInstalledApps(); });
$('#refreshApps').addEventListener('click', refreshInstalledApps);
$('#selectAllApps').addEventListener('click', () => {
  if (!nativeVpn || !installedApps.length) return;
  appSelections[currentRouteServer()] = currentRouteApps().length === installedApps.length ? [] : installedApps.map(app => app.packageName);
  persistAppSelections();
  renderInstalledApps();
  renderRouteProfileState();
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
    showToast(error?.message || 'Не удалось импортировать WireGuard .conf');
  }
  event.target.value = '';
});
$('#deleteWireguardProfile').addEventListener('click', async () => {
  const id = currentRouteServer();
  if (!nativeVpn || !vpnProfiles[id]) return;
  try {
    if (routeVpnActive) {
      await nativeVpn.disconnect();
      routeVpnActive = false;
    }
    await nativeVpn.deleteProfile({ id });
    delete vpnProfiles[id];
    renderRouteServers();
    showToast('WireGuard-профиль удалён');
  } catch (error) { showToast(error?.message || 'Не удалось удалить профиль'); }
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
    showToast(error?.message || 'Не удалось подключить WireGuard');
  } finally { $('#routeConnectButton').disabled = false; }
}
async function disconnectNativeVpn() {
  if (!nativeVpn) return;
  try {
    await nativeVpn.disconnect();
    routeVpnActive = false;
    renderRouteProfileState();
    $('#statusKicker').textContent = 'СОЕДИНЕНИЕ НЕ АКТИВНО';
    $('#statusTitle').textContent = 'Готовы подключиться?';
    $('#statusSub').textContent = 'Выберите сервер и оставайтесь на связи.';
    $('#statusOrb').classList.remove('connected');
    $('#connectText').textContent = 'Подключить';
    $('#connectButton').classList.remove('is-connected');
    showToast('WireGuard отключён; трафик приложений идёт напрямую');
  } catch (error) { showToast(error?.message || 'Не удалось отключить VPN'); }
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
let catalogSources = (() => {
  try {
    const custom = JSON.parse(localStorage.getItem('live-tg-github-sources') || '[]');
    return [...BUILTIN_GITHUB_SOURCES, ...custom.filter(item => item && item.url && !BUILTIN_GITHUB_SOURCES.some(b => b.url === item.url))];
  } catch { return [...BUILTIN_GITHUB_SOURCES]; }
})();
let catalogNodes = (() => {
  try { return JSON.parse(localStorage.getItem('live-tg-github-nodes') || '[]'); } catch { return []; }
})();
let catalogSourceStatus = (() => {
  try { return JSON.parse(localStorage.getItem('live-tg-github-status') || '{}'); } catch { return {}; }
})();
let catalogRefreshPromise = null;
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
  const countryMatch = `${name} ${host}`.match(/(?:^|[\s|_-])(FI|NL|SE|DE|US|GB|FR|JP|HK|SG|CA|CH|TR|PL|RU|AT|IT|ES)(?:[\s|_\-.]|$)/i);
  const country = countryMatch ? countryMatch[1].toUpperCase() : '';
  const cleanName = name.replace(/[\u0000-\u001f<>]/g, '').trim().slice(0, 100);
  return { id: `${protocol}:${host}:${port}:${cleanName}`, protocol: protocol === 'hysteria2' ? 'hy2' : protocol, host, port, name: cleanName || `${protocol.toUpperCase()} · ${host}`, country, sourceUrl, uri: raw };
}
function extractProxyLines(text) {
  const normalized = text.replace(/^\uFEFF/, '').trim();
  const candidates = [normalized];
  if (!/^[a-z][a-z0-9+.-]*:\/\//im.test(normalized)) {
    const decoded = decodeBase64Text(normalized);
    if (decoded) candidates.push(decoded);
  }
  const result = [];
  for (const candidate of candidates) {
    const lines = candidate.split(/[\r\n\s]+/);
    for (const line of lines) {
      const parsed = parseProxyUri(line, '');
      if (parsed) result.push(parsed);
    }
  }
  return [...new Map(result.map(node => [node.id, node])).values()];
}
function renderCatalogSources() {
  $('#catalogSourcesList').innerHTML = catalogSources.map(source => {
    const status = catalogSourceStatus[source.id] || {};
    const nodeCount = catalogNodes.filter(node => node.sourceUrl === source.url).length;
    const time = status.updatedAt ? new Date(status.updatedAt).toLocaleString('ru-RU', { dateStyle: 'short', timeStyle: 'short' }) : 'не обновлялся';
    return `<div class="catalog-source-row"><span class="source-dot ${status.error ? 'error' : status.updatedAt ? 'ready' : ''}"></span><div class="source-copy"><strong>${escapeHtml(source.name)}</strong><small>${escapeHtml(source.url)}</small></div><span class="source-count">${nodeCount} узлов</span><span class="source-time">${escapeHtml(time)}</span>${source.custom ? `<button class="source-remove" data-remove-source="${escapeAttr(source.id)}" aria-label="Удалить источник">×</button>` : ''}</div>`;
  }).join('');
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
    localStorage.setItem('live-tg-github-nodes', JSON.stringify(catalogNodes.slice(0, 3000)));
    localStorage.setItem('live-tg-github-status', JSON.stringify(catalogSourceStatus));
  } catch { showToast('Каталог не помещается в память браузера — удалите лишние источники'); }
}
function renderCatalog() {
  renderCatalogSources();
  const sorted = [...catalogNodes].sort((a, b) => (a.country || 'ZZ').localeCompare(b.country || 'ZZ') || a.name.localeCompare(b.name));
  $('#catalogNodeTitle').textContent = `Найденные узлы · ${sorted.length}`;
  const latest = Object.values(catalogSourceStatus).map(item => item.updatedAt).filter(Boolean).sort().at(-1);
  $('#catalogUpdatedAt').textContent = latest ? `Обновлено ${new Date(latest).toLocaleString('ru-RU', { dateStyle: 'short', timeStyle: 'short' })}` : 'Ещё не обновлялись';
  const protocol = $('#catalogProtocolFilter').value;
  const query = $('#catalogSearch').value.trim().toLowerCase();
  const shown = sorted.filter(node => (protocol === 'all' || node.protocol === protocol) && (!query || `${node.name} ${node.country} ${node.host}`.toLowerCase().includes(query))).slice(0, 500);
  $('#catalogNodesList').innerHTML = shown.length ? shown.map(node => `
    <article class="catalog-node"><div class="node-protocol ${escapeAttr(node.protocol)}">${escapeHtml(node.protocol.toUpperCase())}</div><div class="node-copy"><strong>${escapeHtml(node.name)}</strong><small>${escapeHtml(node.country ? `${node.country} · ` : '')}${escapeHtml(node.host)}${node.port ? `:${escapeHtml(node.port)}` : ''}</small></div><span class="node-untrusted">НЕ ПРОВЕРЕН</span><button class="copy-button" data-copy-node="${escapeAttr(node.id)}">Копировать ссылку</button></article>`).join('') : `<div class="apps-empty">${catalogNodes.length ? 'По фильтру ничего не найдено.' : 'Источники ещё не обновлялись — нажмите «Обновить сейчас».'}</div>`;
  document.querySelectorAll('[data-copy-node]').forEach(button => button.addEventListener('click', () => {
    const node = catalogNodes.find(item => item.id === button.dataset.copyNode);
    if (node) copyText(node.uri);
  }));
}
async function copyText(value) {
  try { await navigator.clipboard.writeText(value); showToast('Ссылка скопирована'); }
  catch { showToast('Браузер не разрешил доступ к буферу обмена'); }
}
async function refreshCatalog(force = true) {
  if (catalogRefreshPromise) return catalogRefreshPromise;
  const dueSources = catalogSources.filter(source => {
    const updatedAt = catalogSourceStatus[source.id]?.updatedAt;
    return force || !updatedAt || Date.now() - Date.parse(updatedAt) >= 6 * 60 * 60 * 1000;
  });
  if (!dueSources.length && catalogNodes.length) { renderCatalog(); return; }
  catalogRefreshPromise = (async () => {
    $('#refreshCatalog').disabled = true;
    $('#refreshCatalog').innerHTML = '<span>↻</span> Обновляем…';
    let added = 0;
    for (const source of dueSources) {
      const existing = new Map(catalogNodes.map(node => [node.id, node]));
      try {
        const parsedUrl = new URL(source.url);
        if (parsedUrl.protocol !== 'https:' || parsedUrl.hostname !== 'raw.githubusercontent.com') throw new Error('Разрешены только HTTPS raw.githubusercontent.com');
        const response = await fetch(source.url, { cache: 'no-store', redirect: 'follow', headers: { Accept: 'text/plain' } });
        if (!response.ok) throw new Error(`GitHub ответил ${response.status}`);
        if (new URL(response.url).hostname !== 'raw.githubusercontent.com') throw new Error('Переадресация за пределы GitHub заблокирована');
        const text = await response.text();
        if (text.length > 2_000_000) throw new Error('Файл источника больше 2 МБ');
        const nodes = extractProxyLines(text);
        for (const node of nodes) {
          node.sourceUrl = source.url;
          if (!existing.has(node.id)) added++;
          existing.set(node.id, node);
        }
        catalogNodes = [...existing.values()].slice(0, 3000);
        catalogSourceStatus[source.id] = { updatedAt: new Date().toISOString(), count: nodes.length, error: '' };
      } catch (error) {
        catalogSourceStatus[source.id] = { ...(catalogSourceStatus[source.id] || {}), error: error?.message || 'Ошибка загрузки' };
      }
      persistCatalog();
      renderCatalog();
    }
    $('#refreshCatalog').disabled = false;
    $('#refreshCatalog').innerHTML = '<span>↻</span> Обновить сейчас';
    catalogRefreshPromise = null;
    showToast(added ? `Обновление завершено · добавлено ${added} новых узлов` : 'Источники проверены · новых узлов нет');
  })();
  return catalogRefreshPromise;
}
$('#refreshCatalog').addEventListener('click', () => refreshCatalog(true));
$('#catalogProtocolFilter').addEventListener('change', renderCatalog);
$('#catalogSearch').addEventListener('input', renderCatalog);
$('#addCatalogSourceForm').addEventListener('submit', event => {
  event.preventDefault();
  const url = $('#catalogSourceUrl').value.trim();
  try {
    const parsed = new URL(url);
    if (parsed.protocol !== 'https:' || parsed.hostname !== 'raw.githubusercontent.com' || parsed.pathname.split('/').filter(Boolean).length < 4) throw new Error();
  } catch {
    showToast('Вставьте прямую HTTPS-ссылку на файл raw.githubusercontent.com');
    return;
  }
  if (catalogSources.some(source => source.url === url)) { showToast('Такой источник уже добавлен'); return; }
  const parts = new URL(url).pathname.split('/').filter(Boolean);
  const source = { id: `custom-${Date.now()}`, name: `${parts[0]} / ${parts[1]} · ${parts.slice(3).join('/')}`, url, custom: true };
  catalogSources.push(source);
  localStorage.setItem('live-tg-github-sources', JSON.stringify(catalogSources.filter(item => item.custom)));
  $('#catalogSourceUrl').value = '';
  renderCatalog();
  refreshCatalog(true);
});
function openCatalog() {
  renderCatalog();
  refreshCatalog(false);
}
renderCatalog();
