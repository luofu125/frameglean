'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const {
  EmergeApiClient,
  fetchSidecarJson,
  absUrl,
  absRun,
  absEvents,
  spaceWithShot,
} = require('../../src/bridge/emerge-client');

function makeClient(baseUrl = 'http://127.0.0.1:9000', responses = {}, healthyResult = true) {
  const calls = [];
  const client = new EmergeApiClient({
    request: async (pathname, opts = {}) => {
      calls.push({ pathname, ...opts });
      return typeof responses[pathname] === 'function' ? responses[pathname](opts) : (responses[pathname] || {});
    },
    getBaseUrl: () => baseUrl,
    healthy: async () => healthyResult,
  });
  return { client, calls };
}

test('绝对地址转换：只改侧车相对路径，不破坏 http(s) 或空值', () => {
  const base = 'http://127.0.0.1:9000';
  assert.equal(absUrl(base, '/api/x'), base + '/api/x');
  assert.equal(absUrl(base, 'http://cdn/x'), 'http://cdn/x');
  assert.equal(absUrl(base, ''), '');
  assert.deepEqual(absRun(base, { id: 'r', screenshot: '/api/runs/r/screenshot' }), { id: 'r', screenshot: base + '/api/runs/r/screenshot' });
  assert.deepEqual(absEvents(base, [{ url: '/a' }, { url: 'https://b' }, null]), [{ url: base + '/a' }, { url: 'https://b' }, null]);
  assert.deepEqual(spaceWithShot(base, { id: 's 1' }), { id: 's 1', shotUrl: base + '/api/spaces/s%201/screenshot' });
  assert.equal(absRun(base, null), null);
});

test('采集：路径编码、shotUrl 绝对化、动作白名单', async () => {
  const { client, calls } = makeClient('http://127.0.0.1:9000', {
    '/api/collect': { session: { id: 'c1', shotUrl: '/api/collect/c1/screenshot' } },
    '/api/collect/c%201': { session: { id: 'c 1', shotUrl: 'http://other/x' } },
    '/api/collect/c%201/refresh': { session: { id: 'c 1', shotUrl: '/' } },
  });
  const started = await client.collectStart({ url: 'https://v', title: 't', viralId: 'v1' });
  assert.equal(started.shotUrl, 'http://127.0.0.1:9000/api/collect/c1/screenshot');
  assert.deepEqual(calls[0], { pathname: '/api/collect', method: 'POST', body: { url: 'https://v', title: 't', viralId: 'v1' }, timeoutMs: 20000 });
  assert.equal((await client.collectState('c 1')).shotUrl, 'http://other/x');
  assert.equal((await client.collectAction('c 1', 'refresh')).shotUrl, 'http://127.0.0.1:9000/');
  await assert.rejects(() => client.collectAction('c1', 'drop'), /不支持的采集操作/);
});

test('AI 浏览：run 截图与事件地址绝对化，输入合并空间信息', async () => {
  const base = 'http://127.0.0.1:9000';
  const { client, calls } = makeClient(base, {
    '/api/runs/r%201': {
      run: { id: 'r 1', screenshot: '/api/runs/r%201/screenshot' },
      events: [{ seq: 1, url: '/demo/' }],
    },
    '/api/spaces': { spaces: [{ id: 's1' }] },
    '/api/spaces/s1/input': { ok: true, action: 'click', space: { id: 's1' } },
    '/api/runs': { runs: [{ id: 'a', screenshot: '/a.png' }] },
  });
  const run = await client.aiRun('r 1');
  assert.equal(run.run.screenshot, base + '/api/runs/r%201/screenshot');
  assert.equal(run.events[0].url, base + '/demo/');
  assert.equal(calls.at(-1).pathname, '/api/runs/r%201');

  const spaces = await client.aiSpaces();
  assert.equal(spaces.spaces[0].shotUrl, base + '/api/spaces/s1/screenshot');

  const input = await client.aiSpaceInput({ id: 's1', action: 'click', x: 3 });
  assert.equal(input.ok, true);
  assert.equal(input.space.shotUrl, base + '/api/spaces/s1/screenshot');
  const inputCall = calls.find((c) => c.pathname === '/api/spaces/s1/input');
  assert.deepEqual(inputCall.body, { action: 'click', x: 3 }, 'id 不进入请求体');

  const mins = await client.aiMonitor();
  assert.deepEqual(mins.runs, [{ id: 'a', screenshot: base + '/a.png' }]);
});

test('aiMonitor：侧车未启动或健康检查失败时不主动拉起、不请求 API', async () => {
  let requested = 0;
  const offline = new EmergeApiClient({
    request: async () => { requested += 1; return {}; },
    getBaseUrl: () => null,
    healthy: async () => { throw new Error('should not be called when baseUrl is empty'); },
  });
  assert.deepEqual(await offline.aiMonitor(), { running: false, runs: [], baseUrl: '' });
  const unhealthy = makeClient('http://127.0.0.1:9000', {}, false);
  assert.deepEqual(await unhealthy.client.aiMonitor(), { running: false, runs: [], baseUrl: 'http://127.0.0.1:9000' });
  assert.equal(unhealthy.calls.length, 0);
  assert.equal(requested, 0);
});

test('fetchSidecarJson：JSON 解析、HTTP 错误状态透传、空响应回退对象', async () => {
  const okFetch = async (url, opts) => ({
    ok: true,
    text: async () => (url.endsWith('/empty') ? '' : JSON.stringify({ url, method: opts.method, body: opts.body })),
  });
  assert.deepEqual(await fetchSidecarJson(okFetch, 'http://x', '/empty', {}), {});
  assert.deepEqual(await fetchSidecarJson(okFetch, 'http://x', '/a', { method: 'POST', body: { n: 1 } }), {
    url: 'http://x/a', method: 'POST', body: '{"n":1}',
  });
  const errFetch = async () => ({ ok: false, status: 409, text: async () => JSON.stringify({ error: 'busy' }) });
  await assert.rejects(
    () => fetchSidecarJson(errFetch, 'http://x', '/a', {}),
    (e) => e.status === 409 && e.message === 'busy',
  );
  const rawErr = async () => ({ ok: false, status: 502, text: async () => '<html>' });
  await assert.rejects(
    () => fetchSidecarJson(rawErr, 'http://x', '/a', {}),
    (e) => e.status === 502 && /HTTP 502/.test(e.message),
  );
});
