#!/usr/bin/env node
/**
 * Local Firebase Google Sign-In helper for obtaining a 1-hour Firebase ID token
 * to test Cloud Run `dev` / `prod` via curl, Scalar API Reference (/docs), or `npm run test:e2e`.
 *
 * Configure via environment variables:
 *   FIREBASE_API_KEY, FIREBASE_AUTH_DOMAIN, FIREBASE_PROJECT_ID,
 *   COUNTER_API_DEV_URL, COUNTER_API_PROD_URL
 *
 * Usage: npm run auth:token
 * Then open http://localhost:5179 in your browser.
 */
import http from 'node:http';

const PORT = Number(process.env.TOKEN_HELPER_PORT || 5179);

const FIREBASE_CONFIG = {
  apiKey: process.env.FIREBASE_API_KEY || '',
  authDomain: process.env.FIREBASE_AUTH_DOMAIN || 'counter-app-202612.firebaseapp.com',
  projectId: process.env.FIREBASE_PROJECT_ID || 'counter-app-202612'
};

const ENV_URLS = {
  dev: process.env.COUNTER_API_DEV_URL || 'https://counter-app-api-dev-vvcbu74mca-ue.a.run.app',
  prod: process.env.COUNTER_API_PROD_URL || 'https://counter-app-api-prod-vvcbu74mca-ue.a.run.app'
};

