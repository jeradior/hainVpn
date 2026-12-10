'use strict';
const test = require('node:test');
const assert = require('node:assert');
const { validateConfig, mapState } = require('../server.js');

const K = 'A'.repeat(43) + '=';
const good = `[Interface]\nPrivateKey = ${K}\nAddress = 10.66.66.2/32\nDNS = 1.1.1.1\n\n[Peer]\nPublicKey = ${K}\nEndpoint = 1.2.3.4:51820\nAllowedIPs = 0.0.0.0/0, ::/0\n`;

test('정상 설정은 통과', () => { validateConfig(good); validateConfig(good.replace(/\n/g, '\r\n')); });
test('PrivateKey 없으면 거부', () => assert.throws(() => validateConfig(good.replace(/PrivateKey.*\n/, '')), /PrivateKey/));
test('Endpoint 포트 없으면 거부', () => assert.throws(() => validateConfig(good.replace(':51820', '')), /Endpoint/));
test('PostUp 스크립트 거부', () => assert.throws(() => validateConfig(good + 'PostUp = calc.exe\n'), /PostUp/));
test('빈 값 거부', () => assert.throws(() => validateConfig(''), /비어/));
test('서비스 상태 매핑', () => {
  assert.strictEqual(mapState('RUNNING'), 'connected');
  assert.strictEqual(mapState('START_PENDING'), 'connecting');
  assert.strictEqual(mapState(null), 'disconnected');
});

const { parseScState } = require('../server.js');
test('sc query 상태 파싱 (영어/한국어 Windows)', () => {
  const en = 'SERVICE_NAME: WireGuardTunnel$hain\r\n        TYPE               : 10  WIN32_OWN_PROCESS\r\n        STATE              : 4  RUNNING\r\n';
  const ko = 'SERVICE_NAME: WireGuardTunnel$hain\r\n        종류               : 10  WIN32_OWN_PROCESS\r\n        상태               : 4  RUNNING\r\n                                (STOPPABLE, NOT_PAUSABLE, ACCEPTS_SHUTDOWN)\r\n';
  assert.strictEqual(parseScState(en), 'RUNNING');
  assert.strictEqual(parseScState(ko), 'RUNNING');
  assert.strictEqual(parseScState(ko.replace('4  RUNNING', '1  STOPPED')), 'STOPPED');
  assert.strictEqual(parseScState(''), null);
});

const { parseWgDump } = require('../server.js');
test('wg dump 파싱 (피어 합계)', () => {
  const dump = 'priv\tpub\t0\toff\r\n' +
    'peerA\t(none)\t168.110.20.244:51820\t0.0.0.0/0\t1765384000\t1000\t200\t25\r\n' +
    'peerB\t(none)\t(none)\t10.0.0.0/8\t0\t5\t7\toff\r\n';
  assert.deepStrictEqual(parseWgDump(dump), { endpoint: '168.110.20.244:51820', latestHandshake: 1765384000, rxBytes: 1005, txBytes: 207 });
  assert.strictEqual(parseWgDump('priv\tpub\t0\toff\n'), null);
});
