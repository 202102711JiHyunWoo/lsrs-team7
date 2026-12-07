'use strict';
const fs = require('node:fs/promises');
const path = require('node:path');
const os = require('node:os');
const { execFileSync } = require('node:child_process');
const assert = require('node:assert/strict');

class HttpPerformanceReport {
  constructor(directory, requests = 100) {
    this.directory = directory; this.samples = [];
    let revision = 'unknown';
    try { revision = execFileSync('git', ['rev-parse', 'HEAD'], { encoding: 'utf8', timeout: 2000, stdio: ['ignore', 'pipe', 'ignore'] }).trim(); } catch {}
    this.result = { startedAt: new Date().toISOString(), finishedAt: null, revision,
      status: 'NOT_RUN', stage: 'suite setup', failedRequest: null, requests, measuredRequests: 0,
      thresholdEachMs: 500, warmup: 10, database: 'real file H2; disposable demo data; 48 seats',
      transport: 'real loopback HTTP including JWT/MVC/JPA; sequential',
      environment: { node: process.version, os: `${os.platform()} ${os.release()} ${os.arch()}`, processors: os.cpus().length },
      pass: false, error: null, p50: null, p95: null, max: null };
  }
  stage(name, request = null) { this.result.stage = name; this.result.failedRequest = request; }
  record(request, ms, expected, actual, pass, error = '') { this.samples.push({ request, ms, expected, actual, pass, error }); }
  async write() {
    await fs.mkdir(this.directory, { recursive: true });
    const sorted = this.samples.map(s => s.ms).sort((a, b) => a - b);
    Object.assign(this.result, { measuredRequests: sorted.length,
      p50: sorted.length ? sorted[Math.ceil(sorted.length * .5) - 1] : null,
      p95: sorted.length ? sorted[Math.ceil(sorted.length * .95) - 1] : null,
      max: sorted.length ? sorted.at(-1) : null });
    const cell = value => `"${String(value).replaceAll('"', '""')}"`;
    const csv = 'request,milliseconds,expected_state,seat_state,pass,error\n' + this.samples.map(s =>
      [s.request, s.ms.toFixed(3), cell(s.expected), cell(s.actual), s.pass, cell(s.error)].join(',')).join('\n') + (this.samples.length ? '\n' : '');
    await fs.writeFile(path.join(this.directory, 'sprint2-http-performance.csv'), csv);
    await fs.writeFile(path.join(this.directory, 'sprint2-http-performance.json'), JSON.stringify(this.result, null, 2));
  }
  async fail(error) {
    if (this.result.status === 'PASSED') return;
    Object.assign(this.result, { status: 'FAILED', pass: false, error: String(error), finishedAt: new Date().toISOString() });
    await this.write();
  }
  async run(work) {
    this.result.status = 'RUNNING'; await this.write();
    try {
      await work();
      assert.equal(this.samples.length, this.result.requests, 'Incomplete performance measurement');
      assert.ok(this.samples.every(s => s.pass && s.ms <= this.result.thresholdEachMs), 'Failed performance measurement');
      Object.assign(this.result, { status: 'PASSED', stage: 'complete', failedRequest: null, pass: true });
    } catch (error) {
      await this.fail(error); throw error;
    } finally {
      this.result.finishedAt = new Date().toISOString(); await this.write();
    }
  }
}
module.exports = { HttpPerformanceReport };
