import { test, before, after, beforeEach } from 'node:test';
import assert from 'node:assert/strict';
import { createHash, createHmac, randomBytes } from 'node:crypto';
import { Miniflare, Response } from 'miniflare';

const HERE = 'https://connect.quantisuite.com';
let mf; let calls; let answer;
const keys = { BOX_CLIENT_ID: 'boxid', BOX_CLIENT_SECRET: 'boxsecret', SHAREFILE_CLIENT_ID: 'sfid', SHAREFILE_CLIENT_SECRET: 'sfsecret' };
const make = (bindings, more = {}) => new Miniflare({
  ...more,
  modules: true, scriptPath: new URL('worker.js', import.meta.url).pathname, compatibilityDate: '2026-07-01', bindings,
  durableObjects: { HANDOFF: { className: 'Handoff', useSQLite: true } },
  // Stands in for Box and ShareFile.
  outboundService: async (r) => { const c = { url: r.url, fields: Object.fromEntries(new URLSearchParams(await r.text())) }; calls.push(c); return answer(c); },
});
before(() => { mf = make(keys); });
after(() => mf.dispose());
beforeEach(() => { calls = []; answer = () => Response.json({ access_token: 'A', refresh_token: 'R', expires_in: 3600 }); });

const go = (path, o = {}, on = mf) => on.dispatchFetch(HERE + path, { redirect: 'manual', ...o });
const post = (path, value) => go(path, { method: 'POST', body: JSON.stringify(value) });
const device = () => { const secret = randomBytes(32).toString('base64url'); return { secret, id: createHash('sha256').update(secret).digest('base64url') }; };
/** Presses Continue; gives the address the browser goes to, and its cookie. */
async function begin(service, id) {
  const r = await go(`/${service}/${id}`, { method: 'POST', headers: { origin: HERE } });
  assert.equal(r.status, 303);
  return { to: new URL(r.headers.get('location')), cookie: r.headers.get('set-cookie').split(';')[0] };
}
function shareFileBack(state, { subdomain = 'consensus', apicp = 'sharefile.com', secret = 'sfsecret' } = {}) {
  const path = `/back/sharefile?${new URLSearchParams({ code: 'c1', state, subdomain, apicp, appcp: 'sharefile.com', expires_in: '28800' })}`;
  return `${path}&h=${encodeURIComponent(createHmac('sha256', secret).update(path).digest('base64'))}`;
}

test('Box: from the square code to the device', async () => {
  const d = device();
  const html = await (await go(`/box/${d.id}`)).text();
  // With no-referrer a browser hides where the button was pressed, and Continue would be turned away.
  assert.equal((await go(`/box/${d.id}`)).headers.get('referrer-policy'), 'same-origin');
  const n = String(createHash('sha256').update(d.secret).digest().readUInt32BE(0) % 1e6).padStart(6, '0');
  assert.ok(html.includes(`${n.slice(0, 3)} ${n.slice(3)}`));
  assert.equal((await post('/wait', { secret: d.secret })).status, 202);
  const { to, cookie } = await begin('box', d.id);
  assert.equal(to.origin + to.pathname, 'https://account.box.com/api/oauth2/authorize');
  assert.equal(to.searchParams.get('redirect_uri'), `${HERE}/back/box`);
  const back = `/back/box?code=c1&state=${to.searchParams.get('state')}`;
  const done = await go(back, { headers: { cookie } });
  assert.equal(done.status, 200); assert.match(await done.text(), /Box is connected/);
  assert.deepEqual(calls, [{ url: 'https://api.box.com/oauth2/token', fields: { grant_type: 'authorization_code', code: 'c1', client_id: 'boxid', client_secret: 'boxsecret' } }]);
  // Knowing only the address isn't enough.
  assert.equal((await post('/wait', { secret: d.id })).status, 202);
  for (let i = 0; i < 2; i++) assert.deepEqual(await (await post('/wait', { secret: d.secret })).json(), { service: 'box', access_token: 'A', refresh_token: 'R', expires_in: 3600 });
  // The first sign-in stands.
  assert.equal((await go(back, { headers: { cookie } })).status, 400);
});

test('a sign-in can only be finished by the browser that began it, from our own page', async () => {
  const d = device(); const { to, cookie } = await begin('box', d.id); const state = to.searchParams.get('state');
  for (const headers of [{}, { cookie: cookie + 'x' }, { cookie: '__Host-quanticlip=' }]) assert.equal((await go(`/back/box?code=c&state=${state}`, { headers })).status, 400);
  assert.equal((await go('/back/box?code=c&state=', { headers: { cookie: '__Host-quanticlip=' } })).status, 400);
  for (const headers of [{}, { origin: 'https://evil.example' }]) assert.equal((await go(`/box/${d.id}`, { method: 'POST', headers })).status, 403);
  assert.equal(calls.length, 0);
});

