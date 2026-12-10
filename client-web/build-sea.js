'use strict';
/**
 * Node SEA(Single Executable Application)로 단일 exe 를 만듭니다.
 *   node build-sea.js           → dist/HainVpnWeb.exe (Windows) / dist/HainVpnWeb (그 외)
 * 필요: Node 22 이상, 인터넷(npx postject 다운로드)
 */
const { execFileSync } = require('node:child_process');
const fs = require('node:fs');
const path = require('node:path');

const root = __dirname;
const dist = path.join(root, 'dist');
const isWin = process.platform === 'win32';
const out = path.join(dist, isWin ? 'HainVpnWeb.exe' : 'HainVpnWeb');

fs.mkdirSync(dist, { recursive: true });

console.log('1) SEA blob 생성');
execFileSync(process.execPath, ['--experimental-sea-config', 'sea-config.json'], { cwd: root, stdio: 'inherit' });

console.log('2) node 실행 파일 복사');
fs.copyFileSync(process.execPath, out);

if (isWin) {
  // 공식 node.exe 의 Authenticode 서명은 주입 후 깨지므로 가능하면 제거 (signtool 이 없으면 건너뜀)
  try {
    execFileSync('signtool', ['remove', '/s', out], { stdio: 'ignore' });
    console.log('   서명 제거됨');
  } catch { console.log('   signtool 없음: 서명 제거 생략 (실행에는 지장 없음)'); }
}

console.log('3) postject 로 blob 주입');
const npx = isWin ? 'npx.cmd' : 'npx';
execFileSync(npx, ['--yes', 'postject@1.0.0-alpha.6', out, 'NODE_SEA_BLOB', path.join('dist', 'sea-prep.blob'),
  '--sentinel-fuse', 'NODE_SEA_FUSE_fce680ab2cc467b6e072b8b5df1996b2'],
  { cwd: root, stdio: 'inherit', shell: isWin });

console.log(`완료: ${out}`);
