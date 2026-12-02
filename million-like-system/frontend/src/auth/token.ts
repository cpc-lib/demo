// 鉴权令牌提供方。
// dev 模式使用与后端 like.auth.tokens 一致的演示静态令牌；
// 生产接入 OIDC 时，将 AUTH_MODE 切换为 'oidc'，并在授权码回调中调用 setOidcAccessToken。

const AUTH_MODE: 'dev' | 'oidc' = 'dev';

const DEV_TOKENS: Record<string, string> = {
  user_1001: 'demo-token-1001',
  user_1002: 'demo-token-1002',
  user_1003: 'demo-token-1003',
  user_9999: 'demo-token-9999',
};

let oidcAccessToken: string | null = null;

export function setOidcAccessToken(token: string | null): void {
  oidcAccessToken = token;
}

export function getAccessToken(userId: string): string | null {
  if (AUTH_MODE === 'oidc') {
    return oidcAccessToken;
  }
  return DEV_TOKENS[userId] ?? null;
}
