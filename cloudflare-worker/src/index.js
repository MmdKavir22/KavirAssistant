/**
 * Kavir gateway: the Android app talks to this Worker, the Worker talks to Gemini.
 *
 * Secrets (never in the app or in this file):
 *   GEMINI_API_KEY  your Gemini key
 *   APP_TOKEN       a long random password of your choice; the app sends it with every request
 * Optional variables: GEMINI_MODEL (default model), ALLOWED_MODELS (comma separated),
 * TRANSCRIBE_MODEL (speech to text), TTS_MODEL and TTS_VOICE (text to speech).
 *
 * Nothing about the conversation is logged or stored here.
 */
const GEMINI = 'https://generativelanguage.googleapis.com/v1beta';
const DEFAULT_MODEL = 'gemini-3.8-flash';
const MAX_BODY_BYTES = 200_000;
const MAX_MESSAGES = 60;
const ATTEMPT_TIMEOUT_MS = 25_000;
const TOTAL_BUDGET_MS = 32_000;
const RETRY_STATUS = new Set([500, 502, 503, 504]);
const MODEL_NAME = /^gemini-[a-z0-9][a-z0-9.\-]{0,60}$/;

const reply = (body, status = 200) =>
  new Response(JSON.stringify(body), {
    status,
    headers: { 'content-type': 'application/json; charset=utf-8', 'cache-control': 'no-store' },
  });

const fail = (status, code, message, retryable = false) =>
  reply({ error: { code, message, retryable } }, status);

/** Compares digests so the time taken does not reveal how much of the token was right. */
async function sameSecret(a, b) {
  const enc = new TextEncoder();
  const [x, y] = await Promise.all([a, b].map((s) => crypto.subtle.digest('SHA-256', enc.encode(s))));
  const p = new Uint8Array(x);
  const q = new Uint8Array(y);
  let diff = 0;
  for (let i = 0; i < p.length; i++) diff |= p[i] ^ q[i];
  return diff === 0;
}

