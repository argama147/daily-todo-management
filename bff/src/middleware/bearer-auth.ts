import { createMiddleware } from "hono/factory";
import type { AppEnv } from "../app";
import { findByAccessToken } from "../auth/sessions";
import type { Clock } from "../clock";
import { errorResponse } from "../errors";

const BEARER_PATTERN = /^Bearer +(\S+)$/i;

/**
 * Authorization: Bearer の accessToken を確かめ、c.get("session") にセッションを入れる（D2、D10）。
 * ない・形が違う・期限切れ・不正は、どれも 401 UNAUTHENTICATED。理由は message（ログ用）だけで分ける。
 */
export const bearerAuth = (now: Clock) =>
  createMiddleware<AppEnv>(async (c, next) => {
    const accessToken = BEARER_PATTERN.exec(c.req.header("Authorization") ?? "")?.[1];
    if (accessToken === undefined) {
      return errorResponse(c, 401, "UNAUTHENTICATED", "bearer access token is required");
    }
    const result = await findByAccessToken(c.env.DB, accessToken, now());
    if (result.status !== "valid") {
      const message = result.status === "expired" ? "access token is expired" : "access token is invalid";
      return errorResponse(c, 401, "UNAUTHENTICATED", message);
    }
    c.set("session", result.session);
    await next();
  });
