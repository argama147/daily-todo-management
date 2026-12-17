import { createMiddleware } from "hono/factory";

export const REQUEST_ID_HEADER = "X-Request-Id";

/**
 * すべての応答に X-Request-Id を付ける。値は BFF が要求ごとに作り、端末から来た値は使わない。
 * エラーの requestId にも同じ値を入れる（errors.ts）。
 */
export const requestId = (generate: () => string = () => crypto.randomUUID()) =>
  createMiddleware(async (c, next) => {
    const id = generate();
    c.set("requestId", id);
    c.header(REQUEST_ID_HEADER, id);
    await next();
  });
