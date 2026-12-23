// テスト用の D1 の中身を作る道具。トークンも暗号文も見本の値で、本物ではない。
import { env } from "cloudflare:workers";
import { hashToken } from "../src/auth/tokens";

export const USER_ID = "108234567890123456789";

/** 見本の利用者の行を入れる文。暗号文は見本なので、Google とやり取りするテストでは使えない。 */
export const saveDummyAccount = () =>
  env.DB
    .prepare(
      `INSERT INTO google_accounts
         (user_id, refresh_token_ciphertext, refresh_token_iv, encryption_key_version, created_at, updated_at)
       VALUES (?1, 'dummy-ciphertext', 'dummy-iv', 1, 0, 0)
       ON CONFLICT (user_id) DO NOTHING`,
    )
    .bind(USER_ID);

/** すべての表を空にする。 */
export async function clearDb(): Promise<void> {
  await env.DB.prepare("DELETE FROM google_accounts").run(); // ほかの3つの表の行も一緒に消える
}

/** 空にしてから、利用者を1人だけ入れる。 */
export async function resetDb(): Promise<void> {
  await clearDb();
  await saveDummyAccount().run();
}

/** Google に許可を断られた印を付ける。 */
export async function markReauthRequired(): Promise<void> {
  await env.DB.prepare("UPDATE google_accounts SET reauth_required_at = 0 WHERE user_id = ?1").bind(USER_ID).run();
}

/** JSON 例に書いてある値のトークンで、セッションを直接入れる。 */
export async function seedSession(input: {
  accessToken: string;
  accessExpiresAt: number;
  refreshToken: string;
  refreshExpiresAt: number;
}): Promise<void> {
  const id = crypto.randomUUID();
  await env.DB.batch([
    env.DB
      .prepare("INSERT INTO sessions (id, user_id, platform, created_at, expires_at) VALUES (?1, ?2, 'android', 0, ?3)")
      .bind(id, USER_ID, input.refreshExpiresAt),
    env.DB
      .prepare("INSERT INTO access_tokens (token_hash, session_id, expires_at) VALUES (?1, ?2, ?3)")
      .bind(await hashToken(input.accessToken), id, input.accessExpiresAt),
    env.DB
      .prepare("INSERT INTO refresh_tokens (token_hash, session_id, generation, expires_at) VALUES (?1, ?2, 0, ?3)")
      .bind(await hashToken(input.refreshToken), id, input.refreshExpiresAt),
  ]);
}

export async function count(
  table: "google_accounts" | "sessions" | "access_tokens" | "refresh_tokens",
): Promise<number> {
  return (await env.DB.prepare(`SELECT COUNT(*) AS n FROM ${table}`).first<number>("n")) ?? 0;
}
