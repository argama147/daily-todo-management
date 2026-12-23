import type { Context, Handler } from "hono";
import type { AppEnv } from "../app";
import type { Clock } from "../clock";
import { ApiError } from "../errors";
import type { components } from "../generated/openapi";
import { reauthRequired, refreshStoredTokens, saveAccountStatement } from "../google/accounts";
import { exchangeAuthCode, parseIdToken, TASKS_SCOPE } from "../google/oauth";
import { createSession, deleteSession, refreshSession } from "./sessions";

type Schemas = components["schemas"];

const invalidArgument = (message: string, field: string | null) =>
  new ApiError(400, "INVALID_ARGUMENT", message, { field });

/** ボディを JSON のオブジェクトとして読む。契約にない項目があれば 400。 */
async function readBody(c: Context<AppEnv>, keys: readonly string[]): Promise<Record<string, unknown>> {
  const body: unknown = await c.req.json().catch(() => undefined);
  if (body === null || typeof body !== "object" || Array.isArray(body)) {
    throw invalidArgument("body must be a JSON object", null);
  }
  const unknownKey = Object.keys(body).find((key) => !keys.includes(key));
  if (unknownKey !== undefined) throw invalidArgument("unknown property", unknownKey);
  return body as Record<string, unknown>;
}

function requiredString(body: Record<string, unknown>, key: string): string {
  const value = body[key];
  if (value === undefined) throw invalidArgument(`${key} is required`, key);
  if (typeof value !== "string" || value === "") throw invalidArgument(`${key} must be a non-empty string`, key);
  return value;
}

/** A1 POST /api/v1/auth/google */
export const authGoogle =
  (now: Clock): Handler<AppEnv> =>
  async (c) => {
    const body = await readBody(c, ["serverAuthCode", "platform"]);
    const serverAuthCode = requiredString(body, "serverAuthCode");
    const platform = requiredString(body, "platform");
    if (platform !== "android") throw invalidArgument("platform must be android", "platform");

    const tokens = await exchangeAuthCode(c.env, serverAuthCode);
    if (tokens === null) throw new ApiError(401, "AUTH_CODE_INVALID", "authorization code exchange failed");
    if (!tokens.scopes.has(TASKS_SCOPE)) throw new ApiError(403, "SCOPE_MISSING", "tasks scope was not granted");
    const user = parseIdToken(c.env, tokens.idToken, now());

    // Google が refresh_token を返すのは、最初に許可したときと、許可画面を出し直したときだけ。
    // 返らなければ、ほかの端末のサインインで保存したものが今も使えるかを確かめて、それを使う。
    const { refreshToken } = tokens;
    const saveAccount =
      refreshToken === null ? null : await saveAccountStatement(c.env, user.id, { ...tokens, refreshToken }, now());
    if (saveAccount === null && (await refreshStoredTokens(c.env, user.id, now())) === null) throw reauthRequired();

    const session = await createSession(c.env.DB, { userId: user.id, platform, saveAccount }, now());
    if (session === null) throw reauthRequired();

    c.header("Cache-Control", "no-store");
    return c.json({ ...session, user } satisfies Schemas["AuthSession"], 200);
  };

/** A2 POST /api/v1/auth/refresh */
export const authRefresh =
  (now: Clock): Handler<AppEnv> =>
  async (c) => {
    const refreshToken = requiredString(await readBody(c, ["refreshToken"]), "refreshToken");
    const result = await refreshSession(c.env.DB, refreshToken, now());
    if (result.status === "reauth_required") throw reauthRequired();
    if (result.status === "expired") throw new ApiError(401, "SESSION_EXPIRED", "refresh token is invalid");
    c.header("Cache-Control", "no-store");
    return c.json(result.tokens satisfies Schemas["SessionTokens"], 200);
  };

/** A3 POST /api/v1/auth/signout */
export const authSignout =
  (now: Clock): Handler<AppEnv> =>
  async (c) => {
    await deleteSession(c.env.DB, c.get("session").id, now());
    return c.body(null, 204);
  };
