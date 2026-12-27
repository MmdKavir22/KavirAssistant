import { test } from 'node:test';
import assert from 'node:assert/strict';
import * as module from '../src/index.js';

const worker = module.default;
const handle = (request, env) => worker.fetch(request, env);

const env = { APP_TOKEN: 't0ken', GEMINI_API_KEY: 'SECRET-KEY' };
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
  const res = await handle(req('/v1/chat', ask, 'nope'), env);
  assert.equal(res.status, 401);
  assert.equal(calls.length, 0);
}));

test('fails closed when secrets are missing', async () => {
  const res = await handle(req('/health'), { GEMINI_API_KEY: 'k' });
  assert.equal((await res.json()).error.code, 'not_configured');
});

test('forwards the conversation, sends the key in a header, drops thoughts', () => withGemini(() => good('Hello!'), async (calls) => {
  const res = await handle(req('/v1/chat', { ...ask, system: 'be brief', model: 'gemini-3.5-flash-lite' }), env);
  assert.deepEqual(await res.json(), { reply: 'Hello!', model: 'gemini-3.5-flash-lite', finishReason: 'STOP' });
  assert.match(calls[0].url, /models\/gemini-3\.5-flash-lite:generateContent$/);
  assert.equal(calls[0].init.headers['x-goog-api-key'], 'SECRET-KEY');
  assert.ok(!calls[0].url.includes('SECRET-KEY'));
  assert.equal(JSON.parse(calls[0].init.body).systemInstruction.parts[0].text, 'be brief');
}));

test('retries 503 and then succeeds', () => withGemini((n) => (n < 3 ? new Response('{}', { status: 503 }) : good('ok')), async (calls) => {
  const res = await handle(req('/v1/chat', ask), env);
  assert.equal(res.status, 200);
  assert.equal(calls.length, 3);
}));

test('does not retry quota errors', () => withGemini(() => new Response('{}', { status: 429 }), async (calls) => {
  const res = await handle(req('/v1/chat', ask), env);
  assert.equal(res.status, 429);
  assert.equal(calls.length, 1);
}));

test('reports the location refusal and never echoes the key', () => withGemini(
  () => new Response(JSON.stringify({ error: { message: 'User location is not supported for the API use. SECRET-KEY' } }), { status: 400 }),
  async () => {
    const text = await (await handle(req('/v1/chat', ask), env)).text();
    assert.match(text, /location_unsupported/);
    assert.ok(!text.includes('SECRET-KEY'));
  }));

test('rejects bad input and odd model names', () => withGemini(() => good('x'), async (calls) => {
  for (const body of ['not json', {}, { messages: [] }, { messages: [{ role: 'model', text: 'a' }] }, { ...ask, model: '../x' }]) {
    assert.equal((await handle(req('/v1/chat', body), env)).status, 400);
  }
  assert.equal((await handle(req('/v1/chat', 'x'.repeat(200_001)), env)).status, 413);
  assert.equal(calls.length, 0);
}));

test('health: shallow is local, deep asks Google about the model', () => withGemini(() => new Response('{}'), async (calls) => {
  assert.equal((await handle(req('/health'), env)).status, 200);
  assert.equal(calls.length, 0);
  assert.equal((await handle(req('/health?deep=1'), env)).status, 200);
  assert.match(calls[0].url, /models\/gemini-3\.8-flash$/);
}));

test('merges neighbouring turns from the same side', () => withGemini(() => good('ok'), async (calls) => {
  const messages = [{ role: 'model', text: 'a' }, { role: 'user', text: 'b' }, { role: 'user', text: 'c' }];
  await handle(req('/v1/chat', { messages }), env);
  const contents = JSON.parse(calls[0].init.body).contents;
  assert.equal(contents.length, 1);
  assert.equal(contents[0].parts.length, 2);
}));

test('transcribe sends the audio and returns the words', () => withGemini(() => good('سلام'), async (calls) => {
  const res = await handle(req('/v1/transcribe', { audio: 'UklGRg==', lang: 'fa' }), env);
  assert.deepEqual(await res.json(), { text: 'سلام' });
  assert.equal(JSON.parse(calls[0].init.body).contents[0].parts[1].inlineData.mimeType, 'audio/wav');
  assert.equal((await handle(req('/v1/transcribe', { audio: 'not base64!' }), env)).status, 400);
}));

test('speak returns the audio', () => withGemini(
  () => new Response(JSON.stringify({ candidates: [{ content: { parts: [{ inlineData: { mimeType: 'audio/wav', data: 'UklGRg==' } }] } }] })),
  async (calls) => {
    const res = await handle(req('/v1/speak', { text: 'hi' }), env);
    assert.deepEqual(await res.json(), { audio: 'UklGRg==', mime: 'audio/wav' });
    assert.deepEqual(JSON.parse(calls[0].init.body).generationConfig.responseModalities, ['AUDIO']);
    assert.equal((await handle(req('/v1/speak', { text: '' }), env)).status, 400);
  }));

// Cloudflare rejects a Worker whose main module exports anything that is not a handler.
test('the module exports only the handler', () => {
  assert.deepEqual(Object.keys(module), ['default']);
});
