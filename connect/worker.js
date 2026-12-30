/**
 * QuantiClip's sign-in helper for Box and ShareFile, at connect.quantisuite.com.
 *
 * Both services hand out access only to someone who knows the app's client secret, and a secret inside an app anyone can
 * download isn't one. So the secret lives here. The person signs in on Box's or ShareFile's own page in a browser, and the
 * result waits here until the device that asked picks it up.
 *
 *  1. The device makes up a random secret and shows an address ending in its SHA-256, as a square code on a TV.
 *  2. The browser opens it, the person checks that the number matches the one on the device, and signs in.
 *  3. The device asks POST /wait with the secret itself, which nobody who only saw the address has.
 *  4. From then on the device talks to Box or ShareFile directly. It comes back only to renew or end its access.
 *
 * Recordings never pass through here. A sign-in is kept for ten minutes at most, one minute once picked up. Nothing is logged.
 */
import { DurableObject } from 'cloudflare:workers';

const MINUTE = 60_000;
const NAMES = { box: 'Box', sharefile: 'ShareFile' };
/** Where ShareFile runs its accounts. The secret is sent there, so nothing else may be added without care. */
const SHAREFILE = ['sharefile.com', 'sharefile.eu', 'sf-api.com', 'sf-api.eu', 'securevdr.com'];

/** Holds one sign-in until its device picks it up. */
export class Handoff extends DurableObject {
  async put(result) {
    if (await this.ctx.storage.get('result')) return false;
    await this.ctx.storage.put('result', result);
    await this.ctx.storage.setAlarm(Date.now() + 10 * MINUTE);
    return true;
  }
  /** It stays for one more minute, in case the answer gets lost on the way to the device. */
  async take() {
    const result = await this.ctx.storage.get('result');
    if (result && !(await this.ctx.storage.get('taken'))) {
      await this.ctx.storage.put('taken', true);
      await this.ctx.storage.setAlarm(Date.now() + MINUTE);
    }
    return result ?? null;
  }
  async alarm() { await this.ctx.storage.deleteAll(); }
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    const [, a, b, ...more] = url.pathname.split('/');
    try {
      if (more.length) return page('Page not found', '', 404);
      // Far above what a whole office behind one address needs; it only stops someone hammering the service.
      if (env.LIMIT && !(await env.LIMIT.limit({ key: request.headers.get('cf-connecting-ip') ?? '' })).success) {
        return request.method === 'POST' && !ID.test(b ?? '') ? json({ error: 'busy' }, 429) : page('Too many tries', 'Wait a minute, then try again.', 429);
      }
      if (a === 'back' && NAMES[b] && request.method === 'GET') return await back(b, request, url, env);
      if (NAMES[a] && ID.test(b ?? '')) return await start(a, b, request, url, env);
      if (request.method === 'POST') {
        if (a === 'wait' && b === undefined) return await wait(request, env);
        if (NAMES[a] && b === 'refresh') return await refresh(a, request, env);
        if (a === 'box' && b === 'revoke') return await revoke(request, env);
      }
      return page('Page not found', '', 404);
    } catch (e) {
      if (e instanceof Bad) return json({ error: e.message }, e.status);
      return page('Something went wrong', 'Please start again from QuantiClip.', 502);
    }
  },
};

class Bad extends Error { constructor(status, message) { super(message); this.status = status; } }
const ID = /^[A-Za-z0-9_-]{43}$/;

// ---- In the browser ----

async function start(service, id, request, url, env) {
  const name = NAMES[service]; const keys = secrets(service, env);
  if (!keys) return page(`${name} isn't ready yet`, `QuantiClip can't connect to ${name} yet.`, 503);
  if (request.method === 'GET') {
    return page(`Connect ${name}`, `QuantiClip will save recordings to your ${name}.`, 200,
      `<div class="n">${number(id)}</div><p>Continue only if QuantiClip shows this same number on your TV or device.</p>
       <form method="post"><button>Continue to ${name}</button></form>`);
  }
  // Only this page's own button may start a sign-in, so a link from elsewhere can't skip the number.
  if (request.method !== 'POST' || request.headers.get('origin') !== url.origin) return page('Please start again', 'Scan or open the code in QuantiClip once more.', 403);
  const nonce = url64(crypto.getRandomValues(new Uint8Array(24)));
  const to = new URL(service === 'box' ? 'https://account.box.com/api/oauth2/authorize' : 'https://secure.sharefile.com/oauth/authorize');
  to.search = new URLSearchParams({ response_type: 'code', client_id: keys.id, redirect_uri: `${url.origin}/back/${service}`, state: `${id}.${nonce}` });
  return new Response(null, { status: 303, headers: { ...SAFE, location: to.href, 'set-cookie': cookie(`${id}.${nonce}`, 600) } });
}

