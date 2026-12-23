import { ApiError } from "../errors";

const TOKEN_ENDPOINT = "https://oauth2.googleapis.com/token";
const TIMEOUT_MS = 10_000;
/** Google が 429 に Retry-After を付けなかったときに、端末へ伝える秒数。 */
const DEFAULT_RETRY_AFTER_SECONDS = 30;

export const TASKS_SCOPE = "https://www.googleapis.com/auth/tasks";

export type GoogleTokens = {
  readonly accessToken: string;
  readonly expiresInSeconds: number;
  /** 最初に許可したときと、許可画面を出し直したときだけ返る。 */
  readonly refreshToken: string | null;
  readonly scopes: ReadonlySet<string>;
  readonly idToken: string | null;
};

/** Google の利用者。id は sub で、メールアドレスが変わっても変わらない。 */
export type GoogleUser = {
  readonly id: string;
  readonly email: string;
  readonly name: string | null;
  readonly pictureUrl: string | null;
};

/** 認可コードをトークンに交換する。コードが期限切れ・使用済み・不正なら null。 */
export function exchangeAuthCode(env: Env, serverAuthCode: string): Promise<GoogleTokens | null> {
  return requestTokens(env, {
    grant_type: "authorization_code",
    code: serverAuthCode,
    // Android の AuthorizationClient が返すコードには、リダイレクト先がない
    redirect_uri: "",
  });
}

/** refresh_token で access_token を取り直す。許可の取り消しや失効で断られたら null。 */
export function refreshAccessToken(env: Env, refreshToken: string): Promise<GoogleTokens | null> {
  return requestTokens(env, { grant_type: "refresh_token", refresh_token: refreshToken });
}

/**
 * Google のトークンのエンドポイントを呼ぶ。invalid_grant（コードや refresh_token が使えない）だけを null で返す。
 * ログには Google の error の種類だけを出し、送った値と応答のボディは出さない。
 */
async function requestTokens(env: Env, params: Record<string, string>): Promise<GoogleTokens | null> {
  if (!env.GOOGLE_OAUTH_CLIENT_ID || !env.GOOGLE_OAUTH_CLIENT_SECRET) {
    throw new Error("GOOGLE_OAUTH_CLIENT_ID and GOOGLE_OAUTH_CLIENT_SECRET must be set");
  }

  let status: number;
  let retryAfter: string | null;
  let body: Record<string, unknown>;
  try {
    const res = await fetch(TOKEN_ENDPOINT, {
      method: "POST",
      body: new URLSearchParams({
        client_id: env.GOOGLE_OAUTH_CLIENT_ID,
        client_secret: env.GOOGLE_OAUTH_CLIENT_SECRET,
        ...params,
      }),
      signal: AbortSignal.timeout(TIMEOUT_MS),
    });
    status = res.status;
    retryAfter = res.headers.get("Retry-After");
    body = parseObject(await res.text());
  } catch (err) {
    console.error("google token endpoint is unreachable", err instanceof Error ? err.name : "unknown");
    throw new ApiError(502, "UPSTREAM_ERROR", "google token endpoint is unreachable");
  }

  if (status === 200) return parseTokens(body);
  if (status === 400 && body.error === "invalid_grant") return null;

  const reason = typeof body.error === "string" && /^[a-z_]{1,40}$/.test(body.error) ? body.error : "unknown";
  console.error("google token endpoint returned an error", { status, reason });
  if (status === 429) {
    const seconds = /^\d{1,5}$/.test(retryAfter ?? "") ? Number(retryAfter) : DEFAULT_RETRY_AFTER_SECONDS;
    throw new ApiError(429, "RATE_LIMITED", "google rate limit exceeded", { retryAfterSeconds: seconds });
  }
  if (status >= 500) throw new ApiError(502, "UPSTREAM_ERROR", "google token endpoint failed");
  // invalid_client など。やり直しても直らない BFF の設定まちがいなので 500 にする
  throw new Error(`google token endpoint rejected the BFF: ${status} ${reason}`);
}

function parseTokens(body: Record<string, unknown>): GoogleTokens {
  const { access_token, expires_in, refresh_token, scope, id_token } = body;
  if (typeof access_token !== "string" || access_token === "" || typeof expires_in !== "number") {
    throw new ApiError(502, "UPSTREAM_ERROR", "google token response is malformed");
  }
  return {
    accessToken: access_token,
    expiresInSeconds: expires_in,
    refreshToken: typeof refresh_token === "string" && refresh_token !== "" ? refresh_token : null,
    scopes: new Set(typeof scope === "string" ? scope.split(" ") : []),
    idToken: typeof id_token === "string" ? id_token : null,
  };
}

/**
 * id_token から利用者を取り出す。
 *
 * Google のトークンのエンドポイントから TLS で直接受け取ったものだけを渡すこと。間に誰も入らないので、
 * 署名は確かめなくてよいと Google の文書にある。発行者・宛先・期限は確かめる。
 */
export function parseIdToken(env: Env, idToken: string | null, now: number): GoogleUser {
  const claims = decodeJwtPayload(idToken ?? "");
  const { iss, aud, exp, sub, email, name, picture } = claims;
  const valid =
    (iss === "https://accounts.google.com" || iss === "accounts.google.com") &&
    aud === env.GOOGLE_OAUTH_CLIENT_ID &&
    typeof exp === "number" &&
    exp * 1000 > now;
  // openid と email のスコープを付け忘れたアプリの不具合か、Google の側の異常。利用者には直せない
  if (!valid || typeof sub !== "string" || sub === "" || typeof email !== "string" || email === "") {
    throw new Error("google id_token is missing or invalid (the app must request openid and email scopes)");
  }
  return {
    id: sub,
    email,
    name: typeof name === "string" ? name : null,
    pictureUrl: typeof picture === "string" ? picture : null,
  };
}

function decodeJwtPayload(jwt: string): Record<string, unknown> {
  const payload = jwt.split(".")[1] ?? "";
  try {
    const binary = atob(payload.replaceAll("-", "+").replaceAll("_", "/"));
    return parseObject(new TextDecoder().decode(Uint8Array.from(binary, (c) => c.charCodeAt(0))));
  } catch {
    return {};
  }
}

/** JSON のオブジェクトでなければ空にする。 */
function parseObject(text: string): Record<string, unknown> {
  try {
    const value: unknown = JSON.parse(text);
    return value !== null && typeof value === "object" && !Array.isArray(value)
      ? (value as Record<string, unknown>)
      : {};
  } catch {
    return {};
  }
}
