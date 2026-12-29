const $ = (sel) => document.querySelector(sel);
const $$ = (sel) => Array.from(document.querySelectorAll(sel));

const state = {
  layout: [],
  templates: [],
  calSel: null,
  capSel: null,
  calMark: null,   // {kind, value}
  capRect: null,   // {x,y,w,h}
  image: null,
  logsOffset: 0,
  running: false,
};

/* ---------------- 通用 ---------------- */
async function api(url, options) {
  const res = await fetch(url, options);
  if (!res.ok) throw new Error(`${url} -> ${res.status}`);
  return res.json();
}
function post(url, body) {
  return api(url, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(body || {}),
  });
}
function toast(msg, bad) {
  const el = document.createElement('div');
  el.textContent = msg;
  el.style.cssText = `position:fixed;right:18px;bottom:18px;z-index:99;padding:10px 16px;border-radius:8px;
    background:${bad ? '#5a2429' : '#1d3b30'};color:#fff;font-size:13px;box-shadow:0 6px 20px rgba(0,0,0,.35)`;
  document.body.appendChild(el);
  setTimeout(() => el.remove(), 2600);
}

/* ---------------- 页签 ---------------- */
$$('.tab').forEach((tab) => {
  tab.onclick = () => {
    $$('.tab').forEach((t) => t.classList.remove('active'));
    $$('.panel').forEach((p) => p.classList.remove('active'));
    tab.classList.add('active');
    $('#panel-' + tab.dataset.tab).classList.add('active');
    if (tab.dataset.tab === 'calibrate') { loadLayout(); drawCal(); }
    if (tab.dataset.tab === 'capture') { loadTemplates(); drawCap(); }
  };
});

/* ---------------- 状态轮询 ---------------- */
async function poll() {
  try {
    const s = await api('/api/status');
    $('#conn-dot').classList.toggle('on', !!s.connected);
    $('#conn-text').textContent = s.connected
      ? `已连接 ${(s.device || []).join(', ') || '设备'}` : '未连接设备';
    const running = s.running;
    if (running !== state.running) {
      state.running = running;
      $('#btn-run').disabled = running;
      $('#btn-stop').disabled = !running;
    }
    $('#task-status').textContent = ({
      idle: '空闲', running: '运行中', success: '已完成', failed: '失败', stopped: '已停止',
    })[s.status] || s.status;
    $('#task-current').textContent = s.current_task ? `当前：${s.current_task}` : '';
    if (running && !$('#panel-logs').classList.contains('active')) {
      refreshShot();
    }
  } catch (e) { /* 忽略瞬时错误 */ }
  setTimeout(poll, 1500);
}

async function loadLogs() {
  const data = await api('/api/logs?offset=' + state.logsOffset);
  if (data.logs.length) {
    state.logsOffset += data.logs.length;
    const box = $('#log');
    const tag = { debug: '·', info: '›', warning: '!', error: '✖' };
    box.textContent += data.logs
      .map((l) => `[${l.time}] ${tag[l.level] || '·'} ${l.message}`)
      .join('\n') + '\n';
    if ($('#log-auto').checked) box.scrollTop = box.scrollHeight;
  }
}

/* ---------------- 控制台 ---------------- */
async function loadTasks() {
  const s = await api('/api/status');
  const list = $('#task-list');
  list.innerHTML = '';
  (s.tasks || []).forEach((t) => {
    const li = document.createElement('li');
    li.innerHTML = `
      <label class="check"><input type="checkbox" value="${t.key}" ${t.default ? 'checked' : ''}></label>
      <div><div class="t-title">${t.title}</div><div class="t-desc">${t.desc}</div></div>`;
    list.appendChild(li);
  });
}

$('#btn-connect').onclick = async () => {
  const serial = $('#device-input').value.trim();
  toast('正在连接…');
  const r = await post('/api/connect', { serial });
  toast(r.ok ? '连接成功' : (r.message || '连接失败'), !r.ok);
  if (r.ok) loadTasks();
};

$('#btn-run').onclick = async () => {
  const selected = Array.from($$('#task-list input:checked')).map((i) => i.value);
  const target = selected.includes('daily') ? 'daily' : (selected[0] || 'daily');
  const r = await post('/api/run', { task: target, selected: selected.filter((k) => k !== 'daily') });
  toast(r.ok ? '已开始' : (r.message || '启动失败'), !r.ok);
};

$('#btn-stop').onclick = async () => {
  const r = await post('/api/stop');
  toast(r.message || '已停止');
};

$('#btn-refresh-shot').onclick = refreshShot;

$('#btn-launch').onclick = async () => {
  const r = await post('/api/launch');
  toast(r.ok ? `已启动 ${r.package}` : (r.message || '启动失败'), !r.ok);
};

