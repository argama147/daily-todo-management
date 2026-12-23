import { deleteSession, type Session } from "../auth/sessions";
import { ApiError } from "../errors";
import { TokenCipher } from "./encryption";
import { type GoogleTokens, refreshAccessToken } from "./oauth";

/** Google の access_token を、期限のこれだけ前に取り直す。通信中に切れないようにするため。 */
const ACCESS_TOKEN_MARGIN_MS = 60 * 1000;

type AccountRow = {
  refreshTokenCiphertext: string;
  refreshTokenIv: string;
  accessTokenCiphertext: string | null;
  accessTokenIv: string | null;
  accessTokenExpiresAt: number | null;
  keyVersion: number;
  reauthRequiredAt: number | null;
};

const findAccount = (db: D1Database, userId: string) =>
  db
    .prepare(
      `SELECT refresh_token_ciphertext AS refreshTokenCiphertext, refresh_token_iv AS refreshTokenIv,
              access_token_ciphertext AS accessTokenCiphertext, access_token_iv AS accessTokenIv,
              access_token_expires_at AS accessTokenExpiresAt, encryption_key_version AS keyVersion,
              reauth_required_at AS reauthRequiredAt
       FROM google_accounts WHERE user_id = ?1`,
    )
    .bind(userId)
    .first<AccountRow>();

async function encryptTokens(env: Env, userId: string, tokens: GoogleTokens, refreshToken: string, now: number) {
  const cipher = await TokenCipher.create(env);
  return {
    keyVersion: cipher.keyVersion,
    refresh: await cipher.encrypt(refreshToken, userId, "refresh"),
    access: await cipher.encrypt(tokens.accessToken, userId, "access"),
    accessExpiresAt: now + tokens.expiresInSeconds * 1000,
  };
}

/**
 * サインインで受け取ったトークンを保存する文を返す。前の refresh_token は上書きする。
 * セッションと同じトランザクションで実行するために、文のまま createSession に渡す。
 */
export async function saveAccountStatement(
  env: Env,
  userId: string,
  tokens: GoogleTokens & { readonly refreshToken: string },
  now: number,
): Promise<D1PreparedStatement> {
  const e = await encryptTokens(env, userId, tokens, tokens.refreshToken, now);
  return env.DB
    .prepare(
      `INSERT INTO google_accounts
         (user_id, refresh_token_ciphertext, refresh_token_iv, access_token_ciphertext, access_token_iv,
          access_token_expires_at, encryption_key_version, reauth_required_at, created_at, updated_at)
       VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, NULL, ?8, ?8)
       ON CONFLICT (user_id) DO UPDATE SET
         refresh_token_ciphertext = excluded.refresh_token_ciphertext,
         refresh_token_iv = excluded.refresh_token_iv,
         access_token_ciphertext = excluded.access_token_ciphertext,
         access_token_iv = excluded.access_token_iv,
         access_token_expires_at = excluded.access_token_expires_at,
         encryption_key_version = excluded.encryption_key_version,
         reauth_required_at = NULL,
         updated_at = excluded.updated_at`,
    )
    .bind(userId, e.refresh.ciphertext, e.refresh.iv, e.access.ciphertext, e.access.iv, e.accessExpiresAt, e.keyVersion, now);
}

/**
 * 保存してある refresh_token で access_token を取り直し、保存する。使える refresh_token がなければ null。
 * 保存し直すときは今の版の鍵で暗号化するので、鍵を入れ替えた後は使われた行から順に新しい鍵に移る。
 */
export async function refreshStoredTokens(env: Env, userId: string, now: number): Promise<string | null> {
  const account = await findAccount(env.DB, userId);
  if (account === null || account.reauthRequiredAt !== null) return null;

  const cipher = await TokenCipher.create(env, account.keyVersion);
  const refreshToken = await cipher.decrypt(
    { ciphertext: account.refreshTokenCiphertext, iv: account.refreshTokenIv },
    userId,
    "refresh",
  );
  const tokens = await refreshAccessToken(env, refreshToken);

  // どちらの更新も、読んだときの行のままのときだけ行う（iv は暗号化のたびに変わる）。
  // 待っている間にサインインし直した新しい refresh_token を、古い結果で上書きしないため。
  if (tokens === null) {
    const { meta } = await env.DB
      .prepare(
        `UPDATE google_accounts SET
           refresh_token_ciphertext = '', refresh_token_iv = '',
           access_token_ciphertext = NULL, access_token_iv = NULL, access_token_expires_at = NULL,
           reauth_required_at = ?1, updated_at = ?1
         WHERE user_id = ?2 AND refresh_token_iv = ?3`,
      )
      .bind(now, userId, account.refreshTokenIv)
      .run();
    // 入れ替わっていたら、新しいほうで試し直す
    return meta.changes === 1 ? null : refreshStoredTokens(env, userId, now);
  }

  const e = await encryptTokens(env, userId, tokens, tokens.refreshToken ?? refreshToken, now);
  await env.DB
    .prepare(
      `UPDATE google_accounts SET
         refresh_token_ciphertext = ?1, refresh_token_iv = ?2,
         access_token_ciphertext = ?3, access_token_iv = ?4, access_token_expires_at = ?5,
         encryption_key_version = ?6, updated_at = ?7
       WHERE user_id = ?8 AND refresh_token_iv = ?9`,
    )
    .bind(
      e.refresh.ciphertext,
      e.refresh.iv,
      e.access.ciphertext,
      e.access.iv,
      e.accessExpiresAt,
      e.keyVersion,
      now,
      userId,
      account.refreshTokenIv,
    )
    .run();
  return tokens.accessToken;
}

/**
 * T1〜T6 が Google Tasks API を呼ぶときの access_token を返す（呼ぶのは tasks-client.ts）。
 *
 * 期限の60秒前までは保存したものを使い、過ぎたら取り直す。Tasks API が 401 を返したときは
 * forceRefresh で取り直すと、許可の取り消しかどうかが分かる。
 * 許可がなくなっていたら、この端末のセッションを消して 401 REAUTH_REQUIRED にする。
 */
export async function getGoogleAccessToken(
  env: Env,
  session: Session,
  now: number,
  { forceRefresh = false }: { forceRefresh?: boolean } = {},
): Promise<string> {
  if (!forceRefresh) {
    const account = await findAccount(env.DB, session.userId);
    if (
      account?.accessTokenCiphertext != null &&
      account.accessTokenIv !== null &&
      (account.accessTokenExpiresAt ?? 0) - ACCESS_TOKEN_MARGIN_MS > now
    ) {
      const cipher = await TokenCipher.create(env, account.keyVersion);
      return cipher.decrypt(
        { ciphertext: account.accessTokenCiphertext, iv: account.accessTokenIv },
        session.userId,
        "access",
      );
    }
  }
  const accessToken = await refreshStoredTokens(env, session.userId, now);
  if (accessToken === null) {
    await deleteSession(env.DB, session.id, now);
    throw reauthRequired();
  }
  return accessToken;
}

export const reauthRequired = () => new ApiError(401, "REAUTH_REQUIRED", "google authorization was revoked");