function pickModel(requested, env) {
  const model = String(requested || env.GEMINI_MODEL || DEFAULT_MODEL).trim().replace(/^models\//, '');
  if (!MODEL_NAME.test(model)) return null;
  const allowed = String(env.ALLOWED_MODELS || '').split(',').map((s) => s.trim()).filter(Boolean);
  if (allowed.length && !allowed.includes(model)) return null;
  return model;
}

/** Turns a Google error into one the app can act on. Google's text is shortened and never contains the key. */
function upstreamError(status, body, key) {
  let message = '';
  try { message = JSON.parse(body)?.error?.message || ''; } catch { /* not JSON */ }
  message = message.split(key).join('***').slice(0, 300);
  if (/location is not supported/i.test(message)) {
    return fail(502, 'location_unsupported',
      'Google refused this request because of the location it came from. ' + message);
  }
  if (status === 429) return fail(429, 'quota', 'Gemini quota or rate limit reached. ' + message, true);
  if (status === 401 || status === 403 || /api key/i.test(message)) {
    return fail(502, 'bad_api_key', 'Gemini rejected the API key in the Worker. ' + message);
  }
  if (status === 404) return fail(502, 'bad_model', 'Gemini does not know this model. ' + message);
  if (status >= 500) return fail(502, 'upstream_unavailable', 'Gemini is temporarily unavailable.', true);
  return fail(502, 'upstream_rejected', message || `Gemini answered ${status}.`);
}

/** Fetch with a per-attempt timeout; retries network errors and 5xx inside a fixed time budget. */
async function callGemini(url, init, key, wait) {
  const started = Date.now();
  let last = fail(504, 'timeout', 'Gemini did not answer in time.', true);
  for (let attempt = 0; attempt < 3; attempt++) {
    const left = TOTAL_BUDGET_MS - (Date.now() - started);
    if (left < 2000) break;
    const ctl = new AbortController();
    const timer = setTimeout(() => ctl.abort(), Math.min(left, ATTEMPT_TIMEOUT_MS));
    try {
      const res = await fetch(url, { ...init, signal: ctl.signal, headers: { ...init.headers, 'x-goog-api-key': key } });
      const text = await res.text();
      if (res.ok) return { ok: true, text };
      last = upstreamError(res.status, text, key);
      if (!RETRY_STATUS.has(res.status)) break;
    } catch (e) {
      // A timed-out generation is not repeated: it may still be billed and would only be slow again.
      if (ctl.signal.aborted) break;
      last = fail(502, 'upstream_unreachable', 'The Worker could not reach Gemini.', true);
    } finally {
      clearTimeout(timer);
    }
    if (attempt < 2) await wait(500 * (attempt + 1));
  }
  return { ok: false, response: last };
}

/** Gemini wants alternating user/model turns that start with the user. */
function toContents(messages) {
  const out = [];
  for (const m of messages) {
    const role = m.role === 'model' ? 'model' : 'user';
    if (!out.length && role === 'model') continue;
    const prev = out[out.length - 1];
    if (prev && prev.role === role) prev.parts.push({ text: m.text });
    else out.push({ role, parts: [{ text: m.text }] });
  }
  return out;
}

async function jsonBody(request, limit) {
  if (Number(request.headers.get('content-length') || 0) > limit) return { error: fail(413, 'too_large', 'Request is too large.') };
  const raw = await request.text();
  if (new TextEncoder().encode(raw).length > limit) return { error: fail(413, 'too_large', 'Request is too large.') };
  try { return { body: JSON.parse(raw) || {} }; } catch { return { error: fail(400, 'bad_request', 'Body must be JSON.') }; }
}

/** One generateContent call; gives back the answer's parts, or a ready error response. */
async function generate(model, payload, env, wait) {
  const result = await callGemini(
    `${GEMINI}/models/${model}:generateContent`,
    { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify(payload) },
    env.GEMINI_API_KEY, wait,
  );
  if (!result.ok) return { error: result.response };
  try {
    return { parts: JSON.parse(result.text)?.candidates?.[0]?.content?.parts || [] };
  } catch {
    return { error: fail(502, 'bad_upstream', 'Gemini sent an unreadable answer.', true) };
  }
}

/** Speech to text: up to about 25 seconds of 16 kHz WAV. */
async function transcribe(request, env, wait) {
  const { body, error } = await jsonBody(request, 1_400_000);
  if (error) return error;
  if (typeof body.audio !== 'string' || !/^[A-Za-z0-9+/]+=*$/.test(body.audio)) {
    return fail(400, 'bad_request', '"audio" must be a base64 WAV file.');
  }
  const language = body.lang === 'fa' ? 'Persian' : 'English';
  const prompt = `Write down exactly what is said in this recording. It is mostly ${language}, a short command or ` +
    'question to a phone assistant in Iran, so it may contain Iranian place names and personal names. ' +
    'Output only the spoken words, with no quotes or comments. If there is no clear speech, output nothing.';
  const out = await generate(env.TRANSCRIBE_MODEL || 'gemini-3.5-flash-lite', {
    contents: [{ role: 'user', parts: [{ text: prompt }, { inlineData: { mimeType: 'audio/wav', data: body.audio } }] }],
  }, env, wait);
  if (out.error) return out.error;
  const text = out.parts.filter((p) => !p.thought && p.text).map((p) => p.text).join('').trim();
  return text ? reply({ text }) : fail(422, 'empty_answer', 'No speech was recognised.');
}

/** Text to speech. */
async function speak(request, env, wait) {
  const { body, error } = await jsonBody(request, 20_000);
  if (error) return error;
  const text = typeof body.text === 'string' ? body.text.trim() : '';
  if (!text || text.length > 2000) return fail(400, 'bad_request', '"text" must be 1-2000 characters.');
  const out = await generate(env.TTS_MODEL || 'gemini-3.8-flash-lite-tts', {
    contents: [{ role: 'user', parts: [{ text }] }],
    generationConfig: {
      responseModalities: ['AUDIO'],
      speechConfig: { voiceConfig: { prebuiltVoiceConfig: { voiceName: env.TTS_VOICE || 'Kore' } } },
    },
  }, env, wait);
  if (out.error) return out.error;
  const audio = out.parts.find((p) => p.inlineData?.data)?.inlineData;
  return audio ? reply({ audio: audio.data, mime: audio.mimeType || '' }) : fail(422, 'empty_answer', 'Gemini sent no audio.');
}

async function chat(request, env, wait) {
  const length = Number(request.headers.get('content-length') || 0);
  if (length > MAX_BODY_BYTES) return fail(413, 'too_large', 'Request is too large.');
  const raw = await request.text();
  if (new TextEncoder().encode(raw).length > MAX_BODY_BYTES) return fail(413, 'too_large', 'Request is too large.');

  let body;
  try { body = JSON.parse(raw); } catch { return fail(400, 'bad_request', 'Body must be JSON.'); }
  const messages = body?.messages;
  const valid = Array.isArray(messages) && messages.length > 0 && messages.length <= MAX_MESSAGES &&
    messages.every((m) => m && (m.role === 'user' || m.role === 'model') && typeof m.text === 'string' && m.text.trim());
  if (!valid || messages[messages.length - 1].role !== 'user') {
    return fail(400, 'bad_request', `"messages" must hold 1-${MAX_MESSAGES} {role, text} items ending with a user turn.`);
  }
  const model = pickModel(body.model, env);
  if (!model) return fail(400, 'bad_model', 'This model name is not allowed.');

  const payload = { contents: toContents(messages), generationConfig: { maxOutputTokens: 8192 } };
  if (typeof body.system === 'string' && body.system.trim()) {
    payload.systemInstruction = { parts: [{ text: body.system }] };
  }

  const result = await callGemini(
    `${GEMINI}/models/${model}:generateContent`,
    { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify(payload) },
    env.GEMINI_API_KEY, wait,
  );
  if (!result.ok) return result.response;

  let data;
  try { data = JSON.parse(result.text); } catch { return fail(502, 'bad_upstream', 'Gemini sent an unreadable answer.', true); }
  const candidate = data?.candidates?.[0];
  const text = (candidate?.content?.parts || []).filter((p) => !p.thought && p.text).map((p) => p.text).join('').trim();
  if (!text) {
    const why = data?.promptFeedback?.blockReason || candidate?.finishReason || 'no text';
    return fail(422, 'empty_answer', `Gemini gave no answer (${why}).`);
  }
  return reply({ reply: text, model, finishReason: candidate.finishReason || '' });
}

/** /health checks the token and setup; /health?deep=1 also asks Google about the model (no tokens used). */
async function health(url, request, env, wait) {
  const model = pickModel(url.searchParams.get('model'), env);
  if (!model) return fail(400, 'bad_model', 'This model name is not allowed.');
  if (url.searchParams.get('deep') === '1') {
    const result = await callGemini(`${GEMINI}/models/${model}`, { method: 'GET', headers: {} }, env.GEMINI_API_KEY, wait);
    if (!result.ok) return result.response;
  }
  return reply({ ok: true, model, colo: request.cf?.colo || '' });
}

async function handle(request, env, wait = (ms) => new Promise((r) => setTimeout(r, ms))) {
  const url = new URL(request.url);
  if (!env.APP_TOKEN || !env.GEMINI_API_KEY) {
    return fail(500, 'not_configured', 'Add the GEMINI_API_KEY and APP_TOKEN secrets to the Worker.');
  }
  const auth = request.headers.get('authorization') || '';
  if (!(await sameSecret(auth, `Bearer ${env.APP_TOKEN}`))) {
    return fail(401, 'unauthorized', 'The app token does not match the Worker.');
  }
  if (url.pathname === '/health' && request.method === 'GET') return health(url, request, env, wait);
  if (url.pathname === '/v1/chat' && request.method === 'POST') return chat(request, env, wait);
  if (url.pathname === '/v1/transcribe' && request.method === 'POST') return transcribe(request, env, wait);
  if (url.pathname === '/v1/speak' && request.method === 'POST') return speak(request, env, wait);
  return fail(404, 'not_found', 'Unknown path.');
}

export default {
  async fetch(request, env) {
    try {
      return await handle(request, env);
    } catch {
      return fail(500, 'worker_error', 'The Worker failed.', true);
    }
  },
};
