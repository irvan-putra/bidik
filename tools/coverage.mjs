#!/usr/bin/env node
// Measures what the site's own scripts execute in a real browser.
//
//     node tools/coverage.mjs
//
// Serves site/ over http, loads the page in headless Chrome, records a short
// clip inside the page (canvas capture into MediaRecorder) and hands it to the
// page's own file input, so no video fixture is checked in, then runs the loop
// search and the GIF export on it and prints the ranges V8 executed. Exits
// non-zero when a check fails, so a run that breaks the page is red.
//
// Needs Node 22 or newer (the CDP client is the global WebSocket) and a
// Chrome/Chromium binary (CHROME_PATH overrides the search).

import { readFile } from 'node:fs/promises';
import { createServer } from 'node:http';
import { createRequire } from 'node:module';
import { dirname, extname, join, normalize } from 'node:path';
import { fileURLToPath } from 'node:url';

const require = createRequire(import.meta.url);
const { collect } = require('./v8-coverage.cjs');

const SITE = join(dirname(fileURLToPath(import.meta.url)), '..', 'site');
const TYPES = {
  '.html': 'text/html; charset=utf-8',
  '.js': 'text/javascript; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.png': 'image/png',
};

const server = createServer(async (request, response) => {
  const path = normalize(decodeURIComponent(new URL(request.url, 'http://x').pathname));
  const file = join(SITE, path === '/' ? 'index.html' : path);
  try {
    const body = await readFile(file);
    response.writeHead(200, { 'content-type': TYPES[extname(file)] || 'application/octet-stream' });
    response.end(body);
  } catch {
    response.writeHead(404);
    response.end('not found');
  }
});
await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
const base = `http://127.0.0.1:${server.address().port}/`;

const checks = [];
function check(name, ok, detail) {
  checks.push({ name, ok, detail });
}

async function evaluate(cdp, sessionId, expression) {
  const result = await cdp.send(
    'Runtime.evaluate',
    { expression, returnByValue: true, awaitPromise: true },
    sessionId
  );
  if (result.exceptionDetails) {
    throw new Error(result.exceptionDetails.exception?.description || result.exceptionDetails.text);
  }
  return result.result.value;
}

async function waitFor(cdp, sessionId, sleep, expression, done, tries = 600) {
  let value = '';
  for (let i = 0; i < tries; i += 1) {
    value = await evaluate(cdp, sessionId, expression);
    if (done(value)) return value;
    await sleep(100);
  }
  return value;
}

// A clip recorded by the page itself: a moving square on a changing field, long
// enough for the loop search's 0.4 s minimum. Handed to the page's own input as
// a File, so the harness carries no binary fixture.
const RECORD = `(async function () {
  var c = document.createElement("canvas"); c.width = 160; c.height = 120;
  var g = c.getContext("2d");
  var stream = c.captureStream(30), chunks = [];
  var rec = new MediaRecorder(stream, { mimeType: "video/webm;codecs=vp8" });
  rec.ondataavailable = function (e) { if (e.data.size) chunks.push(e.data); };
  var stopped = new Promise(function (r) { rec.onstop = r; });
  rec.start();
  var i = 0;
  var iv = setInterval(function () {
    g.fillStyle = i % 2 ? "#2244aa" : "#aa2244"; g.fillRect(0, 0, 160, 120);
    g.fillStyle = "#ffffff"; g.fillRect((i * 9) % 130, 30, 24, 24);
    i += 1;
  }, 33);
  await new Promise(function (r) { setTimeout(r, 1500); });
  clearInterval(iv); rec.stop(); await stopped;
  var blob = new Blob(chunks, { type: "video/webm" });
  var dt = new DataTransfer();
  dt.items.add(new File([blob], "clip.webm", { type: "video/webm" }));
  var input = document.getElementById("f");
  input.files = dt.files;
  input.dispatchEvent(new Event("change", { bubbles: true }));
  return blob.size;
})()`;

let result;
try {
  result = await collect({
    url: base,
    settleMs: 300,
    setup: async ({ cdp, sessionId, sleep }) => {
      check(
        'the page starts with analysis disabled',
        (await evaluate(cdp, sessionId, 'document.getElementById("an").disabled')) === true,
        'enabled'
      );

      const size = await evaluate(cdp, sessionId, RECORD);
      check('the page records a clip and takes it as the file', size > 1000, String(size));

      const loaded = await waitFor(
        cdp,
        sessionId,
        sleep,
        'JSON.stringify([document.getElementById("ast").textContent, document.getElementById("an").disabled])',
        (v) => JSON.parse(v)[1] === false
      );
      check('the clip loads and enables analysis', /^Length \d+\.\d s\.$/.test(JSON.parse(loaded)[0]), loaded);

      await evaluate(cdp, sessionId, 'document.getElementById("an").click()');
      const analysed = await waitFor(
        cdp,
        sessionId,
        sleep,
        'JSON.stringify([document.getElementById("ast").textContent, document.getElementById("res").hidden, document.getElementById("note").textContent.slice(0, 40), document.querySelectorAll("#cands button").length])',
        (v) => JSON.parse(v)[0] === 'Done.' || JSON.parse(v)[0].startsWith('Failed')
      );
      const [status, hidden, note, candidates] = JSON.parse(analysed);
      check('the loop search finishes', status === 'Done.', status);
      check('the result block is shown with a note', hidden === false && note.length > 10, `${hidden} / ${note}`);
      check('at least one span is offered', candidates >= 1, String(candidates));

      await evaluate(cdp, sessionId, 'document.getElementById("ex").click()');
      const exported = await waitFor(
        cdp,
        sessionId,
        sleep,
        'document.getElementById("xst").textContent',
        (v) => v.startsWith('Export failed') || /frames,/.test(v),
        900
      );
      check('the GIF export finishes with frames', /frames,/.test(exported), exported);
    },
  });
} finally {
  server.close();
}

for (const { name, ok, detail } of checks) {
  console.log(`${ok ? 'PASS' : 'FAIL'} ${name}${ok ? '' : ' :: got ' + detail}`);
}

const totals = new Map();
for (const entry of result.scripts) {
  if (!entry.url) continue;
  let covered = 0;
  let total = 0;
  for (const fn of entry.functions) {
    for (const range of fn.ranges) {
      total += 1;
      if (range.count > 0) covered += 1;
    }
  }
  const previous = totals.get(entry.url) || { covered: 0, total: 0 };
  totals.set(entry.url, { covered: previous.covered + covered, total: previous.total + total });
}
const files = [...totals.entries()]
  .map(([url, counts]) => ({ url, ...counts }))
  .sort((a, b) => a.url.localeCompare(b.url));
const covered = files.reduce((n, f) => n + f.covered, 0);
const total = files.reduce((n, f) => n + f.total, 0);
console.log(`browser coverage (bidik): ${files.length} scripts, ranges ${covered}/${total}`);
for (const f of files) console.log(`  ${new URL(f.url).pathname} ${f.covered}/${f.total}`);
for (const error of result.consoleErrors) console.error(`page error: ${error}`);

process.exit(checks.every((c) => c.ok) ? 0 : 1);
