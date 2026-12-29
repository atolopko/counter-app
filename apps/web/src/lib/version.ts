export function formatAppVersion(sha?: string | null, branch?: string | null): string {
  const cleanSha = (sha ?? '').trim();
  if (!cleanSha) {
    return 'unknown';
  }
  const shortSha = cleanSha.slice(0, 8);
  const cleanBranch = (branch ?? '').trim();
  if (cleanBranch && cleanBranch !== 'main' && cleanBranch !== 'HEAD') {
    return `${cleanBranch}@${shortSha}`;
  }
  return shortSha;
}

export const APP_VERSION: string =
  typeof __APP_VERSION__ !== 'undefined' && __APP_VERSION__ ? __APP_VERSION__ : 'unknown';