/** Where Box and ShareFile send the browser afterwards. Box's code lasts only 30 seconds, so it is swapped right here. */
async function back(service, request, url, env) {
  const name = NAMES[service]; const q = url.searchParams; const keys = secrets(service, env);
  const again = (words) => page('Not connected', words, 400, '', { 'set-cookie': cookie('', 0) });
  const state = q.get('state') ?? '';
  const mine = (request.headers.get('cookie') ?? '').split(/;\s*/).includes(`${COOKIE}=${state}`);
  const id = state.split('.')[0];
  if (!keys || !mine || !ID.test(id)) return again('This sign-in was started somewhere else or ran out. Start again from QuantiClip.');
  if (!q.get('code')) return again(`${name} didn't give QuantiClip access. You can start again from QuantiClip.`);
  const fields = { grant_type: 'authorization_code', code: q.get('code') };
  let host;
  if (service === 'sharefile') {
    if (!(await signed(url, keys.secret))) return again('ShareFile\'s answer couldn\'t be checked. Start again from QuantiClip.');
    host = shareFileHost(`${q.get('subdomain')}.${q.get('apicp')}`);
    if (!host) return again('QuantiClip doesn\'t know this kind of ShareFile account.');
  }
  const r = await token(service, host, keys, fields);
  if (!r.ok) return again(`${name} didn't accept the sign-in. Start again from QuantiClip.`);
  const kept = await handoff(env, id).put({ service, ...r.token, ...(host && { host }) });
  if (!kept) return again('This code was already used. Start again from QuantiClip for a new one.');
  return page(`${name} is connected`, 'QuantiClip finishes by itself. You can close this page.', 200, '', { 'set-cookie': cookie('', 0) });
}

/** ShareFile signs its answer with the client secret, which proves the account's address in it is genuine. */
async function signed(url, secret) {
  const given = /[?&]h=([^&]*)/.exec(url.search)?.[1];
  if (!given) return false;
  let sent;
  try { sent = Uint8Array.from(atob(decodeURIComponent(given)), (c) => c.charCodeAt(0)); } catch { return false; }
  const rest = url.search.slice(1).split('&').filter((p) => !p.startsWith('h=')).join('&');
  const key = await crypto.subtle.importKey('raw', utf8(secret), { name: 'HMAC', hash: 'SHA-256' }, false, ['verify']);
  return crypto.subtle.verify('HMAC', key, sent, utf8(`${url.pathname}?${rest}`));
}

// ---- For the app ----

async function wait(request, env) {
  const { secret } = await body(request);
  if (!ID.test(secret ?? '')) throw new Bad(400, 'secret');
  const id = url64(new Uint8Array(await crypto.subtle.digest('SHA-256', utf8(secret))));
  const result = await handoff(env, id).take();
  return result ? json(result) : json({ waiting: true }, 202);
}

/** 401 means the access is over. Any other failure is ours or temporary, and the app keeps its sign-in. */
async function refresh(service, request, env) {
  const given = await body(request); const keys = secrets(service, env);
  if (!keys) throw new Bad(503, 'not set up');
  if (typeof given.refresh_token !== 'string') throw new Bad(400, 'refresh_token');
  const host = service === 'sharefile' ? shareFileHost(given.host) : undefined;
  if (service === 'sharefile' && !host) throw new Bad(400, 'host');
  const r = await token(service, host, keys, { grant_type: 'refresh_token', refresh_token: given.refresh_token });
  if (r.ok) return json(r.token);
  throw r.over ? new Bad(401, 'signed out') : new Bad(502, 'try later');
}

async function revoke(request, env) {
  const given = await body(request); const keys = secrets('box', env);
  if (!keys) throw new Bad(503, 'not set up');
  if (typeof given.token !== 'string') throw new Bad(400, 'token');
  const r = await form('https://api.box.com/oauth2/revoke', { client_id: keys.id, client_secret: keys.secret, token: given.token });
  return json({ done: r.ok }, r.ok ? 200 : 502);
}

// ---- Box and ShareFile ----

async function token(service, host, keys, fields) {
  const r = await form(service === 'box' ? 'https://api.box.com/oauth2/token' : `https://${host}/oauth/token`, { ...fields, client_id: keys.id, client_secret: keys.secret });
  const text = await r.text(); let j = null;
  try { j = JSON.parse(text); } catch { /* an error page */ }
  if (r.ok && j?.access_token && (j.refresh_token || fields.refresh_token)) {
    return { ok: true, token: { access_token: j.access_token, refresh_token: j.refresh_token ?? fields.refresh_token, expires_in: Number(j.expires_in) || 3600 } };
  }
  // A wrong client secret is our mistake: it mustn't sign everyone out.
  return { ok: false, over: (r.status === 400 || r.status === 401) && !/invalid_client|unauthorized_client/.test(text) };
}

