'use strict';
const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs/promises');
const os = require('node:os');
const path = require('node:path');
const { HttpPerformanceReport } = require('./http-performance-report.cjs');
async function fixture(t) {
  const directory = await fs.mkdtemp(path.join(os.tmpdir(), 'lsrs-http-report-test-'));
  t.after(async () => {
    const resolved = await fs.realpath(directory);
    assert.equal(path.dirname(resolved), await fs.realpath(os.tmpdir()));
    assert.ok(path.basename(resolved).startsWith('lsrs-http-report-test-'));
    await fs.rm(resolved, { recursive: true, force: true });
  });
  return { directory, read: async () => JSON.parse(await fs.readFile(path.join(directory, 'sprint2-http-performance.json'), 'utf8')) };
}
test('a state failure replaces previous success and retains the failed request', async t => {
  const f = await fixture(t);
  await fs.writeFile(path.join(f.directory, 'sprint2-http-performance.json'), '{"pass":true,"old":true}');
  const report = new HttpPerformanceReport(f.directory, 100);
  await assert.rejects(report.run(async () => {
    assert.equal((await f.read()).pass, false);
    assert.equal((await f.read()).old, undefined);
    report.stage('query', 2); report.record(1, 10, 'RESERVED', 'RESERVED', true);
    report.record(2, 12, 'IN_USE', 'AVAILABLE', false, 'wrong state');
    throw new Error('wrong state');
  }), /wrong state/);
  const result = await f.read();
  assert.equal(result.status, 'FAILED'); assert.equal(result.failedRequest, 2);
  assert.equal(result.measuredRequests, 2); assert.equal(result.pass, false);
  assert.match(result.error, /wrong state/); assert.ok(result.startedAt && result.finishedAt && result.revision);
  assert.match(await fs.readFile(path.join(f.directory, 'sprint2-http-performance.csv'), 'utf8'), /IN_USE.*AVAILABLE.*false.*wrong state/);
});
test('warmup failure writes a fresh empty failure result', async t => {
  const f = await fixture(t); const report = new HttpPerformanceReport(f.directory);
  await assert.rejects(report.run(async () => { report.stage('warmup', 3); throw new Error('HTTP 500'); }), /HTTP 500/);
  const result = await f.read();
  assert.equal(result.status, 'FAILED'); assert.equal(result.stage, 'warmup');
  assert.equal(result.measuredRequests, 0); assert.equal(result.max, null);
});
test('latency failure cannot result in a passing report', async t => {
  const f = await fixture(t); const report = new HttpPerformanceReport(f.directory, 1);
  await assert.rejects(report.run(async () => report.record(1, 501, 'RESERVED', 'RESERVED', false, 'over 500ms')));
  const result = await f.read(); assert.equal(result.pass, false); assert.equal(result.max, 501);
});
test('complete success and incomplete measurement are distinguished', async t => {
  const f = await fixture(t); const report = new HttpPerformanceReport(f.directory, 1);
  await report.run(async () => report.record(1, 10, 'RESERVED', 'RESERVED', true));
  assert.equal((await f.read()).pass, true);
  const incomplete = new HttpPerformanceReport(f.directory, 100);
  await assert.rejects(incomplete.run(async () => {}), /Incomplete/);
  assert.equal((await f.read()).pass, false);
});