const HTML = `<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="UTF-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
  <title>Count It! — Get Firebase ID Token</title>
  <style>
    body { font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif; max-width: 780px; margin: 40px auto; padding: 0 20px; background: #0f172a; color: #e2e8f0; }
    .card { background: #1e293b; border: 1px solid #334155; border-radius: 12px; padding: 20px; margin-bottom: 16px; }
    h1 { margin: 0 0 8px; font-size: 20px; }
    p { margin: 6px 0 14px; color: #94a3b8; font-size: 14px; }
    button { background: #3b82f6; color: white; border: none; border-radius: 8px; padding: 10px 16px; font-size: 14px; font-weight: 600; cursor: pointer; margin-right: 8px; }
    button.secondary { background: #334155; }
    button:hover { opacity: 0.92; }
    textarea, pre { width: 100%; box-sizing: border-box; background: #0f172a; color: #38bdf8; border: 1px solid #334155; border-radius: 8px; padding: 12px; font-family: ui-monospace, SFMono-Regular, Menlo, monospace; font-size: 12px; }
    textarea { height: 110px; resize: vertical; }
    pre { overflow-x: auto; white-space: pre-wrap; word-break: break-all; }
    .hidden { display: none; }
    .ok { color: #4ade80; font-size: 13px; margin-left: 8px; }
    .err { color: #f87171; font-size: 13px; }
  </style>
</head>
<body>
  <div class="card">
    <h1>Count It! — Firebase Auth Token Helper</h1>
    <p>Sign in with your allowlisted Google account to obtain a 1-hour Firebase ID token for <code>curl</code>, Scalar API docs (<code>/docs</code>), or <code>npm run test:e2e</code>.</p>
    <button id="signInBtn">Sign in with Google</button>
    <button id="signOutBtn" class="secondary hidden">Sign out</button>
    <span id="status" class="ok"></span>
    <div id="error" class="err"></div>
  </div>

  <div id="tokenCard" class="card hidden">
    <h1>Firebase ID Token (<span id="userEmail"></span>)</h1>
    <textarea id="tokenBox" readonly></textarea>
    <div style="margin-top: 10px;">
      <button id="copyTokenBtn">Copy Token</button>
      <button id="testDevBtn" class="secondary">Test DEV /api/v1/me</button>
      <button id="testProdBtn" class="secondary">Test PROD /api/v1/me</button>
    </div>
    <p style="margin-top: 14px;">Ready-to-run terminal commands:</p>
    <pre id="cmdBox"></pre>
  </div>

  <div id="resultCard" class="card hidden">
    <h1 id="resultTitle">API Response</h1>
    <pre id="resultBox"></pre>
  </div>

  <script type="module">
    import { initializeApp } from 'https://www.gstatic.com/firebasejs/11.4.0/firebase-app.js';
    import { getAuth, GoogleAuthProvider, signInWithPopup, signOut, onAuthStateChanged } from 'https://www.gstatic.com/firebasejs/11.4.0/firebase-auth.js';

    const app = initializeApp(${JSON.stringify(FIREBASE_CONFIG)});
    const auth = getAuth(app);
    const provider = new GoogleAuthProvider();
    let currentToken = '';

    const statusEl = document.getElementById('status');
    const errorEl = document.getElementById('error');
    const tokenCard = document.getElementById('tokenCard');
    const tokenBox = document.getElementById('tokenBox');
    const cmdBox = document.getElementById('cmdBox');
    const userEmailEl = document.getElementById('userEmail');
    const signOutBtn = document.getElementById('signOutBtn');
    const resultCard = document.getElementById('resultCard');
    const resultTitle = document.getElementById('resultTitle');
    const resultBox = document.getElementById('resultBox');

    async function showUser(user) {
      if (!user) {
        tokenCard.classList.add('hidden');
        signOutBtn.classList.add('hidden');
        statusEl.textContent = '';
        return;
      }
      currentToken = await user.getIdToken(true);
      userEmailEl.textContent = user.email;
      tokenBox.value = currentToken;
      tokenCard.classList.remove('hidden');
      signOutBtn.classList.remove('hidden');
      statusEl.textContent = 'Signed in!';
      errorEl.textContent = '';
      cmdBox.textContent =
        '# Query profile on DEV:\\n' +
        'curl -H "Authorization: Bearer ' + currentToken + '" ${ENV_URLS.dev}/api/v1/me\\n\\n' +
        '# Run full E2E smoke test against Cloud Run DEV:\\n' +
        'E2E_BASE_URL=${ENV_URLS.dev} E2E_AUTH_TOKEN="' + currentToken + '" npm run test:e2e';
    }

    onAuthStateChanged(auth, (user) => { void showUser(user); });

    document.getElementById('signInBtn').onclick = async () => {
      errorEl.textContent = '';
      try {
        const res = await signInWithPopup(auth, provider);
        await showUser(res.user);
      } catch (e) {
        errorEl.textContent = e.message || String(e);
      }
    };

    signOutBtn.onclick = async () => {
      await signOut(auth);
      resultCard.classList.add('hidden');
    };

    document.getElementById('copyTokenBtn').onclick = async () => {
      await navigator.clipboard.writeText(currentToken);
      statusEl.textContent = 'Token copied to clipboard!';
    };

    async function testEnv(envName) {
      resultCard.classList.remove('hidden');
      resultTitle.textContent = 'Testing ' + envName.toUpperCase() + ' GET /api/v1/me...';
      resultBox.textContent = 'Loading...';
      const res = await fetch('/proxy/' + envName + '/api/v1/me', {
        headers: { Authorization: 'Bearer ' + currentToken }
      });
      const text = await res.text();
      resultTitle.textContent = envName.toUpperCase() + ' GET /api/v1/me -> HTTP ' + res.status;
      try {
        resultBox.textContent = JSON.stringify(JSON.parse(text), null, 2);
      } catch {
        resultBox.textContent = text;
      }
    }

    document.getElementById('testDevBtn').onclick = () => testEnv('dev');
    document.getElementById('testProdBtn').onclick = () => testEnv('prod');
  </script>
</body>
</html>`;

const server = http.createServer(async (req, res) => {
  const url = req.url || '/';

  if (url === '/' || url === '/index.html') {
    res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8' });
    res.end(HTML);
    return;
  }

  const match = url.match(/^\/proxy\/(dev|prod)(\/.*)$/);
  if (match) {
    const [, envName, apiPath] = match;
    const targetUrl = `${ENV_URLS[envName]}${apiPath}`;
    try {
      const upstream = await fetch(targetUrl, {
        method: req.method,
        headers: {
          ...(req.headers.authorization ? { Authorization: req.headers.authorization } : {})
        }
      });
      const body = await upstream.text();
      res.writeHead(upstream.status, {
        'Content-Type': upstream.headers.get('content-type') || 'application/json'
      });
      res.end(body);
    } catch (err) {
      res.writeHead(502, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify({ error: String(err) }));
    }
    return;
  }

  res.writeHead(404);
  res.end('Not found');
});

server.listen(PORT, '127.0.0.1', () => {
  console.log(`\nCount It! Firebase Token Helper running at: http://localhost:${PORT}`);
  console.log('Open that URL in your browser, sign in with Google, and copy your token.');
  console.log('Press Ctrl+C to stop.\n');
});