/* 客户端版本选择 */
async function loadPackages() {
  const sel = $('#pkg-select');
  sel.innerHTML = '';
  const packages = {
    '国服（米游社）': 'com.miHoYo.Yuanshen',
    '国际服': 'com.miHoYo.GenshinImpact',
    '亚服': 'com.miHoYo.hkrpg',
  };
  const current = (await api('/api/status')).app_package || '';
  Object.entries(packages).forEach(([name, pkg]) => {
    const opt = document.createElement('option');
    opt.value = pkg;
    opt.textContent = name;
    if (pkg === current) opt.selected = true;
    sel.appendChild(opt);
  });
  sel.onchange = async () => {
    await post('/api/config', { app_package: sel.value });
    toast('已切换客户端');
  };
}

function refreshShot() {
  const img = $('#shot');
  img.src = '/api/screenshot?t=' + Date.now();
}

/* ---------------- 画布通用 ---------------- */
function loadImageTo(canvas) {
  return new Promise((resolve) => {
    const img = new Image();
    img.onload = () => { state.image = img; resolve(img); };
    img.onerror = () => resolve(null);
    img.src = '/api/screenshot?t=' + Date.now();
  });
}

function setupCanvas(canvas, onDown, onMove, onUp) {
  let dragging = false, start = null;
  const pos = (e) => {
    const r = canvas.getBoundingClientRect();
    return {
      x: (e.clientX - r.left) * (canvas.width / r.width),
      y: (e.clientY - r.top) * (canvas.height / r.height),
    };
  };
  canvas.addEventListener('mousedown', (e) => { dragging = true; start = pos(e); onDown && onDown(start, e); });
  window.addEventListener('mousemove', (e) => { if (dragging) onMove && onMove(start, pos(e)); });
  window.addEventListener('mouseup', (e) => { if (dragging) { dragging = false; onUp && onUp(start, pos(e)); } });
}

function drawBase(canvas) {
  canvas.width = 1920; canvas.height = 1080;
  const ctx = canvas.getContext('2d');
  ctx.fillStyle = '#090c12';
  ctx.fillRect(0, 0, canvas.width, canvas.height);
  if (state.image) ctx.drawImage(state.image, 0, 0, canvas.width, canvas.height);
  return ctx;
}

/* ---------------- 校准 ---------------- */
async function loadLayout() {
  const data = await api('/api/layout');
  state.layout = data.entries || [];
  renderCalList();
}

function renderCalList() {
  const filter = ($('#cal-filter').value || '').toLowerCase();
  const list = $('#cal-list');
  list.innerHTML = '';
  state.layout.filter((e) => e.name.toLowerCase().includes(filter)).forEach((e) => {
    const li = document.createElement('li');
    if (state.calSel && state.calSel.name === e.name) li.classList.add('sel');
    const set = e.value && e.value.length ? (e.kind === 'point' ? '已标定' : '已标定') : '未标定';
    li.innerHTML = `<span class="name">${e.name}</span>
      <span class="tag ${set === '已标定' ? 'set' : 'miss'}">${e.kind === 'point' ? '点' : '区域'} · ${set}</span>`;
    li.onclick = () => { state.calSel = e; state.calMark = null; renderCalList(); drawCal(); updateCalHint(); };
    list.appendChild(li);
  });
}

function updateCalHint() {
  const sel = state.calSel;
  $('#cal-hint').textContent = sel
    ? (sel.kind === 'point'
      ? `正在标定「${sel.name}」：在图上点一下即可。`
      : `正在标定「${sel.name}」：在图上拖拽出一个矩形区域。`)
    : '先在右侧点选一个要标定的项目，然后在这张图上点击（坐标）或拖拽（区域）。';
  $('#btn-cal-save').disabled = !state.calMark;
}

async function drawCal() {
  const canvas = $('#cal-canvas');
  await loadImageTo(canvas);
  const ctx = drawBase(canvas);
  // 已标定的项目画出来
  state.layout.forEach((e) => {
    if (!e.value || !e.value.length) return;
    if (e.kind === 'point') {
      const x = e.value[0] * 1920, y = e.value[1] * 1080;
      ctx.strokeStyle = 'rgba(76,141,255,.9)';
      ctx.beginPath(); ctx.arc(x, y, 7, 0, Math.PI * 2); ctx.stroke();
      ctx.fillStyle = 'rgba(76,141,255,.9)';
      ctx.font = '14px sans-serif';
      ctx.fillText(e.name, x + 10, y + 4);
    } else {
      const [l, t, w, h] = e.value;
      ctx.strokeStyle = 'rgba(62,207,142,.9)';
      ctx.strokeRect(l * 1920, t * 1080, w * 1920, h * 1080);
    }
  });
  if (state.calMark) {
    const m = state.calMark;
    ctx.strokeStyle = '#f0a742';
    ctx.lineWidth = 2;
    if (m.kind === 'point') {
      ctx.beginPath(); ctx.arc(m.value[0] * 1920, m.value[1] * 1080, 10, 0, Math.PI * 2); ctx.stroke();
    } else {
      const [l, t, w, h] = m.value;
      ctx.strokeRect(l * 1920, t * 1080, w * 1920, h * 1080);
    }
  }
}

