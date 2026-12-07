'use strict';
// Uses only disposable demo data. No existing data directory is opened or removed.
const { chromium } = require('playwright');
const assert = require('node:assert/strict');
const fs = require('node:fs/promises');
const path = require('node:path');
const os = require('node:os');
const { spawn } = require('node:child_process');
const { HttpPerformanceReport } = require('./http-performance-report.cjs');
const root = path.resolve(__dirname, '..');
const httpPerformance = new HttpPerformanceReport(path.join(root, 'reports'));
const base = `http://127.0.0.1:${process.env.LSRS_S2_E2E_PORT || 18089}`;
const checks = [], errors = [];
let server, browser, temp, log;
const sleep = ms => new Promise(resolve => setTimeout(resolve, ms));
async function until(fn, label, timeout = 20000) {
  const start = Date.now();
  while (Date.now() - start < timeout) { if (await fn()) return; await sleep(80); }
  throw new Error(`Timed out: ${label}`);
}
async function api(endpoint, token, body, method = body ? 'POST' : 'GET') {
  const response = await fetch(base + endpoint, { method,
    headers: { 'Content-Type': 'application/json', ...(token ? { Authorization: `Bearer ${token}` } : {}) },
    body: body ? JSON.stringify(body) : undefined });
  const data = await response.json(); return { status: response.status, data };
}
async function login(identifier) {
  const result = await api('/api/auth/tokens', null, { identifier, password: 'Demo1234!' });
  assert.equal(result.status, 200, JSON.stringify(result.data)); return result.data.accessToken;
}
async function check(name, fn) { await fn(); checks.push(name); console.log('PASS ' + name); }
async function openHistory(page) {
  const history = page.locator('.reservation-history');
  if (!await history.evaluate(node => node.open)) await history.locator('summary').click();
}
async function refreshStudent(page) {
  const token = await login('student@example.test');
  await page.goto(base + '/favicon.svg'); await page.evaluate(t => sessionStorage.setItem('lsrs.token', t), token);
  await page.goto(base); await page.locator('[data-seat-code="C03"]').waitFor();
  return token;
}
async function book(page, code) {
  await page.locator(`[data-seat-code="${code}"]`).click();
  await page.locator('#reserve-button').click(); await page.locator('#confirm-action').click();
  await until(() => page.locator('#confirm-dialog').evaluate(n => !n.open), 'booking response');
  await page.locator('#my-list .reservation-card').waitFor();
}
async function advance(page, minutes) {
  await page.locator('#demo-advance-minutes').selectOption(String(minutes));
  await page.locator('#demo-advance').click();
  await until(async () => await page.locator('#demo-advance').isEnabled() && /시연 시각:/.test(await page.locator('#demo-clock-message').innerText()), 'demo time moved');
  return (await api('/api/app-info')).data.serverTime;
}
async function shot(page, name) {
  await fs.mkdir(path.join(root, 'reports/sprint2-screenshots'), { recursive: true });
  await page.screenshot({ path: path.join(root, 'reports/sprint2-screenshots', name + '.png'), fullPage: true });
}
(async () => {
  await httpPerformance.write();
  temp = await fs.mkdtemp(path.join(os.tmpdir(), 'lsrs-sprint2-e2e-'));
  await fs.mkdir(path.join(root, 'reports'), { recursive: true });
  log = require('node:fs').openSync(path.join(root, 'reports/sprint2-e2e-server.log'), 'w');
  const jar = process.env.LSRS_TEST_JAR || path.join(root, 'build/libs/lsrs-sprint1.jar');
  server = spawn(process.env.LSRS_JAVA || 'java', ['-jar', jar, '--spring.profiles.active=demo',
    `--server.port=${new URL(base).port}`, `--app.public-base-url=${base}`,
    `--spring.datasource.url=jdbc:h2:file:${path.join(temp, 'db')};DB_CLOSE_ON_EXIT=FALSE;LOCK_TIMEOUT=10000`,
    `--app.jwt.key-file=${path.join(temp, 'jwt.key')}`, `--app.mail.outbox-directory=${path.join(temp, 'mailbox')}`],
    { cwd: temp, stdio: ['ignore', log, log] });
  await until(async () => { try { return (await fetch(base + '/api/app-info')).ok; } catch { return false; } }, 'startup', 60000);
  let admin;
  await until(async () => { try { admin = await login('admin@example.test'); return true; } catch { return false; } }, 'seed data');
  const all = (await api('/api/admin/seats', admin)).data;
  const seat = code => all.find(s => s.code === code);
  browser = await chromium.launch({ headless: true, args: ['--no-sandbox'],
    ...(process.env.LSRS_BROWSER_EXECUTABLE ? { executablePath: process.env.LSRS_BROWSER_EXECUTABLE } : {}) });
  const ac = await browser.newContext({ viewport: { width: 1440, height: 1100 } });
  const sc = await browser.newContext({ viewport: { width: 1440, height: 1100 } });
  const ap = await ac.newPage(), sp = await sc.newPage();
  for (const page of [ap, sp]) page.on('pageerror', error => errors.push(error.message));
  await check('US15/16 administrator edits all policy values', async () => {
    await ap.goto(base); await ap.locator('#demo-admin').click(); await ap.locator('#qr-preview img').waitFor();
    assert.equal(await ap.locator('#admin-normal').inputValue(), '240');
    assert.equal(await ap.locator('#admin-exam').inputValue(), '180');
    await ap.locator('#admin-grace').fill('1');
    await ap.locator('#policy-form button[type=submit]').click();
    await until(async () => /정책을 저장/.test(await ap.locator('#policy-message').innerText()), 'policy saved');
    const saved = (await api('/api/admin/policies', admin)).data;
    assert.equal(saved.graceMinutes, 1); assert.equal(saved.noShowThreshold, 3);
    await shot(ap, 'admin-policy');
  });
  let r, student;
  await check('US08/09 booking and real QR image check-in', async () => {
    student = await refreshStudent(sp); await book(sp, 'C03');
    r = (await api('/api/me/reservations', student)).data[0];
    const image = await fetch(base + `/api/admin/seats/${seat('C03').id}/qr.png`, { headers: { Authorization: `Bearer ${admin}` } });
    const png = path.join(temp, 'C03.png'); await fs.writeFile(png, Buffer.from(await image.arrayBuffer()));
    await sp.getByRole('button', { name: 'QR 체크인', exact: true }).click();
    await sp.locator('#qr-file').setInputFiles(png);
    await sp.getByRole('button', { name: '30분 연장', exact: true }).waitFor();
    assert.equal((await api(`/api/reservations/${r.id}`, student)).data.status, 'CHECKED_IN');
  });
  await check('US09 successful extension changes displayed and stored end time', async () => {
    await sp.getByRole('button', { name: '30분 연장', exact: true }).click(); await sp.locator('#confirm-action').click();
    await until(() => sp.locator('#confirm-dialog').evaluate(n => !n.open), 'extended');
    await until(async () => /11:30/.test(await sp.locator('.reservation-card .reservation-time').innerText()), 'new end shown');
    assert.equal((await api(`/api/reservations/${r.id}`, student)).data.endAt, '2026-11-14T02:30:00Z');
    await shot(sp, 'extension');
  });
  await check('US09 occupied next slot rejects extension without changing end time', async () => {
    const competitor = await login('reserved@example.test');
    const policy = (await api('/api/admin/policies', admin)).data;
    const result = await api('/api/reservations', competitor, { seatId: seat('C03').id, startAt: '2026-11-14T11:30:00+09:00', endAt: '2026-11-14T12:00:00+09:00', policyVersion: policy.versionNo });
    assert.equal(result.status, 201, JSON.stringify(result.data));
    await sp.getByRole('button', { name: '30분 연장', exact: true }).click(); await sp.locator('#confirm-action').click();
    await until(async () => /추가 시간대/.test(await sp.locator('#confirm-error').innerText()), 'extension conflict');
    assert.equal((await api(`/api/reservations/${r.id}`, student)).data.endAt, '2026-11-14T02:30:00Z');
    await sp.locator('#confirm-dialog [data-close]').first().click();
  });
  await check('US08 completed reservation remains in readable history', async () => {
    await sp.getByRole('button', { name: '퇴실하고 좌석 반환', exact: true }).click(); await sp.locator('#confirm-action').click();
    await sp.locator('.reservation-history summary').waitFor(); await openHistory(sp);
    assert.match(await sp.locator('.reservation-history').innerText(), /C03.*이용 완료/);
    assert.equal(await sp.locator('[data-seat-code="C03"]').isEnabled(), true);
  });
  await check('Sprint1 cancellation regression releases seat and preserves history', async () => {
    await book(sp, 'C04'); await sp.getByRole('button', { name: '예약 취소', exact: true }).click(); await sp.locator('#confirm-action').click();
    await until(() => sp.locator('#confirm-dialog').evaluate(n => !n.open), 'cancelled');
    await until(() => sp.locator('[data-seat-code="C04"]').isEnabled(), 'cancelled seat available');
    await openHistory(sp);
    assert.match(await sp.locator('.reservation-history').innerText(), /C04.*예약 취소/);
  });
  await check('US15/16 invalid policy values and unauthorized edits are rejected', async () => {
    let policy = (await api('/api/admin/policies', admin)).data;
    const body = { mode: policy.mode, versionNo: policy.versionNo, normalMaxMinutes: 37, examMaxMinutes: 180, graceMinutes: 1, noShowThreshold: 3, restrictionDays: 3 };
    assert.equal((await api('/api/admin/policies', admin, body, 'PUT')).status, 400);
    body.normalMaxMinutes = 240; body.graceMinutes = 1.5;
    assert.equal((await api('/api/admin/policies', admin, body, 'PUT')).status, 400);
    assert.equal((await api('/api/admin/policies', student, body, 'PUT')).status, 403);
    assert.equal((await api('/api/reservations/1', student)).status, 403);
    assert.equal((await api('/api/admin/policies', admin)).data.versionNo, policy.versionNo);
  });
  await advance(ap, 16); // 10:16; keep original seeded reservation deadline semantics.
  await check('US13/14 three genuine no-shows lead to one three-day restriction', async () => {
    for (let i = 0; i < 3; i++) {
      student = await login('student@example.test'); admin = await login('admin@example.test');
      const now = Date.parse((await api('/api/app-info')).data.serverTime);
      const start = Math.ceil(now / 1800000) * 1800000;
      const policy = (await api('/api/admin/policies', admin)).data;
      const created = await api('/api/reservations', student, { seatId: seat('C05').id, startAt: new Date(start).toISOString(), endAt: new Date(start + 1800000).toISOString(), policyVersion: policy.versionNo });
      assert.equal(created.status, 201, JSON.stringify(created.data));
      await advance(ap, i === 0 ? 16 : 30);
      student = await login('student@example.test');
      const detail = await api(`/api/reservations/${created.data.id}`, student);
      assert.equal(detail.data.status, 'AUTO_CANCELLED');
      assert.equal((await api('/api/me', student)).data.noShowCount, i + 1);
    }
    const me = (await api('/api/me', student)).data;
    const now = Date.parse((await api('/api/app-info')).data.serverTime);
    assert.equal(Date.parse(me.restrictedUntil), now + 3 * 86400000);
    await refreshStudent(sp);
    await until(async () => /예약·연장이 제한/.test(await sp.locator('#restriction-notice').innerText()), 'restriction visible');
    await openHistory(sp);
    assert.match(await sp.locator('.reservation-history').innerText(), /노쇼 자동 취소/);
    const start = Math.ceil(now / 1800000) * 1800000;
    const denied = await api('/api/reservations', student, { seatId: seat('C06').id, startAt: new Date(start).toISOString(), endAt: new Date(start + 1800000).toISOString(), policyVersion: 2 });
    assert.equal(denied.status, 409); assert.equal(denied.data.code, 'RESERVATION_RESTRICTED');
    await shot(sp, 'no-show-restriction');
  });
  await check('US14 restriction expires and a new booking succeeds after three days', async () => {
    await advance(ap, 4320); student = await refreshStudent(sp);
    await until(async () => /현재 예약 제한 없음/.test(await sp.locator('#restriction-notice').innerText()), 'restriction expired');
    await book(sp, 'C06');
    assert.equal((await api('/api/me/reservations', student)).data.filter(r => r.status === 'RESERVED').length, 1);
  });
  await check('US05 100 real HTTP queries verify another student sees booking, check-in, return and cancellation', async () => httpPerformance.run(async () => {
    httpPerformance.stage('setup');
    student = await login('student@example.test'); admin = await login('admin@example.test');
    let active = (await api('/api/me/reservations', student)).data.find(r => r.status === 'RESERVED');
    assert.ok(active);
    const now = Date.parse((await api('/api/app-info')).data.serverTime);
    const minutesToStart = (Date.parse(active.startAt) - now) / 60000;
    if (minutesToStart > 0) assert.equal((await api('/api/admin/demo/clock', admin, { additionalMinutes: minutesToStart })).status, 200);
    student = await login('student@example.test'); admin = await login('admin@example.test');
    const observer = await login('other@example.test');
    const policy = (await api('/api/admin/policies', admin)).data;
    const png = await fetch(base + `/api/admin/seats/${active.seatId}/qr.png`, { headers: { Authorization: `Bearer ${admin}` } });
    assert.equal(png.status, 200);
    const qrPayload = await sp.evaluate(async data => {
      const image = new Image(); image.src = 'data:image/png;base64,' + data; await image.decode();
      const canvas = document.createElement('canvas'); canvas.width = image.width; canvas.height = image.height;
      const context = canvas.getContext('2d'); context.drawImage(image, 0, 0);
      const pixels = context.getImageData(0, 0, canvas.width, canvas.height);
      const decoded = window.jsQR(pixels.data, pixels.width, pixels.height);
      if (!decoded) throw new Error('Could not decode seat QR');
      return decoded.data;
    }, Buffer.from(await png.arrayBuffer()).toString('base64'));
    const qrToken = qrPayload.split('|')[2];
    const local = new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Seoul', year: 'numeric', month: '2-digit', day: '2-digit' }).format(new Date(active.startAt));
    const from = new Intl.DateTimeFormat('en-GB', { timeZone: 'Asia/Seoul', hour: '2-digit', minute: '2-digit', hourCycle: 'h23' }).format(new Date(active.startAt));
    const end = new Intl.DateTimeFormat('en-GB', { timeZone: 'Asia/Seoul', hour: '2-digit', minute: '2-digit', hourCycle: 'h23' }).format(new Date(active.endAt));
    const endpoint = '/api/seats?' + new URLSearchParams({ date: local, start: from, end });
    let initialAvailable;
    for (let i = 0; i < 10; i++) {
      httpPerformance.stage('warmup', i + 1);
      const response = await api(endpoint, observer); assert.equal(response.status, 200);
      initialAvailable = response.data.availableCount;
    }
    for (let i = 0; i < 100; i++) {
      httpPerformance.stage('mutation', i + 1);
      if (i === 20) assert.equal((await api(`/api/reservations/${active.id}/check-ins`, student, { qrToken })).status, 200);
      if (i === 40) assert.equal((await api(`/api/reservations/${active.id}/check-outs`, student, {})).status, 200);
      if (i === 60) {
        const created = await api('/api/reservations', student, { seatId: active.seatId, startAt: active.startAt, endAt: active.endAt, policyVersion: policy.versionNo });
        assert.equal(created.status, 201, JSON.stringify(created.data)); active = created.data;
      }
      if (i === 80) assert.equal((await api(`/api/reservations/${active.id}/cancellations`, student, {})).status, 200);
      const expected = i < 20 ? 'RESERVED' : i < 40 ? 'IN_USE' : i < 60 ? 'AVAILABLE' : i < 80 ? 'RESERVED' : 'AVAILABLE';
      httpPerformance.stage('query', i + 1);
      const start = performance.now(); let ms, actual = '';
      try {
        const response = await api(endpoint, observer); ms = performance.now() - start;
        assert.equal(response.status, 200);
        const observed = response.data.seats.find(s => s.id === active.seatId); actual = observed.displayStatus;
        assert.equal(actual, expected); assert.equal(observed.available, expected === 'AVAILABLE');
        assert.equal(response.data.availableCount, initialAvailable + (expected === 'AVAILABLE' ? 1 : 0));
        assert.ok(ms <= 500, `Request ${i + 1}: ${ms}ms exceeds 500ms`);
        httpPerformance.record(i + 1, ms, expected, actual, true);
      } catch (error) {
        httpPerformance.record(i + 1, ms ?? performance.now() - start, expected, actual, false, String(error)); throw error;
      }
    }
  }));
  await check('US08 mobile history and administrator policy form fit 390px viewport', async () => {
    for (const page of [sp, ap]) {
      await page.setViewportSize({ width: 390, height: 844 });
      assert.equal(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth), true);
    }
    await shot(ap, 'mobile-admin'); await shot(sp, 'mobile-student');
  });
  assert.deepEqual(errors, []);
  await fs.writeFile(path.join(root, 'reports/sprint2-e2e.json'), JSON.stringify({ pass: true, checks, pageErrors: errors }, null, 2));
})().catch(async error => {
  console.error(error); process.exitCode = 1;
  await httpPerformance.fail(error);
  await fs.writeFile(path.join(root, 'reports/sprint2-e2e.json'), JSON.stringify({ pass: false, checks, pageErrors: errors, error: String(error) }, null, 2));
}).finally(async () => {
  if (browser) await browser.close();
  if (server) { server.kill('SIGTERM'); await new Promise(resolve => { server.once('exit', resolve); setTimeout(() => { server.kill('SIGKILL'); resolve(); }, 5000).unref(); }); }
  if (log !== undefined) require('node:fs').closeSync(log);
  if (temp) {
    const resolved = await fs.realpath(temp);
    assert.equal(path.dirname(resolved), await fs.realpath(os.tmpdir()));
    assert.ok(path.basename(resolved).startsWith('lsrs-sprint2-e2e-'));
    await fs.rm(resolved, { recursive: true, force: true });
  }
});
