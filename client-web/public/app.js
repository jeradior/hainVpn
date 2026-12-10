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

  refresh();
  setInterval(() => { if (!working) refresh(); }, 2000);
})();
