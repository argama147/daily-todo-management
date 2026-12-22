/** accessToken の寿命（D2）。 */
export const ACCESS_TOKEN_TTL_MS = 15 * 60 * 1000;
/** refreshToken の寿命（D2）。入れ替えるたびに、新しいものがここから数え直しになる。 */
export const REFRESH_TOKEN_TTL_MS = 90 * 24 * 60 * 60 * 1000;
/** 使い終わった refreshToken がもう一度届いても通す時間（N3）。 */
export const REFRESH_REUSE_GRACE_MS = 60 * 1000;

/** 推測できない 256 ビットの乱数から、不透明なトークンを作る。 */
export function generateToken(prefix: "at" | "rt"): string {
  const bytes = crypto.getRandomValues(new Uint8Array(32));
  const base64url = btoa(String.fromCharCode(...bytes))
    .replaceAll("+", "-")
    .replaceAll("/", "_")
    .replaceAll("=", "");
  return `${prefix}_${base64url}`;
}

/**
 * D1 に置くハッシュ（SHA-256 の16進）。
 * 元が 256 ビットの乱数で総当たりできないので、パスワードのような遅いハッシュは要らない。
 */
export async function hashToken(token: string): Promise<string> {
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(token));
  return Array.from(new Uint8Array(digest), (b) => b.toString(16).padStart(2, "0")).join("");
}
