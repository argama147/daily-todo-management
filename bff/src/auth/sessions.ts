import type { components } from "../generated/openapi";
import {
  ACCESS_TOKEN_TTL_MS,
  generateToken,
  hashToken,
  REFRESH_REUSE_GRACE_MS,
  REFRESH_TOKEN_TTL_MS,
} from "./tokens";

export type SessionTokens = components["schemas"]["SessionTokens"];

/** Bearer の確認で分かった、要求を送ってきた端末のセッション。 */
export type Session = {
  readonly id: string;
  /** Google の sub */
  readonly userId: string;
};

export type AccessTokenResult =
  | { readonly status: "valid"; readonly session: Session }
  | { readonly status: "expired" }
  | { readonly status: "unknown" };

/**
 * 新しいトークンの組を作り、それを今の世代として入れる文を返す。
 * INSERT … SELECT にして、同時のサインアウトでセッションが消えていたら1行も入らないようにする。
 */
async function issueTokens(db: D1Database, sessionId: string, now: number) {
  const accessToken = generateToken("at");
  const refreshToken = generateToken("rt");
  const accessExpiresAt = now + ACCESS_TOKEN_TTL_MS;
  const refreshExpiresAt = now + REFRESH_TOKEN_TTL_MS;

  const tokens: SessionTokens = {
    accessToken,
    accessTokenExpiresAt: new Date(accessExpiresAt).toISOString(),
    refreshToken,
  };
  const statements = [
    db
      .prepare(
        `INSERT INTO refresh_tokens (token_hash, session_id, generation, expires_at)
         SELECT ?1, id, generation, ?2 FROM sessions WHERE id = ?3`,
      )
      .bind(await hashToken(refreshToken), refreshExpiresAt, sessionId),
    db
      .prepare(
        `INSERT INTO access_tokens (token_hash, session_id, expires_at)
         SELECT ?1, id, ?2 FROM sessions WHERE id = ?3`,
      )
      .bind(await hashToken(accessToken), accessExpiresAt, sessionId),
    db.prepare("UPDATE sessions SET expires_at = ?1 WHERE id = ?2").bind(refreshExpiresAt, sessionId),
  ];
  return { tokens, statements };
}

/**
 * 端末のセッションを新しく作る。同じ利用者のほかの端末のセッションには触らない（N2）。
 *
 * saveAccount は google_accounts に行を入れる文。Google が refresh_token を返さず、保存してあるものを
 * 使い続けるときは null にする。その行がもう消えていたら（同時に最後の端末がサインアウトしたなど）、
 * セッションを作らずに null を返す。
 */
export async function createSession(
  db: D1Database,
  input: {
    userId: string;
    platform: components["schemas"]["AuthGoogleRequest"]["platform"];
    saveAccount: D1PreparedStatement | null;
  },
  now: number,
): Promise<SessionTokens | null> {
  const sessionId = crypto.randomUUID();
  const { tokens, statements } = await issueTokens(db, sessionId, now);
  const before = [
    // 先に片付ける。後にすると、期限切れのセッションしかない利用者の、保存したばかりの行まで消える
    ...deleteExpiredStatements(db, now),
    ...(input.saveAccount === null ? [] : [input.saveAccount]),
  ];
  const results = await db.batch([
    ...before,
    db
      .prepare(
        `INSERT INTO sessions (id, user_id, platform, created_at, expires_at)
         SELECT ?1, user_id, ?2, ?3, ?3 FROM google_accounts WHERE user_id = ?4`,
      )
      .bind(sessionId, input.platform, now, input.userId),
    ...statements,
  ]);
  return results[before.length]?.meta.changes === 1 ? tokens : null;
}

export async function findByAccessToken(
  db: D1Database,
  accessToken: string,
  now: number,
): Promise<AccessTokenResult> {
  const row = await db
    .prepare(
      `SELECT s.id, s.user_id AS userId, t.expires_at AS expiresAt
       FROM access_tokens t JOIN sessions s ON s.id = t.session_id
       WHERE t.token_hash = ?1`,
    )
    .bind(await hashToken(accessToken))
    .first<{ id: string; userId: string; expiresAt: number }>();
  if (row === null) return { status: "unknown" };
  if (row.expiresAt <= now) return { status: "expired" };
  return { status: "valid", session: { id: row.id, userId: row.userId } };
}

export type RefreshResult =
  | { readonly status: "ok"; readonly tokens: SessionTokens }
  /** 呼び出し側が 401 SESSION_EXPIRED にする */
  | { readonly status: "expired" }
  /** 呼び出し側が 401 REAUTH_REQUIRED にする */
  | { readonly status: "reauth_required" };