setupCanvas($('#cal-canvas'),
  (start) => {
    if (!state.calSel) { toast('请先在右侧选择要标定的项目', true); return; }
    if (state.calSel.kind === 'point') {
      state.calMark = { kind: 'point', value: [start.x / 1920, start.y / 1080] };
      updateCalHint();
      drawCal();
    } else {
      state.calMark = { kind: 'roi', value: [start.x / 1920, start.y / 1080, 0, 0] };
    }
  },
  (start, cur) => {
    if (!state.calMark || state.calMark.kind !== 'roi') return;
    const l = Math.min(start.x, cur.x) / 1920, t = Math.min(start.y, cur.y) / 1080;
    const w = Math.abs(cur.x - start.x) / 1920, h = Math.abs(cur.y - start.y) / 1080;
    state.calMark.value = [l, t, w, h];
    drawCal();
  },
  () => { updateCalHint(); drawCal(); });

$('#btn-cal-save').onclick = async () => {
  if (!state.calMark || !state.calSel) return;
  const r = await post('/api/layout', {
    name: state.calSel.name, kind: state.calMark.kind, value: state.calMark.value,
  });
  toast(r.ok ? '已保存' : '保存失败', !r.ok);
  await loadLayout();
  drawCal();
};
$('#btn-cal-undo').onclick = () => { state.calMark = null; updateCalHint(); drawCal(); };
$('#btn-cal-refresh').onclick = drawCal;
$('#cal-filter').oninput = renderCalList;

/* ---------------- 模板采集 ---------------- */
async function loadTemplates() {
  const data = await api('/api/templates');
  state.templates = data.templates || [];
  renderCapList();
}

function renderCapList() {
  const filter = ($('#cap-filter').value || '').toLowerCase();
  const list = $('#cap-list');
  list.innerHTML = '';
  state.templates.filter((t) => (t.name + t.scene + t.desc).toLowerCase().includes(filter)).forEach((t) => {
    const li = document.createElement('li');
    if (state.capSel === t.name) li.classList.add('sel');
    li.innerHTML = `<span class="name">${t.name}<br><span class="tag">${t.scene} · ${t.desc}</span></span>
      <span class="tag ${t.exists ? 'ok' : 'miss'}">${t.exists ? '已采集' : '缺失'}</span>`;
    li.onclick = () => { state.capSel = t.name; state.capRect = null; renderCapList(); drawCap(); updateCapHint(); };
    list.appendChild(li);
  });
}

function updateCapHint() {
  $('#cap-hint').textContent = state.capSel
    ? `正在采集「${state.capSel}」：在图上拖拽框选目标，然后点「保存模板」。`
    : '在右侧选择要采集的模板名，然后在这张图上拖拽框选，保存为找图素材。';
  $('#btn-cap-save').disabled = !state.capRect;
}

async function drawCap() {
  const canvas = $('#cap-canvas');
  await loadImageTo(canvas);
  const ctx = drawBase(canvas);
  if (state.capRect) {
    const r = state.capRect;
    ctx.strokeStyle = '#4c8dff';
    ctx.lineWidth = 2;
    ctx.strokeRect(r.x, r.y, r.w, r.h);
    ctx.fillStyle = 'rgba(76,141,255,.16)';
    ctx.fillRect(r.x, r.y, r.w, r.h);
  }
}

setupCanvas($('#cap-canvas'),
  (start) => { state.capRect = { x: start.x, y: start.y, w: 0, h: 0 }; },
  (start, cur) => {
    state.capRect = {
      x: Math.min(start.x, cur.x), y: Math.min(start.y, cur.y),
      w: Math.abs(cur.x - start.x), h: Math.abs(cur.y - start.y),
    };
    drawCap();
  },
  () => { updateCapHint(); drawCap(); });

$('#btn-cap-save').onclick = async () => {
  if (!state.capRect || !state.capSel) return;
  const r = state.capRect;
  if (r.w < 8 || r.h < 8) { toast('框选区域太小', true); return; }
  const off = document.createElement('canvas');
  off.width = Math.round(r.w); off.height = Math.round(r.h);
  off.getContext('2d').drawImage($('#cap-canvas'), r.x, r.y, r.w, r.h, 0, 0, r.w, r.h);
  const data = off.toDataURL('image/png');
  const res = await post('/api/template', { name: state.capSel, image: data });
  toast(res.ok ? `已保存 ${state.capSel}` : '保存失败', !res.ok);
  await loadTemplates();
  drawCap();
};
$('#btn-cap-refresh').onclick = drawCap;
$('#cap-filter').oninput = renderCapList;

/* ---------------- 启动 ---------------- */
$('#btn-log-clear').onclick = () => { $('#log').textContent = ''; state.logsOffset = 0; };
setInterval(loadLogs, 1000);
poll();
loadTasks();
loadPackages();
refreshShot();
