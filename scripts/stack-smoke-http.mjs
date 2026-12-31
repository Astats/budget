// HTTP part of the stack smoke test. Runs INSIDE the Compose network (started by stack-smoke.mjs in a
// throwaway Node container), so a host antivirus or proxy that intercepts TLS cannot affect it.
// Talks to Caddy as `web:8443` with SNI `localhost`, verified against Caddy's own local root CA.
import { readFileSync } from 'node:fs';
import https from 'node:https';

const CA = readFileSync('/caddy/caddy/pki/authorities/local/root.crt');
const ISSUER = 'http://keycloak.localhost:8180/realms/budget';

/** BUILD_PLAN §6.3, exactly as Caddy must send them. */
const SECURITY_HEADERS = {
  'content-security-policy':
    "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data:; font-src 'self'; connect-src 'self'; worker-src 'self'; manifest-src 'self'; object-src 'none'; base-uri 'none'; form-action 'self'; frame-ancestors 'none'; upgrade-insecure-requests",
  'strict-transport-security': 'max-age=63072000; includeSubDomains',
  'x-content-type-options': 'nosniff',
  'referrer-policy': 'no-referrer',
  'permissions-policy': 'camera=(), microphone=(), geolocation=(), payment=(), usb=()',
  'cross-origin-opener-policy': 'same-origin',
  'cross-origin-resource-policy': 'same-origin',
};

let failed = 0;
function check(name, ok, detail = '') {
  console.log(`${ok ? '✔' : '✖'} ${name}${ok || !detail ? '' : ` — ${detail}`}`);
  if (!ok) failed++;
}

function get(path, method = 'GET') {
  return new Promise((resolve, reject) => {
    // Caddy picks the site by Host header, so send the browser's Host (and SNI), not `web`.
    const options = {
      host: 'web',
      port: 8443,
      servername: 'localhost',
      headers: { Host: 'localhost:8443' },
      path,
      method,
      ca: CA,
    };
    const req = https.request(options, (res) => {
      let body = '';
      res.setEncoding('utf8');
      res.on('data', (chunk) => (body += chunk));
      res.on('end', () => resolve({ status: res.statusCode, headers: res.headers, body }));
    });
    req.on('error', reject);
    req.end();
  });
}

function checkSecurityHeaders(label, headers) {
  const wrong = Object.keys(SECURITY_HEADERS).filter(
    (name) => headers[name] !== SECURITY_HEADERS[name],
  );
  check(
    `${label}: all §6.3 headers`,
    wrong.length === 0,
    `missing or different: ${wrong.join(', ')}`,
  );
  check(`${label}: no Server header`, headers.server === undefined, `Server: ${headers.server}`);
}

const info = await get('/api/v1/info');
check(
  'GET /api/v1/info → 200 JSON',
  info.status === 200 && /^application\/json/.test(info.headers['content-type'] ?? ''),
  String(info.status),
);
const body = info.status === 200 ? JSON.parse(info.body) : {};
check(
  'info has apiVersion and buildVersion',
  Boolean(body.apiVersion && body.buildVersion),
  info.body.slice(0, 120),
);
checkSecurityHeaders('API response', info.headers);

const spa = await get('/');
check(
  'GET / → SPA index.html',
  spa.status === 200 && spa.body.includes('<div id="root">'),
  String(spa.status),
);
checkSecurityHeaders('SPA response', spa.headers);

const deepLink = await get('/some/client/route');
check(
  'client-side route falls back to index.html',
  deepLink.status === 200 && deepLink.body.includes('<div id="root">'),
  String(deepLink.status),
);

// With index.html as the answer, browsers would keep a page under the name of a script for a year.
const missing = await get('/assets/not-in-this-version.js');
check(
  'missing asset → 404 that nobody stores',
  missing.status === 404 && missing.headers['cache-control'] === 'no-store',
  `${missing.status} ${missing.headers['cache-control']}`,
);
checkSecurityHeaders('404 response', missing.headers);

const worker = await get('/sw.js');
check(
  'service worker is a script that is always checked for changes',
  worker.status === 200 &&
    /^text\/javascript/.test(worker.headers['content-type'] ?? '') &&
    worker.headers['cache-control'] === 'no-cache',
  `${worker.status} ${worker.headers['content-type']} ${worker.headers['cache-control']}`,
);

const post = await get('/api/v1/info', 'POST');
check('POST without CSRF token → 403', post.status === 403, String(post.status));

const me = await get('/api/v1/me');
check(
  'GET /api/v1/me without a session → 401 problem',
  me.status === 401 && /^application\/problem\+json/.test(me.headers['content-type'] ?? ''),
  String(me.status),
);

// Proves that the app reaches Keycloak and builds public URLs from PUBLIC_BASE_URL.
const signIn = await get('/oauth2/authorization/keycloak');
const authorize = new URL(signIn.headers.location ?? 'about:blank');
check(
  'sign-in redirects to Keycloak with PKCE and our callback URL',
  signIn.status === 302 &&
    authorize.href.startsWith(`${ISSUER}/`) &&
    authorize.searchParams.get('code_challenge_method') === 'S256' &&
    authorize.searchParams.get('redirect_uri') ===
      'https://localhost:8443/login/oauth2/code/keycloak',
  `${signIn.status} ${authorize.origin}${authorize.pathname}`,
);
const sessionCookie = (signIn.headers['set-cookie'] ?? []).find((c) =>
  c.startsWith('__Host-SESSION='),
);
check(
  'session cookie is Secure, HttpOnly, SameSite=Lax, Path=/',
  ['Secure', 'HttpOnly', 'SameSite=Lax', 'Path=/'].every((a) =>
    (sessionCookie ?? '').split(/; ?/).includes(a),
  ),
  sessionCookie?.replace(/=[^;]*/, '=…'),
);

const actuator = await get('/actuator/health');
check(
  'management endpoints are not proxied',
  !actuator.body.includes('"status"'),
  actuator.body.slice(0, 80),
);

// Plain HTTP on purpose: the local dev Keycloak inside the Compose network (TLS ends at Caddy).
// nosemgrep: typescript.react.security.react-insecure-request.react-insecure-request
const discovery = await fetch(`${ISSUER}/.well-known/openid-configuration`).then((r) => r.json());
check(
  'in-network: keycloak.localhost resolves to Keycloak, issuer matches',
  discovery.issuer === ISSUER,
  discovery.issuer,
);

process.exit(failed === 0 ? 0 : 1);
