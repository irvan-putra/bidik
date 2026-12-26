// Collects V8 coverage from a real headless Chrome over CDP, with no
// dependency beyond the browser itself: Node's global WebSocket speaks the
// DevTools protocol, and Chrome's DevToolsActivePort file says where to talk.
//
// Needs Node 22 or newer: the client is Node's global WebSocket, so there is
// no puppeteer or playwright dependency to install or keep current.
//
// Usage as a library:
//   const { collect } = require('./v8-coverage.cjs');
//   const result = await collect({ url, setup, beforeNavigate, workerCoverage });
// result is the raw Profiler.takePreciseCoverage answer, filtered to scripts
// served from the page's own origin, plus the page's console errors.
//
// beforeNavigate runs after the page session is set up and before the URL is
// loaded, which is where a script has to be injected for the page's own scripts
// to see it (Page.addScriptToEvaluateOnNewDocument).
//
// workerCoverage attaches to service workers as they start, because a worker
// does its install and activate work before any later attach can see it.
'use strict';

const { spawn } = require('node:child_process');
const { mkdtempSync, readFileSync, existsSync, rmSync } = require('node:fs');
const { tmpdir } = require('node:os');
const { join } = require('node:path');

const CHROME =
  process.env.CHROME_PATH ||
  ['/usr/bin/google-chrome', '/usr/bin/chromium', '/usr/bin/chromium-browser'].find((p) =>
    existsSync(p)
  );

function sleep(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

async function waitForPort(userDataDir, timeoutMs = 20000) {
  const file = join(userDataDir, 'DevToolsActivePort');
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    if (existsSync(file)) {
      const [port, path] = readFileSync(file, 'utf8').split('\n');
      if (port && path) return { port: Number(port), path: path.trim() };
    }
    await sleep(50);
  }
  throw new Error('chrome did not write DevToolsActivePort');
}

// A tiny CDP client: send(method, params, sessionId) resolves with the result.
function connect(wsUrl) {
  const ws = new WebSocket(wsUrl);
  let nextId = 1;
  const pending = new Map();
  const events = [];
  const listeners = [];
  ws.addEventListener('message', (msg) => {
    const data = JSON.parse(msg.data);
    if (data.id && pending.has(data.id)) {
      const { resolve, reject } = pending.get(data.id);
      pending.delete(data.id);
      if (data.error) reject(new Error(`${data.error.message} (${data.error.code})`));
      else resolve(data.result);
      return;
    }
    if (data.method) {
      events.push(data);
      for (const listener of listeners) {
        if (listener.method === data.method) listener.handler(data.params);
      }
    }
  });
  const opened = new Promise((resolve, reject) => {
    ws.addEventListener('open', resolve);
    ws.addEventListener('error', () => reject(new Error('cdp socket error')));
  });
  return {
    ws,
    opened,
    events,
    send(method, params = {}, sessionId) {
      const id = nextId++;
      const payload = { id, method, params };
      if (sessionId) payload.sessionId = sessionId;
      return new Promise((resolve, reject) => {
        pending.set(id, { resolve, reject });
        ws.send(JSON.stringify(payload));
      });
    },
    on(method, handler) {
      listeners.push({ method, handler });
    },
    async waitFor(method, timeoutMs = 20000) {
      const deadline = Date.now() + timeoutMs;
      while (Date.now() < deadline) {
        const seen = events.find((e) => e.method === method);
        if (seen) return seen;
        await sleep(25);
      }
      throw new Error(`timed out waiting for ${method}`);
    },
  };
}

