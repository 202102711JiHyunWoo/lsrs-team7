'use strict';
// Verify the real UI and API against a disposable demo database.
const { chromium } = require('playwright');
const assert = require('node:assert/strict');
const fs = require('node:fs/promises');
const path = require('node:path');
const os = require('node:os');
const { spawn } = require('node:child_process');
const root = path.resolve(__dirname, '..');
const base = `http://127.0.0.1:${process.env.LSRS_DEADLINE_TEST_PORT || 18091}`;
const checks = [], errors = [];
let server, browser, temp, log;
const sleep = ms => new Promise(resolve => setTimeout(resolve, ms));
async function until(fn, label, timeout = 20000) {
  const start = Date.now();
  while (Date.now() - start < timeout) { if (await fn()) return; await sleep(100); }
  throw new Error(`Timed out: ${label}`);
}
async function api(endpoint, token, body, method = body ? 'POST' : 'GET') {
  const response = await fetch(base + endpoint, { method,
    headers: { 'Content-Type': 'application/json', ...(token ? { Authorization: `Bearer ${token}` } : {}) },
    body: body === undefined ? undefined : JSON.stringify(body) });
  const data = await response.json();
  assert.ok(response.ok, `${endpoint}: ${response.status} ${JSON.stringify(data)}`);
  return data;
}
async function login(identifier) {
  return (await api('/api/auth/tokens', null, { identifier, password: 'Demo1234!' })).accessToken;
}
async function setGrace(admin, grace) {
  const current = await api('/api/admin/policies', admin);
  return api('/api/admin/policies', admin, { mode: 'NORMAL', versionNo: current.versionNo,
    normalMaxMinutes: 240, examMaxMinutes: 180, graceMinutes: grace,
    noShowThreshold: 3, restrictionDays: 3 }, 'PUT');
}
(async () => {
  temp = await fs.mkdtemp(path.join(os.tmpdir(), 'lsrs-deadline-'));
  log = await fs.open(path.join(temp, 'server.log'), 'w');
  server = spawn(process.env.LSRS_JAVA || 'java', ['-jar',
    process.env.LSRS_TEST_JAR || path.join(root, 'build/libs/lsrs-sprint1.jar'),
    '--spring.profiles.active=demo', `--server.port=${new URL(base).port}`,
    `--spring.datasource.url=jdbc:h2:file:${path.join(temp, 'db')};DB_CLOSE_ON_EXIT=FALSE;LOCK_TIMEOUT=10000`,
    `--app.jwt.key-file=${path.join(temp, 'jwt.key')}`,
    `--app.mail.outbox-directory=${path.join(temp, 'mailbox')}`],
    { cwd: temp, stdio: ['ignore', log.fd, log.fd] });
  await until(async () => { try { return (await fetch(base + '/api/app-info')).ok; } catch { return false; } }, 'server startup', 60000);
  let admin;
  await until(async () => { try { admin = await login('admin@example.test'); return true; } catch { return false; } }, 'demo accounts');
  const student = await login('student@example.test');
  browser = await chromium.launch({ headless: true,
    ...(process.env.LSRS_BROWSER_EXECUTABLE ? { executablePath: process.env.LSRS_BROWSER_EXECUTABLE } : {}) });
  const context = await browser.newContext();
  await context.addInitScript(token => sessionStorage.setItem('lsrs.token', token), student);
  const page = await context.newPage();
  page.on('pageerror', error => errors.push(error.message));
  const scenarios = [
    { name: 'grace before end is inclusive', grace: 15, start: '10:00', end: '10:30', expected: '10:15까지 체크인해 주세요' },
    { name: 'grace equal to end uses before', grace: 30, start: '10:00', end: '10:30', expected: '10:30 전에 체크인해 주세요' },
    { name: 'long grace is capped by end', grace: 180, start: '10:00', end: '10:30', expected: '10:30 전에 체크인해 주세요' },
    { name: 'midnight end displays 24:00', grace: 180, start: '23:30', end: '24:00', expected: '24:00 전에 체크인해 주세요' },
    { name: 'existing reservation keeps its original deadline after policy change', grace: 15, start: '10:00', end: '10:30', expected: '10:15까지 체크인해 주세요', changeGrace: 180 }
  ];
  for (const scenario of scenarios) {
    await setGrace(admin, scenario.grace);
    await page.goto(base);
    await page.locator('[data-seat-code="C03"]').waitFor();
    await page.locator('#start-time').selectOption(scenario.start);
    await page.locator('#end-time').selectOption(scenario.end);
    await page.locator('#query-button').click();
    await until(async () => await page.locator('#query-button').isEnabled() &&
      (await page.locator('#summary-time').innerText()).includes(scenario.end), 'seat lookup');
    await page.locator('[data-seat-code="C03"]').click();
    await page.locator('#reserve-button').click();
    assert.ok((await page.locator('#confirm-text').innerText()).includes(scenario.expected), 'booking confirmation');
    await page.locator('#confirm-action').click();
    await until(() => page.locator('#confirm-dialog').evaluate(node => !node.open), 'booking');
    await page.locator('.reservation-card .deadline').waitFor();
    const reservation = (await api('/api/me/reservations', student)).find(row => row.status === 'RESERVED');
    assert.ok(reservation);
    if (scenario.changeGrace) {
      await setGrace(admin, scenario.changeGrace);
      await page.locator('#refresh-button').click();
      await until(async () => (await page.locator('#policy-grace').innerText()) === '180분', 'policy refresh');
    }
    assert.equal(await page.locator('.reservation-card .deadline').innerText(), scenario.expected, 'reservation card');
    await page.getByRole('button', { name: 'QR 체크인', exact: true }).click();
    assert.ok((await page.locator('#checkin-description').innerText()).includes(scenario.expected), 'QR dialog');
    if (scenario.name === 'long grace is capped by end') {
      await fs.mkdir(path.join(root, 'reports'), { recursive: true });
      await page.screenshot({ path: path.join(root, 'reports/checkin-deadline.png'), fullPage: true });
    }
    await page.locator('#checkin-dialog [data-close]').click();
    await api(`/api/reservations/${reservation.id}/cancellations`, student, {});
    checks.push(scenario.name); console.log('PASS ' + scenario.name);
  }
  assert.deepEqual(errors, []);
})().catch(async error => {
  console.error(error); process.exitCode = 1;
  if (temp) { try { console.error((await fs.readFile(path.join(temp, 'server.log'), 'utf8')).slice(-5000)); } catch {} }
}).finally(async () => {
  await fs.mkdir(path.join(root, 'reports'), { recursive: true });
  await fs.writeFile(path.join(root, 'reports/checkin-deadline-e2e.json'), JSON.stringify({
    pass: !process.exitCode, checks, pageErrors: errors }, null, 2));
  if (browser) await browser.close();
  if (server && server.exitCode === null) {
    const exited = new Promise(resolve => server.once('exit', resolve));
    server.kill('SIGTERM');
    await Promise.race([exited, sleep(5000)]);
    if (server.exitCode === null) { server.kill('SIGKILL'); await exited; }
  }
  if (log) await log.close();
  if (temp) {
    const resolved = await fs.realpath(temp), parent = await fs.realpath(os.tmpdir());
    assert.equal(path.dirname(resolved), parent);
    assert.ok(path.basename(resolved).startsWith('lsrs-deadline-'));
    await fs.rm(resolved, { recursive: true, force: true });
  }
});
