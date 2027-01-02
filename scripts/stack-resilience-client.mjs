// The requests of the resilience test. Runs INSIDE the Compose network, started by stack-resilience.mjs, which
// sends a command per line and gets a line of JSON for each. See stack-smoke-http.mjs for the reasons.
import { readFileSync } from 'node:fs';
import http from 'node:http';
import https from 'node:https';
import readline from 'node:readline';
import { setTimeout as sleep } from 'node:timers/promises';

const CA = readFileSync('/caddy/caddy/pki/authorities/local/root.crt');
const APP = 'https://localhost:8443';
const SEARCHES = 20; // twice the size of the connection pool, so some wait for a connection
const EXPORTS = 2; // answered by another thread, and begun before the rows are read
const QUICK_LOOPS = 10;

/** One request; the app is reached through Caddy, as `web`, with the browser's Host and SNI. */
function request(url, { method = 'GET', headers = {}, body, onHeaders } = {}) {
  const { protocol, origin } = new URL(url);
  const options = { method, headers, timeout: 40_000 };
  if (origin === APP) {
    Object.assign(options, { ca: CA, servername: 'localhost', host: 'web', port: 8443 });
    const { pathname, search } = new URL(url);
    options.path = pathname + search;
    options.headers = { Host: 'localhost:8443', ...headers };
  }
  return new Promise((resolve, reject) => {
    const done = (res) => {
      onHeaders?.();
      let text = '';
      res.setEncoding('utf8');
      res.on('data', (chunk) => (text += chunk));
      res.on('end', () => resolve({ status: res.statusCode, headers: res.headers, body: text }));
      res.on('error', reject);
    };
    const module = protocol === 'https:' ? https : http;
    const req = origin === APP ? module.request(options, done) : module.request(url, options, done);
    req.on('timeout', () => req.destroy(new Error('no answer')));
    req.on('error', reject);
    req.end(body);
  });
}

/** Cookies of one site, just enough for a sign-in. */
class Cookies {
  #values = new Map();
  async send(url, options = {}) {
    const cookie = [...this.#values].map(([name, value]) => `${name}=${value}`).join('; ');
    const headers = { ...options.headers, ...(cookie && { Cookie: cookie }) };
    const answer = await request(url, { ...options, headers });
    for (const line of answer.headers['set-cookie'] ?? []) {
      const [, name, value] = /^([^=]+)=([^;]*)/.exec(line);
      this.#values.set(name, value);
    }
    return answer;
  }
  get(name) {
    return this.#values.get(name);
  }
}

const app = new Cookies();
async function signIn() {
  const keycloak = new Cookies();
  const authorize = (await app.send(`${APP}/oauth2/authorization/keycloak`)).headers.location;
  const form = await keycloak.send(authorize);
  const action = /<form[^>]*\saction="([^"]+)"/.exec(form.body)[1].replaceAll('&amp;', '&');
  const { headers } = await keycloak.send(action, {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body: new URLSearchParams({
      username: 'alice',
      password: process.env.ALICE_PASSWORD,
    }).toString(),
  });
  await app.send(headers.location);
  const me = await app.send(`${APP}/api/v1/me`);
  if (me.status !== 200) throw new Error(`sign-in failed: GET /me is ${me.status}`);
}

const post = (path) => ({
  path,
  method: 'POST',
  headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': app.get('XSRF-TOKEN') },
  body: '{}',
});

let sentBefore = 0;
let stopping = false;
const failures = [];
const running = [];
/** Sends a request, and remembers it if it is one that must succeed. */
async function load({ path, ...options }) {
  const counts = !stopping;
  if (counts) sentBefore++;
  try {
    const { status } = await app.send(APP + path, options);
    if (counts && status !== 200) failures.push(`${path}: ${status}`);
  } catch (error) {
    if (counts) failures.push(`${path}: ${error.message}`);
  }
}

/** Both probes on the private port, e.g. `200 UP / 200 UP`. */
async function probes() {
  const states = ['readiness', 'liveness'].map(async (probe) => {
    try {
      const answer = await request(`http://app:8081/actuator/health/${probe}`);
      return `${answer.status} ${JSON.parse(answer.body).status}`;
    } catch {
      return 'no answer';
    }
  });
  return (await Promise.all(states)).join(' / ');
}

const commands = {
  /** Requests that will still be running at the SIGTERM, and quick ones all the time. */
  async load() {
    let finished = 0;
    const slow = [
      ...Array.from({ length: SEARCHES }, () => post('/api/v1/transactions/search')),
      ...Array.from({ length: EXPORTS }, () => post('/api/v1/exports/transactions.csv')),
    ];
    running.push(...slow.map((each) => load(each).then(() => finished++)));
    for (let i = 0; i < QUICK_LOOPS; i++) {
      running.push(
        (async () => {
          while (!stopping) {
            await load({ path: '/api/v1/info' });
            await sleep(5);
          }
        })(),
      );
    }
    await sleep(1_000);
    return { slow: slow.length, waiting: slow.length - finished };
  },

  async stopping() {
    stopping = true;
    const seen = new Set();
    let done = false;
    const all = Promise.all(running).then(() => (done = true));
    while (!done) {
      seen.add(await probes());
      await sleep(50);
    }
    await all;
    return { sentBefore, failures, probes: [...seen] };
  },

  async await(expected) {
    for (const end = Date.now() + 60_000; Date.now() < end; await sleep(250)) {
      if ((await probes()) === expected) return { ok: true };
    }
    return { ok: false };
  },

  async request() {
    return { status: (await app.send(`${APP}/api/v1/settings`)).status };
  },
};

const say = (value) => console.log(JSON.stringify(value));
await signIn();
say({ signedIn: true });
for await (const line of readline.createInterface({ input: process.stdin })) {
  const [name, ...rest] = line.split(' ');
  say(await commands[name](rest.join(' ')));
}
process.exit(0);