const form = (url, fields) => fetch(url, { method: 'POST', body: new URLSearchParams(fields), redirect: 'manual', signal: AbortSignal.timeout(20_000) });

function shareFileHost(host) {
  const m = /^([a-z0-9][a-z0-9-]{0,62})\.([a-z-]+\.[a-z]+)$/.exec(String(host).toLowerCase());
  return m && SHAREFILE.includes(m[2]) ? m[0] : null;
}

function secrets(service, env) {
  const [id, secret] = service === 'box' ? [env.BOX_CLIENT_ID, env.BOX_CLIENT_SECRET] : [env.SHAREFILE_CLIENT_ID, env.SHAREFILE_CLIENT_SECRET];
  return id && secret ? { id, secret } : null;
}

// ---- Small things ----

const COOKIE = '__Host-quanticlip';
const cookie = (value, seconds) => `${COOKIE}=${value}; Path=/; Max-Age=${seconds}; Secure; HttpOnly; SameSite=Lax`;
const handoff = (env, id) => env.HANDOFF.get(env.HANDOFF.idFromName(id));
const utf8 = (s) => new TextEncoder().encode(s);
const url64 = (b) => btoa(String.fromCharCode(...b)).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');

/** Six digits made from the address, which the app works out the same way. */
function number(id) {
  const b = atob(id.slice(0, 8).replace(/-/g, '+').replace(/_/g, '/'));
  const n = String((((b.charCodeAt(0) << 24) | (b.charCodeAt(1) << 16) | (b.charCodeAt(2) << 8) | b.charCodeAt(3)) >>> 0) % 1_000_000).padStart(6, '0');
  return `${n.slice(0, 3)} ${n.slice(3)}`;
}

async function body(request) {
  if (Number(request.headers.get('content-length')) > 10_000) throw new Bad(413, 'too long');
  const text = await request.text();
  if (text.length > 10_000) throw new Bad(413, 'too long');
  try { const j = JSON.parse(text); if (j && typeof j === 'object') return j; } catch { /* below */ }
  throw new Bad(400, 'json');
}

// With no-referrer, browsers would send "Origin: null" when our own button is pressed.
const SAFE = {
  'cache-control': 'no-store', 'referrer-policy': 'same-origin', 'x-content-type-options': 'nosniff', 'strict-transport-security': 'max-age=31536000',
  'content-security-policy': "default-src 'none'; style-src 'unsafe-inline'; base-uri 'none'; frame-ancestors 'none'",
};
const json = (value, status = 200) => Response.json(value, { status, headers: SAFE });

/** Matches the page a TV shows on the phone for Dropbox (PhoneLink.kt). Every word in it is ours, so nothing needs escaping. */
function page(title, words, status = 200, inside = '', headers = {}) {
  return new Response(`<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>${title}</title><style>
:root{color-scheme:light dark;--page:#f5f5f7;--card:#fff;--ink:#1d1d1f;--soft:#6e6e73;--line:rgba(0,0,0,.09)}
@media(prefers-color-scheme:dark){:root{--page:#000;--card:#161618;--ink:#f5f5f7;--soft:#98989d;--line:rgba(255,255,255,.12)}}
*{box-sizing:border-box}body{margin:0;background:var(--page);color:var(--ink);font:17px/1.42 -apple-system,BlinkMacSystemFont,Inter,Roboto,"Segoe UI",sans-serif;letter-spacing:-.01em;-webkit-text-size-adjust:100%}
main{max-width:440px;margin:0 auto;padding:44px 20px}.k{color:var(--soft);font-size:13px;font-weight:600;letter-spacing:0}h1{font-size:30px;line-height:1.15;letter-spacing:-.022em;margin:6px 0 8px}p{color:var(--soft);margin:0}
.c{margin-top:26px;padding:26px 22px 22px;background:var(--card);border:1px solid var(--line);border-radius:22px;box-shadow:0 8px 28px rgba(0,0,0,.05);text-align:center}.c p{font-size:15px;margin:6px 0 20px}
.n{font-size:40px;font-weight:600;letter-spacing:.02em;font-variant-numeric:tabular-nums}
button{display:block;width:100%;border:0;border-radius:99px;padding:14px;font:inherit;font-weight:600;background:linear-gradient(#e8463e,#b81f1e);color:#fff;cursor:pointer}button:focus-visible{outline:2px solid #d6302a;outline-offset:3px}
</style></head><body><main><div class="k">QuantiClip</div><h1>${title}</h1><p>${words}</p>${inside && `<div class="c">${inside}</div>`}</main></body></html>`,
  { status, headers: { ...SAFE, 'content-type': 'text/html; charset=utf-8', ...headers } });
}
