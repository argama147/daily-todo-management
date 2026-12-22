import type { Handler } from "hono";
import type { AppEnv } from "../app";
import type { Clock } from "../clock";
import { errorResponse } from "../errors";
import type { components } from "../generated/openapi";
import { deleteSession, refreshSession } from "./sessions";

type ParsedRefresh =
  | { ok: true; value: components["schemas"]["AuthRefreshRequest"] }
  | { ok: false; field: string | null; message: string };

/** 契約の AuthRefreshRequest（refreshToken だけの JSON）に合うかを確かめる。 */
function parseRefreshRequest(body: unknown): ParsedRefresh {
  if (body === null || typeof body !== "object" || Array.isArray(body)) {
    return { ok: false, field: null, message: "body must be a JSON object" };
  }
  const { refreshToken, ...rest } = body as Record<string, unknown>;
  if (typeof refreshToken !== "string" || refreshToken === "") {
    return { ok: false, field: "refreshToken", message: "refreshToken must be a non-empty string" };
  }
  const unknownKey = Object.keys(rest)[0];
  if (unknownKey !== undefined) {
    return { ok: false, field: unknownKey, message: "unknown property" };
  }
  return { ok: true, value: { refreshToken } };
}

/** A2 POST /api/v1/auth/refresh */
export const authRefresh =
  (now: Clock): Handler<AppEnv> =>
  async (c) => {
    // JSON として読めないボディは undefined にして、下の確認で 400 にする
    const body: unknown = await c.req.json().catch(() => undefined);
    const parsed = parseRefreshRequest(body);
    if (!parsed.ok) {
      return errorResponse(c, 400, "INVALID_ARGUMENT", parsed.message, { field: parsed.field });
    }
    const tokens = await refreshSession(c.env.DB, parsed.value.refreshToken, now());
    if (tokens === null) {
      return errorResponse(c, 401, "SESSION_EXPIRED", "refresh token is invalid");
    }
    c.header("Cache-Control", "no-store");
    return c.json(tokens, 200);
  };

/** A3 POST /api/v1/auth/signout */
export const authSignout = (): Handler<AppEnv> => async (c) => {
  await deleteSession(c.env.DB, c.get("session").id);
  return c.body(null, 204);
};
