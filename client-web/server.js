'use strict';
/**
 * HAIN VPN 로컬 웹 클라이언트 (Windows)
 *
 * - 127.0.0.1 에만 바인딩하는 작은 HTTP 서버를 띄우고 기본 브라우저로 UI 를 엽니다.
 * - 실제 터널은 설치된 WireGuard for Windows 의 wireguard.exe 로 서비스(WireGuardTunnel$hain)를 등록해 동작합니다.
 * - 설정은 C:\ProgramData\HainVpn\hain.conf (C# 클라이언트와 같은 위치, Administrators/SYSTEM 전용 ACL).
 *
 * 로컬 보안
 *  - Host 헤더가 127.0.0.1:<port> / localhost:<port> 가 아니면 거부 (DNS 리바인딩 차단)
 *  - /api/* 는 실행할 때마다 새로 만드는 토큰(X-Hain-Token) 필수
 *  - POST 는 Origin 이 자기 자신일 때만, Content-Type 은 application/json 만 허용 (다른 사이트의 CSRF 차단)
 *  - CSP, frame-ancestors 'none' 으로 외부 스크립트·iframe 삽입 차단
 *
 * 외부 npm 의존성 없이 Node 내장 모듈만 사용합니다 (단일 exe 패키징을 단순하게 하기 위해).
 */

const http = require('node:http');
const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');
const { execFile, execFileSync, spawn } = require('node:child_process');

const VERSION = '0.3.0';
const TUNNEL_NAME = 'hain';
const SERVICE_NAME = 'WireGuardTunnel$' + TUNNEL_NAME;
const DEFAULT_PORT = 17820;
const IS_WIN = process.platform === 'win32';
const DRY_RUN = process.env.HAIN_DRY_RUN === '1'; // 개발용: 실제 명령 대신 흉내만 냄

const CONFIG_DIR = process.env.HAIN_CONFIG_DIR ||
  path.join(process.env.ProgramData || 'C:\\ProgramData', 'HainVpn');
const CONFIG_PATH = path.join(CONFIG_DIR, TUNNEL_NAME + '.conf');

const PROGRAM_FILES = process.env.ProgramFiles || 'C:\\Program Files';
const WIREGUARD_EXE = path.join(PROGRAM_FILES, 'WireGuard', 'wireguard.exe');
const WG_EXE = path.join(PROGRAM_FILES, 'WireGuard', 'wg.exe');

// ───────────────────────── 정적 파일 (SEA 단일 exe 면 내장 자산에서, 아니면 디스크에서) ─────────────────────────

let sea = null;
try { sea = require('node:sea'); if (!sea.isSea()) sea = null; } catch { sea = null; }

function loadAsset(name) {
  if (sea) return sea.getAsset(name, 'utf8');
  return fs.readFileSync(path.join(__dirname, 'public', name), 'utf8');
}

const ASSETS = {
  '/app.js': { type: 'text/javascript; charset=utf-8', body: loadAsset('app.js') },
  '/style.css': { type: 'text/css; charset=utf-8', body: loadAsset('style.css') },
};
const INDEX_TEMPLATE = loadAsset('index.html');

// ───────────────────────── 관리자 권한 ─────────────────────────

function isAdmin() {
  if (!IS_WIN || DRY_RUN) return true;
  try {
    execFileSync('fltmc.exe', [], { stdio: 'ignore', windowsHide: true });
    return true;
  } catch {
    return false;
  }
}

