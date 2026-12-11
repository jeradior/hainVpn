'use strict';
(() => {
  const TOKEN = document.querySelector('meta[name="hain-token"]').content;
  const $ = (id) => document.getElementById(id);
  const LABEL = {
    noconfig: '설정 없음', disconnected: '연결 안 됨', connecting: '연결 중…',
    connected: '연결됨', disconnecting: '해제 중…',
  };
  let working = false;
  let last = null;

  async function api(method, path, body) {
    const res = await fetch(path, {
      method,
      headers: { 'X-Hain-Token': TOKEN, ...(body !== undefined ? { 'Content-Type': 'application/json' } : {}) },
      body: body !== undefined ? JSON.stringify(body) : undefined,
    });
    const data = await res.json().catch(() => ({}));
    if (!res.ok) throw new Error(data.error || `HTTP ${res.status}`);
    return data;
  }

  function fmtBytes(n) {
    const u = ['B', 'KB', 'MB', 'GB', 'TB']; let i = 0;
    while (n >= 1024 && i < u.length - 1) { n /= 1024; i++; }
    return `${n.toFixed(i ? 1 : 0)} ${u[i]}`;
  }
  function fmtAgo(epoch) {
    if (!epoch) return '아직 없음';
    const s = Math.max(0, Math.round(Date.now() / 1000 - epoch));
    if (s < 60) return `${s}초 전`;
    if (s < 3600) return `${Math.floor(s / 60)}분 전`;
    return `${Math.floor(s / 3600)}시간 전`;
  }

  function message(text, isError) {
    $('message').textContent = text || '';
    $('message').classList.toggle('error', !!isError);
  }

  function render(s) {
    last = s;
    $('version').textContent = `v${s.version}`;
    $('stateText').textContent = LABEL[s.state] || s.state;
    $('endpoint').textContent = s.endpoint ? `서버 ${s.endpoint}` : '';
    $('engine').textContent = s.engine ? `엔진: ${s.engine}` : '엔진 없음: WireGuard for Windows 를 설치하세요';
    const dot = $('dot');
    dot.className = 'dot' + (s.state === 'connected' ? ' connected' : (s.state.endsWith('ing') ? ' busy' : ''));

    const st = s.stats;
    $('stats').hidden = !st;
    if (st) {
      $('hs').textContent = fmtAgo(st.latestHandshake);
      $('rx').textContent = fmtBytes(st.rxBytes);
      $('tx').textContent = fmtBytes(st.txBytes);
    }
    const busy = working || s.state.endsWith('ing');
    $('btnConnect').disabled = busy || !s.hasConfig || !s.engine || s.state === 'connected';
    $('btnDisconnect').disabled = busy || (s.state !== 'connected');
    $('btnDelete').disabled = busy || !s.hasConfig;
    document.title = `HAIN VPN - ${LABEL[s.state] || s.state}`;
  }

  async function refresh() {
    try { render(await api('GET', '/api/status')); }
    catch (e) { $('stateText').textContent = '서버 응답 없음'; message(e.message, true); }
  }

  async function action(label, fn) {
    if (working) return;
    working = true;
    message(label);
    if (last) render(last);
    try { render(await fn()); message(''); }
    catch (e) { message(e.message, true); }
    finally { working = false; refresh(); }
  }

  $('btnConnect').onclick = () => action('연결하는 중…', () => api('POST', '/api/connect', {}));
  $('btnDisconnect').onclick = () => action('연결을 해제하는 중…', () => api('POST', '/api/disconnect', {}));
  $('btnDelete').onclick = () => {
    if (!window.confirm('저장된 설정을 삭제할까요? 연결 중이면 먼저 해제됩니다.')) return;
    action('설정을 삭제하는 중…', () => api('POST', '/api/config/delete', {}));
  };
  $('fileInput').onchange = async (ev) => {
    const f = ev.target.files[0];
    ev.target.value = '';
    if (!f) return;
    if (f.size > 64 * 1024) return message('설정 파일이 너무 큽니다.', true);
    const text = await f.text();
    action('설정을 가져오는 중…', async () => {
      const s = await api('POST', '/api/config', { text });
      setTimeout(() => message(`"${f.name}" 을(를) 가져왔습니다.`), 0);
      return s;
    });
  };
  $('btnQuit').onclick = async () => {
    try { await api('POST', '/api/quit', {}); } catch { /* 이미 종료 */ }
    document.body.innerHTML = '<main class="card"><h1>HAIN VPN</h1><p>프로그램을 종료했습니다. 연결된 터널은 계속 유지됩니다.<br>이 탭은 닫아도 됩니다.</p></main>';
  };

  // ───────── 실시간 속도 그래프 (작업 관리자 네트워크 그래프 방식) ─────────
  const SECONDS = 60;
  const hist = { rx: new Array(SECONDS).fill(0), tx: new Array(SECONDS).fill(0) };
  let prev = null;

  function fmtRate(bytesPerSec) {
    const bits = bytesPerSec * 8;
    if (bits >= 1e9) return `${(bits / 1e9).toFixed(1)} Gbps`;
    if (bits >= 1e6) return `${(bits / 1e6).toFixed(1)} Mbps`;
    return `${Math.round(bits / 1e3)} Kbps`;
  }
  // 축 최대값을 보기 좋은 값(1, 2, 5 × 10^n bps)으로 올림
  function niceMax(bytesPerSec) {
    const bits = Math.max(bytesPerSec * 8, 100e3);
    const p = Math.pow(10, Math.floor(Math.log10(bits)));
    const m = [1, 2, 5, 10].find((x) => x * p >= bits);
    return (m * p) / 8;
  }

  function cssVar(name) { return getComputedStyle(document.documentElement).getPropertyValue(name).trim(); }

  function draw() {
    const cv = $('graph');
    const dpr = window.devicePixelRatio || 1;
    const w = cv.clientWidth, h = cv.clientHeight;
    if (!w || !h) return;
    if (cv.width !== Math.round(w * dpr)) { cv.width = Math.round(w * dpr); cv.height = Math.round(h * dpr); }
    const g = cv.getContext('2d');
    g.setTransform(dpr, 0, 0, dpr, 0, 0);
    g.clearRect(0, 0, w, h);

    const max = niceMax(Math.max(...hist.rx, ...hist.tx));
    $('graphMax').textContent = fmtRate(max);

    // 격자: 가로 4칸, 세로 6칸 (10초 간격)
    g.strokeStyle = cssVar('--grid'); g.lineWidth = 1;
    g.beginPath();
    for (let i = 1; i < 4; i++) { const y = Math.round((h * i) / 4) + 0.5; g.moveTo(0, y); g.lineTo(w, y); }
    for (let i = 1; i < 6; i++) { const x = Math.round((w * i) / 6) + 0.5; g.moveTo(x, 0); g.lineTo(x, h); }
    g.stroke();

    const series = (arr, color, fill) => {
      const step = w / (SECONDS - 1);
      g.beginPath();
      arr.forEach((v, i) => {
        const x = i * step, y = h - (v / max) * (h - 4) - 1;
        i ? g.lineTo(x, y) : g.moveTo(x, y);
      });
      g.strokeStyle = color; g.lineWidth = 1.6; g.stroke();
      if (fill) {
        g.lineTo(w, h); g.lineTo(0, h); g.closePath();
        g.globalAlpha = 0.15; g.fillStyle = color; g.fill(); g.globalAlpha = 1;
      }
    };
    series(hist.rx, cssVar('--rx'), true);
    series(hist.tx, cssVar('--tx'), false);
  }

  function push(rx, tx) {
    hist.rx.push(rx); hist.rx.shift();
    hist.tx.push(tx); hist.tx.shift();
    $('rxRate').textContent = fmtRate(rx);
    $('txRate').textContent = fmtRate(tx);
    draw();
  }

  async function sampleTraffic() {
    const connected = last && last.state === 'connected';
    $('graphBox').hidden = !connected;
    if (!connected) { prev = null; return; }
    try {
      const cur = await api('GET', '/api/traffic');
      if (cur.rxBytes == null) { prev = null; return; }
      if (prev) {
        const dt = (cur.t - prev.t) / 1000;
        const drx = cur.rxBytes - prev.rxBytes, dtx = cur.txBytes - prev.txBytes;
        // 재연결 등으로 카운터가 초기화되면 그 구간은 건너뜀
        if (dt > 0 && drx >= 0 && dtx >= 0) push(drx / dt, dtx / dt);
      }
      prev = cur;
    } catch { prev = null; }
  }

  window.addEventListener('resize', draw);
  if (window.matchMedia) window.matchMedia('(prefers-color-scheme: dark)').addEventListener('change', draw);

  refresh().then(sampleTraffic);
  setInterval(() => { if (!working) refresh(); }, 2000);
  setInterval(sampleTraffic, 1000);
})();
