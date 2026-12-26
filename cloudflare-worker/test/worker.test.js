import { test } from 'node:test';
import assert from 'node:assert/strict';
import { handle, toContents } from '../src/index.js';

const env = { APP_TOKEN: 't0ken', GEMINI_API_KEY: 'SECRET-KEY' };
const noWait = async () => {};
const req = (path, body, token = 't0ken') => new Request('https://w.example' + path, {
  method: body === undefined ? 'GET' : 'POST',
  headers: { authorization: `Bearer ${token}` },
  body: body === undefined ? undefined : typeof body === 'string' ? body : JSON.stringify(body),
});
const ask = { messages: [{ role: 'user', text: 'hi' }] };
const good = (text) => new Response(JSON.stringify({ candidates: [{ content: { parts: [{ text: 'hmm', thought: true }, { text }] }, finishReason: 'STOP' }] }));

async function withGemini(fake, run) {
  const real = globalThis.fetch;
  const calls = [];
  globalThis.fetch = async (url, init) => { calls.push({ url: String(url), init }); return fake(calls.length, init); };
  try { await run(calls); } finally { globalThis.fetch = real; }
}

test('refuses a wrong token without calling Gemini', () => withGemini(() => good('x'), async (calls) => {
  const res = await handle(req('/v1/chat', ask, 'nope'), env, noWait);
  assert.equal(res.status, 401);
  assert.equal(calls.length, 0);
}));

test('fails closed when secrets are missing', async () => {
  const res = await handle(req('/health'), { GEMINI_API_KEY: 'k' }, noWait);
  assert.equal((await res.json()).error.code, 'not_configured');
});

test('forwards the conversation, sends the key in a header, drops thoughts', () => withGemini(() => good('Hello!'), async (calls) => {
  const res = await handle(req('/v1/chat', { ...ask, system: 'be brief', model: 'gemini-3.5-flash-lite' }), env, noWait);
  assert.deepEqual(await res.json(), { reply: 'Hello!', model: 'gemini-3.5-flash-lite', finishReason: 'STOP' });
  assert.match(calls[0].url, /models\/gemini-3\.5-flash-lite:generateContent$/);
  assert.equal(calls[0].init.headers['x-goog-api-key'], 'SECRET-KEY');
  assert.ok(!calls[0].url.includes('SECRET-KEY'));
  assert.equal(JSON.parse(calls[0].init.body).systemInstruction.parts[0].text, 'be brief');
}));

test('retries 503 and then succeeds', () => withGemini((n) => (n < 3 ? new Response('{}', { status: 503 }) : good('ok')), async (calls) => {
  const res = await handle(req('/v1/chat', ask), env, noWait);
  assert.equal(res.status, 200);
  assert.equal(calls.length, 3);
}));

test('does not retry quota errors', () => withGemini(() => new Response('{}', { status: 429 }), async (calls) => {
  const res = await handle(req('/v1/chat', ask), env, noWait);
  assert.equal(res.status, 429);
  assert.equal(calls.length, 1);
}));

test('reports the location refusal and never echoes the key', () => withGemini(
  () => new Response(JSON.stringify({ error: { message: 'User location is not supported for the API use. SECRET-KEY' } }), { status: 400 }),
  async () => {
    const text = await (await handle(req('/v1/chat', ask), env, noWait)).text();
    assert.match(text, /location_unsupported/);
    assert.ok(!text.includes('SECRET-KEY'));
  }));

test('rejects bad input and odd model names', () => withGemini(() => good('x'), async (calls) => {
  for (const body of ['not json', {}, { messages: [] }, { messages: [{ role: 'model', text: 'a' }] }, { ...ask, model: '../x' }]) {
    assert.equal((await handle(req('/v1/chat', body), env, noWait)).status, 400);
  }
  assert.equal((await handle(req('/v1/chat', 'x'.repeat(200_001)), env, noWait)).status, 413);
  assert.equal(calls.length, 0);
}));

test('health: shallow is local, deep asks Google about the model', () => withGemini(() => new Response('{}'), async (calls) => {
  assert.equal((await handle(req('/health'), env, noWait)).status, 200);
  assert.equal(calls.length, 0);
  assert.equal((await handle(req('/health?deep=1'), env, noWait)).status, 200);
  assert.match(calls[0].url, /models\/gemini-3\.8-flash$/);
}));

test('merges neighbouring turns from the same side', () => {
  const c = toContents([{ role: 'model', text: 'a' }, { role: 'user', text: 'b' }, { role: 'user', text: 'c' }]);
  assert.equal(c.length, 1);
  assert.equal(c[0].parts.length, 2);
});
