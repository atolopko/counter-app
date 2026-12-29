import { execSync } from 'node:child_process';
import tailwindcss from '@tailwindcss/vite';
import react from '@vitejs/plugin-react';
import { defineConfig } from 'vite';
import { formatAppVersion } from './src/lib/version';

function runGit(cmd: string): string {
  try {
    return execSync(cmd, { encoding: 'utf8', stdio: ['ignore', 'pipe', 'ignore'] }).trim();
  } catch {
    return '';
  }
}

const gitSha =
  process.env.VITE_APP_GIT_SHA ||
  process.env.COMMIT_SHA ||
  process.env.SHORT_SHA ||
  runGit('git rev-parse --short=8 HEAD');
const gitBranch =
  process.env.VITE_APP_GIT_BRANCH ||
  process.env.BRANCH_NAME ||
  runGit('git rev-parse --abbrev-ref HEAD');
const appVersion = formatAppVersion(gitSha, gitBranch);

export default defineConfig({
  plugins: [react(), tailwindcss()],
  define: {
    __APP_VERSION__: JSON.stringify(appVersion)
  },
  server: {
    port: 5173,
    proxy: {
      '/api': {
        target: process.env.VITE_DEV_PROXY_TARGET || 'http://localhost:8080',
        changeOrigin: true
      },
      '/health': {
        target: process.env.VITE_DEV_PROXY_TARGET || 'http://localhost:8080',
        changeOrigin: true
      }
    }
  }
});