/**
 * refreshToken を新しい組に入れ替える。
 *
 * - 今の世代: 世代を1つ進め、新しい組を返す
 * - 使い終わって60秒以内: 応答が届かなかったとみて、今の世代の組をもう1つ返す（N3）
 * - 使い終わって60秒を過ぎた: 盗まれた可能性があるとみて、この端末のセッションを切る（N3）
 * - Google に許可を断られた印がある: サインインし直しになるので、この端末のセッションを消す
 */
export async function refreshSession(
  db: D1Database,
  refreshToken: string,
  now: number,
): Promise<RefreshResult> {
  const row = await db
    .prepare(
      `SELECT t.session_id AS sessionId, t.generation, t.expires_at AS expiresAt,
              t.superseded_at AS supersededAt, a.reauth_required_at AS reauthRequiredAt
       FROM refresh_tokens t
         JOIN sessions s ON s.id = t.session_id
         JOIN google_accounts a ON a.user_id = s.user_id
       WHERE t.token_hash = ?1`,
    )
    .bind(await hashToken(refreshToken))
    .first<{
      sessionId: string;
      generation: number;
      expiresAt: number;
      supersededAt: number | null;
      reauthRequiredAt: number | null;
    }>();
  if (row === null) return { status: "expired" };

  if (row.supersededAt !== null && now - row.supersededAt > REFRESH_REUSE_GRACE_MS) {
    await deleteSession(db, row.sessionId, now);
    console.warn("refresh token reused after grace period; session revoked", { sessionId: row.sessionId });
    return { status: "expired" };
  }
  if (row.expiresAt <= now) {
    await db.batch(deleteExpiredStatements(db, now));
    return { status: "expired" };
  }
  if (row.reauthRequiredAt !== null) {
    await deleteSession(db, row.sessionId, now);
    return { status: "reauth_required" };
  }

  const { tokens, statements } = await issueTokens(db, row.sessionId, now);
  // batch は1つのトランザクションなので、同じ refreshToken が同時に届いても世代は1つしか進まない。
  // 後の要求では最初の2文が何も変えず、同じ世代の組がもう1つできる（猶予のときも同じ）。
  const [, , inserted] = await db.batch([
    db
      .prepare("UPDATE sessions SET generation = generation + 1 WHERE id = ?1 AND generation = ?2")
      .bind(row.sessionId, row.generation),
    db
      .prepare(
        `UPDATE refresh_tokens SET superseded_at = ?1
         WHERE session_id = ?2 AND generation = ?3 AND superseded_at IS NULL`,
      )
      .bind(now, row.sessionId, row.generation),
    ...statements,
    db.prepare("DELETE FROM refresh_tokens WHERE session_id = ?1 AND expires_at <= ?2").bind(row.sessionId, now),
    db.prepare("DELETE FROM access_tokens WHERE session_id = ?1 AND expires_at <= ?2").bind(row.sessionId, now),
    ...deleteExpiredStatements(db, now),
  ]);
  return inserted?.meta.changes === 1 ? { status: "ok", tokens } : { status: "expired" };
}

/**
 * この端末のセッションとトークンをすべて消す。ほかの端末には触らない（N2）。
 *
 * 使えるセッションがほかに残らなければ、保存した Google のトークンも一緒に消す。
 * Google アカウント側の許可は取り消さない（D3）。
 */
export async function deleteSession(db: D1Database, sessionId: string, now: number): Promise<void> {
  await db.batch([
    db
      .prepare(
        `DELETE FROM google_accounts
         WHERE user_id = (SELECT user_id FROM sessions WHERE id = ?1)
           AND NOT EXISTS (
             SELECT 1 FROM sessions s
             WHERE s.user_id = google_accounts.user_id AND s.id <> ?1 AND s.expires_at > ?2
           )`,
      )
      .bind(sessionId, now),
    db.prepare("DELETE FROM sessions WHERE id = ?1").bind(sessionId),
  ]);
}

/**
 * 90日使われなかったセッションを、だれのものでも片付ける文。サインインと更新のついでに実行する。
 * それで最後の端末がなくなった利用者は、保存した Google のトークンも消す（サインアウトと同じ扱い）。
 */
function deleteExpiredStatements(db: D1Database, now: number): [D1PreparedStatement, D1PreparedStatement] {
  return [
    db
      .prepare(
        `DELETE FROM google_accounts
         WHERE user_id IN (SELECT user_id FROM sessions WHERE expires_at <= ?1)
           AND NOT EXISTS (
             SELECT 1 FROM sessions s WHERE s.user_id = google_accounts.user_id AND s.expires_at > ?1
           )`,
      )
      .bind(now),
    db.prepare("DELETE FROM sessions WHERE expires_at <= ?1").bind(now),
  ];
}