test('saying no leaves nothing behind', async () => {
  const d = device(); const { to, cookie } = await begin('box', d.id);
  assert.equal((await go(`/back/box?error=access_denied&state=${to.searchParams.get('state')}`, { headers: { cookie } })).status, 400);
  assert.equal(calls.length, 0); assert.equal((await post('/wait', { secret: d.secret })).status, 202);
});

test('ShareFile: the signed answer names the account', async () => {
  const d = device(); const { to, cookie } = await begin('sharefile', d.id); const state = to.searchParams.get('state');
  assert.equal(to.origin + to.pathname, 'https://secure.sharefile.com/oauth/authorize');
  for (const bad of [shareFileBack(state, { secret: 'guess' }), shareFileBack(state).replace('consensus', 'other'), shareFileBack(state).replace(/&h=.*/, ''), shareFileBack(state, { apicp: 'evil.com' }), shareFileBack(state, { subdomain: 'evil.com/' })]) {
    assert.equal((await go(bad, { headers: { cookie } })).status, 400, bad);
  }
  assert.equal(calls.length, 0, 'the secret went nowhere');
  assert.equal((await go(shareFileBack(state), { headers: { cookie } })).status, 200);
  assert.equal(calls[0].url, 'https://consensus.sharefile.com/oauth/token'); assert.equal(calls[0].fields.client_secret, 'sfsecret');
  assert.deepEqual(await (await post('/wait', { secret: d.secret })).json(), { service: 'sharefile', access_token: 'A', refresh_token: 'R', expires_in: 3600, host: 'consensus.sharefile.com' });
});

test('renewing access', async () => {
  answer = () => Response.json({ access_token: 'A2', refresh_token: 'R2', expires_in: 60 });
  assert.deepEqual(await (await post('/box/refresh', { refresh_token: 'R' })).json(), { access_token: 'A2', refresh_token: 'R2', expires_in: 60 });
  assert.equal(calls[0].fields.grant_type, 'refresh_token');
  // ShareFile may not send a new one: the old one goes on.
  answer = () => Response.json({ access_token: 'A3', expires_in: 60 });
  assert.equal((await (await post('/sharefile/refresh', { refresh_token: 'R', host: 'consensus.sharefile.com' })).json()).refresh_token, 'R');
  answer = () => Response.json({ error: 'invalid_grant' }, { status: 400 });
  assert.equal((await post('/box/refresh', { refresh_token: 'old' })).status, 401);
  // Our own mistake or a bad moment must not sign people out.
  answer = () => Response.json({ error: 'invalid_client' }, { status: 401 });
  assert.equal((await post('/box/refresh', { refresh_token: 'R' })).status, 502);
  answer = () => new Response('busy', { status: 503 });
  assert.equal((await post('/box/refresh', { refresh_token: 'R' })).status, 502);
});

test('the ShareFile secret only goes to ShareFile', async () => {
  for (const host of ['evil.com', 'a.evil.com', 'sharefile.com', 'x.sharefile.com.evil.com', 'evil.com/.sharefile.com', 'a@b.sharefile.com', 'a.sharefile.com:8443', 'a.b.sharefile.com', '', undefined, null, 5]) {
    assert.equal((await post('/sharefile/refresh', { refresh_token: 'R', host })).status, 400, String(host));
  }
  assert.equal(calls.length, 0);
});

test('signing out of Box', async () => {
  answer = () => new Response(null, { status: 200 });
  assert.equal((await post('/box/revoke', { token: 'A' })).status, 200);
  assert.equal(calls[0].url, 'https://api.box.com/oauth2/revoke');
});

test('odd requests are turned away', async () => {
  for (const [path, o, status] of [['/', {}, 404], ['/box/short', {}, 404], ['/box/refresh', {}, 404], ['/dropbox/refresh', { method: 'POST', body: '{}' }, 404], ['/wait', { method: 'POST', body: 'x' }, 400], ['/wait', { method: 'POST', body: 'null' }, 400], ['/box/refresh', { method: 'POST', body: '{}' }, 400], ['/box/refresh', { method: 'POST', body: 'x'.repeat(20_000) }, 413]]) {
    assert.equal((await go(path, o)).status, status, path);
  }
});

test('without its keys a service says it isn\'t ready', async () => {
  const bare = make({});
  try { assert.equal((await go(`/box/${device().id}`, {}, bare)).status, 503); } finally { await bare.dispose(); }
});

test('hammering is slowed down, one internet address at a time', async () => {
  const small = make(keys, { ratelimits: { LIMIT: { namespace_id: '1', simple: { limit: 2, period: 60 } } } });
  const ask = (ip) => go('/wait', { method: 'POST', body: JSON.stringify({ secret: device().secret }), headers: { 'cf-connecting-ip': ip } }, small);
  try {
    assert.deepEqual([(await ask('1.1.1.1')).status, (await ask('1.1.1.1')).status, (await ask('1.1.1.1')).status], [202, 202, 429]);
    assert.equal((await ask('2.2.2.2')).status, 202);
  } finally { await small.dispose(); }
});