function relaunchElevated() {
  // SEA exe 면 execPath 자체가 프로그램, node 로 실행 중이면 node + 스크립트
  const file = process.execPath;
  const args = sea ? process.argv.slice(2) : [__filename, ...process.argv.slice(2)];
  const q = (s) => "'" + String(s).replace(/'/g, "''") + "'";
  const argList = args.length ? ' -ArgumentList ' + args.map((a) => q('"' + a + '"')).join(',') : '';
  const ps = `Start-Process -FilePath ${q(file)}${argList} -Verb RunAs`;
  try {
    execFileSync('powershell.exe', ['-NoProfile', '-NonInteractive', '-Command', ps], { stdio: 'ignore', windowsHide: true });
  } catch {
    console.error('관리자 권한 실행이 취소되었습니다. 터널 서비스 등록에는 관리자 권한이 필요합니다.');
  }
  process.exit(0);
}

// ───────────────────────── 명령 실행 ─────────────────────────

function run(file, args, { timeout = 60_000, allowFail = false } = {}) {
  if (DRY_RUN) {
    console.log('[dry-run]', file, args.join(' '));
    return Promise.resolve({ code: 0, stdout: '', stderr: '' });
  }
  return new Promise((resolve, reject) => {
    execFile(file, args, { timeout, windowsHide: true, encoding: 'utf8' }, (err, stdout, stderr) => {
      const code = err ? (typeof err.code === 'number' ? err.code : -1) : 0;
      if (code !== 0 && !allowFail) {
        const msg = `${path.basename(file)} ${args.join(' ')} 실패 (코드 ${err.code})\n${stdout || ''}${stderr || ''}`.trim();
        return reject(new Error(msg));
      }
      resolve({ code, stdout: stdout || '', stderr: stderr || '' });
    });
  });
}

// ───────────────────────── 설정 파일 ─────────────────────────

function validateConfig(text) {
  const has = (re) => re.test(text);
  if (typeof text !== 'string' || text.length === 0) throw new Error('설정 내용이 비어 있습니다.');
  if (text.length > 64 * 1024) throw new Error('설정 파일이 너무 큽니다.');
  if (!has(/^\s*\[Interface\]/im)) throw new Error('[Interface] 섹션이 없습니다.');
  if (!has(/^\s*PrivateKey\s*=\s*\S{44}\s*$/im)) throw new Error('[Interface] 의 PrivateKey 가 없거나 형식이 맞지 않습니다.');
  if (!has(/^\s*Address\s*=/im)) throw new Error('[Interface] 의 Address 가 없습니다.');
  if (!has(/^\s*\[Peer\]/im)) throw new Error('[Peer] 섹션이 없습니다.');
  if (!has(/^\s*PublicKey\s*=\s*\S{44}\s*$/im)) throw new Error('[Peer] 의 PublicKey 가 없거나 형식이 맞지 않습니다.');
  if (!has(/^\s*Endpoint\s*=\s*\S+:\d+/im)) throw new Error('[Peer] 의 Endpoint(주소:포트)가 없습니다.');
  // wg-quick 전용 스크립트 키는 Windows 터널 서비스에서 기본 거부되고, 임의 명령 실행 위험도 있으므로 막습니다.
  if (has(/^\s*(PreUp|PostUp|PreDown|PostDown)\s*=/im)) {
    throw new Error('PreUp/PostUp/PreDown/PostDown 스크립트가 들어 있는 설정은 사용할 수 없습니다.');
  }
}

function hasConfig() {
  return fs.existsSync(CONFIG_PATH);
}

function readEndpoint() {
  if (!hasConfig()) return null;
  const m = /^\s*Endpoint\s*=\s*(\S+)/im.exec(fs.readFileSync(CONFIG_PATH, 'utf8'));
  return m ? m[1] : null;
}

async function importConfig(text) {
  validateConfig(text);
  fs.mkdirSync(CONFIG_DIR, { recursive: true });
  if (IS_WIN) {
    // 상속 제거 후 Administrators(S-1-5-32-544), SYSTEM(S-1-5-18) 에만 모든 권한 (개인키 보호)
    await run('icacls.exe', [CONFIG_DIR, '/inheritance:r',
      '/grant:r', '*S-1-5-32-544:(OI)(CI)F',
      '/grant:r', '*S-1-5-18:(OI)(CI)F'], { allowFail: true });
  }
  // 줄바꿈은 CRLF/LF 그대로 둬도 wireguard.exe 가 처리합니다.
  fs.writeFileSync(CONFIG_PATH, text, { encoding: 'utf8', mode: 0o600 });
}

// ───────────────────────── 터널 서비스 ─────────────────────────

function engineAvailable() {
  return DRY_RUN || fs.existsSync(WIREGUARD_EXE);
}

let dryRunState = 'STOPPED';

/** sc query 결과에서 STATE 를 읽습니다. 서비스가 없으면 null */
async function queryServiceState() {
  if (DRY_RUN) return dryRunState === 'NONE' ? null : dryRunState;
  if (!IS_WIN) return null;
  const r = await run('sc.exe', ['query', SERVICE_NAME], { allowFail: true, timeout: 10_000 });
  if (r.code !== 0) return null; // 1060: 서비스 없음
  return parseScState(r.stdout);
}

/**
 * sc query 출력에서 상태 키워드를 뽑습니다.
 * 한국어 Windows 는 "STATE" 대신 "상태" 로 나오지만 RUNNING 같은 키워드는 영어 그대로라 키워드로 찾습니다.
 */
function parseScState(stdout) {
  const m = /:\s*\d+\s+(STOPPED|START_PENDING|STOP_PENDING|RUNNING|CONTINUE_PENDING|PAUSE_PENDING|PAUSED)\b/.exec(stdout || '');
  return m ? m[1] : null;
}

function mapState(sc) {
  switch (sc) {
    case 'RUNNING': return 'connected';
    case 'START_PENDING': return 'connecting';
    case 'STOP_PENDING': return 'disconnecting';
    default: return 'disconnected';
  }
}

/** wg.exe show hain dump → 마지막 핸드셰이크, 송수신 바이트 (피어가 여럿이면 합계) */
async function readPeerStats() {
  if (DRY_RUN) return fakeStats();
  if (!IS_WIN || !fs.existsSync(WG_EXE)) return null;
  const r = await run(WG_EXE, ['show', TUNNEL_NAME, 'dump'], { allowFail: true, timeout: 5_000 });
  if (r.code !== 0) return null;
  return parseWgDump(r.stdout);
}

/**
 * wg show <if> dump 출력 파싱.
 * 1행: 인터페이스(private-key public-key listen-port fwmark)
 * 2행~: 피어(public-key preshared endpoint allowed-ips latest-handshake rx tx keepalive)
 */
function parseWgDump(stdout) {
  const lines = String(stdout || '').trim().split(/\r?\n/).slice(1).filter(Boolean);
  if (lines.length === 0) return null;
  let endpoint = null, latestHandshake = 0, rxBytes = 0, txBytes = 0;
  for (const line of lines) {
    const f = line.split('\t');
    if (f.length < 7) continue;
    if (!endpoint && f[2] !== '(none)') endpoint = f[2];
    latestHandshake = Math.max(latestHandshake, Number(f[4]) || 0);
    rxBytes += Number(f[5]) || 0;
    txBytes += Number(f[6]) || 0;
  }
  return { endpoint, latestHandshake, rxBytes, txBytes };
}

// 흉내 모드용: 그럴듯하게 변하는 트래픽
const fake = { rx: 0, tx: 0, t: Date.now() };
function fakeStats() {
  const now = Date.now();
  const dt = (now - fake.t) / 1000; fake.t = now;
  const wave = (Math.sin(now / 4000) + 1.2) * 400_000;
  fake.rx += Math.round(dt * (wave + Math.random() * 600_000));
  fake.tx += Math.round(dt * (wave / 6 + Math.random() * 80_000));
  return { endpoint: '1.2.3.4:51820', latestHandshake: Math.floor(now / 1000) - 20, rxBytes: fake.rx, txBytes: fake.tx };
}

/** 그래프용 가벼운 조회: 서비스 상태 확인 없이 카운터만. 서버 시각(ms)을 함께 줘서 속도를 정확히 계산 */
async function getTraffic() {
  const st = await readPeerStats();
  return { t: Date.now(), rxBytes: st ? st.rxBytes : null, txBytes: st ? st.txBytes : null };
}

async function waitForState(target, ms) {
  const until = Date.now() + ms;
  while (Date.now() < until) {
    const s = await queryServiceState();
    if (target(s)) return s;
    await new Promise((r) => setTimeout(r, 500));
  }
  return queryServiceState();
}

async function removeService() {
  const s = await queryServiceState();
  if (s === null) return;
  if (DRY_RUN) { dryRunState = 'NONE'; return; }
  if (engineAvailable()) {
    await run(WIREGUARD_EXE, ['/uninstalltunnelservice', TUNNEL_NAME], { allowFail: true });
    const after = await waitForState((x) => x === null, 15_000);
    if (after === null) return;
  }
  // C# 임베디드 모드로 등록된 서비스 등 wireguard.exe 로 안 지워지는 경우
  await run('sc.exe', ['stop', SERVICE_NAME], { allowFail: true });
  await waitForState((x) => x === null || x === 'STOPPED', 30_000);
  await run('sc.exe', ['delete', SERVICE_NAME], { allowFail: true });
}

async function connect() {
  if (!hasConfig()) throw new Error('먼저 설정 파일을 가져오세요.');
  if (!engineAvailable()) {
    throw new Error('WireGuard for Windows 가 설치되어 있지 않습니다.\nhttps://www.wireguard.com/install/ 에서 설치한 뒤 다시 시도하세요.');
  }
  await removeService();
  await run(WIREGUARD_EXE, ['/installtunnelservice', CONFIG_PATH]);
  if (DRY_RUN) dryRunState = 'RUNNING';
  const st = await waitForState((x) => x === 'RUNNING', 15_000);
  if (st !== 'RUNNING') {
    throw new Error(`터널 서비스가 15초 안에 시작되지 않았습니다 (현재 상태: ${st || '서비스 없음'}).\n` +
      'WireGuard 앱의 로그(Log 탭)나 이벤트 뷰어에서 원인을 확인하세요.');
  }
}

async function getStatus() {
  const sc = await queryServiceState();
  const state = hasConfig() ? mapState(sc) : (sc === 'RUNNING' ? 'connected' : 'noconfig');
  return {
    version: VERSION,
    state,
    hasConfig: hasConfig(),
    endpoint: readEndpoint(),
    engine: engineAvailable() ? 'WireGuard for Windows' : null,
    configPath: CONFIG_PATH,
    stats: state === 'connected' ? await readPeerStats() : null,
  };
}

// 명령이 겹치지 않도록 한 번에 하나씩 처리
let busy = Promise.resolve();
function serial(fn) {
  const p = busy.then(fn, fn);
  busy = p.catch(() => {});
  return p;
}

// ───────────────────────── HTTP 서버 ─────────────────────────

const TOKEN = crypto.randomBytes(32).toString('hex');
let PORT = Number(process.env.HAIN_PORT) || DEFAULT_PORT;

const SECURITY_HEADERS = {
  'Content-Security-Policy': "default-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'",
  'X-Frame-Options': 'DENY',
  'X-Content-Type-Options': 'nosniff',
  'Referrer-Policy': 'no-referrer',
  'Cache-Control': 'no-store',
  'Cross-Origin-Resource-Policy': 'same-origin',
};

function send(res, status, type, body) {
  res.writeHead(status, { ...SECURITY_HEADERS, 'Content-Type': type });
  res.end(body);
}
function sendJson(res, status, obj) {
  send(res, status, 'application/json; charset=utf-8', JSON.stringify(obj));
}

function allowedHost(host) {
  return host === `127.0.0.1:${PORT}` || host === `localhost:${PORT}`;
}
function allowedOrigin(origin) {
  return origin === `http://127.0.0.1:${PORT}` || origin === `http://localhost:${PORT}`;
}
function tokenOk(req) {
  const t = req.headers['x-hain-token'];
  if (typeof t !== 'string' || t.length !== TOKEN.length) return false;
  return crypto.timingSafeEqual(Buffer.from(t), Buffer.from(TOKEN));
}

function readBody(req, limit = 128 * 1024) {
  return new Promise((resolve, reject) => {
    let size = 0;
    const chunks = [];
    req.on('data', (c) => {
      size += c.length;
      if (size > limit) { reject(new Error('요청이 너무 큽니다.')); req.destroy(); return; }
      chunks.push(c);
    });
    req.on('end', () => resolve(Buffer.concat(chunks).toString('utf8')));
    req.on('error', reject);
  });
}

const routes = {
  'GET /api/status': () => getStatus(),
  'GET /api/traffic': () => getTraffic(),
  'POST /api/config': async (body) => {
    const text = body && body.text;
    await serial(() => importConfig(text));
    return getStatus();
  },
  'POST /api/config/delete': async () => {
    await serial(async () => { await removeService(); if (hasConfig()) fs.unlinkSync(CONFIG_PATH); });
    return getStatus();
  },
  'POST /api/connect': async () => { await serial(connect); return getStatus(); },
  'POST /api/disconnect': async () => { await serial(removeService); return getStatus(); },
  'POST /api/quit': async () => {
    setTimeout(() => process.exit(0), 200);
    return { ok: true };
  },
};

async function handle(req, res) {
  if (!allowedHost(req.headers.host)) return send(res, 421, 'text/plain; charset=utf-8', 'Misdirected Request');

  const url = new URL(req.url, `http://127.0.0.1:${PORT}`);

  if (req.method === 'GET' && (url.pathname === '/' || url.pathname === '/index.html')) {
    return send(res, 200, 'text/html; charset=utf-8', INDEX_TEMPLATE.replace('__HAIN_TOKEN__', TOKEN));
  }
  if (req.method === 'GET' && ASSETS[url.pathname]) {
    const a = ASSETS[url.pathname];
    return send(res, 200, a.type, a.body);
  }

  if (!url.pathname.startsWith('/api/')) return send(res, 404, 'text/plain; charset=utf-8', 'Not Found');

  if (!tokenOk(req)) return sendJson(res, 403, { error: '인증 토큰이 맞지 않습니다. 프로그램을 다시 실행해 새 창을 여세요.' });

  let body = null;
  if (req.method === 'POST') {
    if (!allowedOrigin(req.headers.origin)) return sendJson(res, 403, { error: '허용되지 않은 출처입니다.' });
    if (!/^application\/json\b/i.test(req.headers['content-type'] || '')) {
      return sendJson(res, 415, { error: 'application/json 만 허용됩니다.' });
    }
    try {
      const raw = await readBody(req);
      body = raw ? JSON.parse(raw) : {};
    } catch (e) {
      return sendJson(res, 400, { error: '요청 형식 오류: ' + e.message });
    }
  } else if (req.method !== 'GET') {
    return sendJson(res, 405, { error: 'Method Not Allowed' });
  }

  const route = routes[`${req.method} ${url.pathname}`];
  if (!route) return sendJson(res, 404, { error: 'Not Found' });

  try {
    sendJson(res, 200, await route(body));
  } catch (e) {
    sendJson(res, 400, { error: e.message });
  }
}

function openBrowser(url) {
  if (process.env.HAIN_NO_BROWSER === '1') return;
  try {
    // 관리자 권한 프로세스에서 explorer.exe 로 열면 기존(일반 권한) 셸이 브라우저를 띄우므로 브라우저가 관리자 권한으로 뜨지 않습니다.
    if (IS_WIN) spawn('explorer.exe', [url], { detached: true, stdio: 'ignore' }).unref();
    else if (process.platform === 'darwin') spawn('open', [url], { detached: true, stdio: 'ignore' }).unref();
    else spawn('xdg-open', [url], { detached: true, stdio: 'ignore' }).on('error', () => {}).unref();
  } catch { /* 무시: 주소를 콘솔에 출력함 */ }
}

function start() {
  if (IS_WIN && !isAdmin()) return relaunchElevated();
  if (!IS_WIN && !DRY_RUN) {
    console.warn('주의: Windows 가 아닙니다. UI 확인용으로만 동작합니다 (HAIN_DRY_RUN=1 권장).');
  }

  const server = http.createServer((req, res) => {
    handle(req, res).catch((e) => sendJson(res, 500, { error: e.message }));
  });

  server.on('error', (e) => {
    if (e.code === 'EADDRINUSE' && PORT !== 0) {
      console.warn(`포트 ${PORT} 사용 중 → 빈 포트로 다시 시도합니다.`);
      PORT = 0;
      server.listen(0, '127.0.0.1');
    } else {
      console.error(e);
      process.exit(1);
    }
  });

  server.on('listening', () => {
    PORT = server.address().port;
    const url = `http://127.0.0.1:${PORT}/`;
    console.log(`HAIN VPN 웹 클라이언트 v${VERSION}`);
    console.log(`브라우저에서 열기: ${url}`);
    console.log('이 창을 닫으면 UI 서버만 종료되고, 연결된 터널은 Windows 서비스로 계속 유지됩니다.');
    openBrowser(url);
  });

  server.listen(PORT, '127.0.0.1');
}

if (require.main === module) start();

module.exports = { start, validateConfig, mapState, parseScState, parseWgDump };