async function collect({
  url,
  setup,
  beforeNavigate,
  workerCoverage = false,
  settleMs = 1500,
  origin,
  chromeArgs = [],
}) {
  if (!CHROME) throw new Error('no chrome binary found; set CHROME_PATH');
  const userDataDir = mkdtempSync(join(tmpdir(), 'v8cov-'));
  const chrome = spawn(
    CHROME,
    [
      '--headless=new',
      '--remote-debugging-port=0',
      `--user-data-dir=${userDataDir}`,
      '--no-first-run',
      '--no-default-browser-check',
      '--disable-gpu',
      '--disable-dev-shm-usage',
      '--window-size=1280,900',
      ...chromeArgs,
      'about:blank',
    ],
    { stdio: ['ignore', 'ignore', 'pipe'] }
  );
  let stderr = '';
  chrome.stderr.on('data', (d) => {
    stderr += d.toString();
  });

  let cdp;
  try {
    const { port, path } = await waitForPort(userDataDir);
    cdp = connect(`ws://127.0.0.1:${port}${path}`);
    await cdp.opened;

    const { targetId } = await cdp.send('Target.createTarget', { url: 'about:blank' });
    const { sessionId } = await cdp.send('Target.attachToTarget', { targetId, flatten: true });

    const consoleErrors = [];
    const workerSessions = [];
    const workerErrors = [];
    cdp.on('Runtime.exceptionThrown', (params) => {
      if (params.sessionId && params.sessionId !== sessionId) return;
      consoleErrors.push(
        params.exceptionDetails?.exception?.description || params.exceptionDetails?.text
      );
    });

    await cdp.send('Runtime.enable', {}, sessionId);
    await cdp.send('Page.enable', {}, sessionId);
    await cdp.send('Profiler.enable', {}, sessionId);
    await cdp.send('Profiler.startPreciseCoverage', { callCount: true, detailed: true }, sessionId);

    // A service worker does its install and activate work before any later
    // attach can see it, so attach as it starts: the browser pauses each new
    // worker, coverage is switched on, and only then is it resumed.
    if (workerCoverage) {
      cdp.on('Target.attachedToTarget', async (params) => {
        if (params.targetInfo.type !== 'service_worker') return;
        try {
          await cdp.send('Profiler.enable', {}, params.sessionId);
          await cdp.send(
            'Profiler.startPreciseCoverage',
            { callCount: true, detailed: true },
            params.sessionId
          );
          workerSessions.push(params.sessionId);
        } catch (err) {
          workerErrors.push(`${params.targetInfo.url}: ${err.message}`);
        } finally {
          await cdp
            .send('Runtime.runIfWaitingForDebugger', {}, params.sessionId)
            .catch(() => {});
        }
      });
      await cdp.send('Target.setAutoAttach', {
        autoAttach: true,
        waitForDebuggerOnStart: true,
        flatten: true,
      });
    }

    if (beforeNavigate) await beforeNavigate({ cdp, sessionId, sleep });

    await cdp.send('Page.navigate', { url }, sessionId);
    await cdp.waitFor('Page.loadEventFired');
    await sleep(settleMs);
    if (setup) await setup({ cdp, sessionId, sleep });

    const coverage = await cdp.send('Profiler.takePreciseCoverage', {}, sessionId);
    await cdp.send('Profiler.stopPreciseCoverage', {}, sessionId);

    // Workers attached before they ran, so their coverage is complete: take it
    // from the sessions started above.
    for (const workerSession of workerSessions) {
      try {
        const workerCoverageResult = await cdp.send(
          'Profiler.takePreciseCoverage',
          {},
          workerSession
        );
        coverage.result.push(...workerCoverageResult.result);
        await cdp.send('Profiler.stopPreciseCoverage', {}, workerSession);
      } catch (err) {
        workerErrors.push(err.message);
      }
    }

    const want = origin ? new URL(origin).origin : new URL(url).origin;
    const scripts = coverage.result.filter((entry) => {
      if (!entry.url) return false;
      try {
        return new URL(entry.url).origin === want;
      } catch {
        return false;
      }
    });

    return { scripts, consoleErrors, workerErrors, chromeStderr: stderr };
  } finally {
    try {
      if (cdp) {
        await cdp.send('Browser.close').catch(() => {});
        cdp.ws.close();
      }
    } catch {
      /* closing best effort */
    }
    chrome.kill('SIGKILL');
    // Chrome is still writing its profile while it dies; a failed cleanup must
    // not turn a good collection into an error.
    try {
      rmSync(userDataDir, { recursive: true, force: true, maxRetries: 5, retryDelay: 100 });
    } catch {
      /* a leftover profile directory is not a result */
    }
  }
}

module.exports = { collect };
