import type { Context } from "hono";
import type { ContentfulStatusCode } from "hono/utils/http-status";
import type { components } from "./generated/openapi";

export type ErrorCode = components["schemas"]["ErrorCode"];
export type ErrorResponse = components["schemas"]["ErrorResponse"];

/** やり直してよいエラー（api-contract.md「エラーの形」）。 */
const RETRYABLE_CODES: ReadonlySet<ErrorCode> = new Set<ErrorCode>([
  "RATE_LIMITED",
  "UPSTREAM_ERROR",
  "UNAVAILABLE",
]);

export type AppErrorOptions = {
  /** INVALID_ARGUMENT のときの項目名。ほかは null。 */
  field?: string | null;
  /** RATE_LIMITED のときに Retry-After ヘッダーで伝える秒数。 */
  retryAfterSeconds?: number;
};

/** 契約どおりのエラーで要求を終わらせる例外。app.ts の onError が errorResponse に変える。 */
export class ApiError extends Error {
  override readonly name = "ApiError";

  constructor(
    readonly status: ContentfulStatusCode,
    readonly code: ErrorCode,
    message: string,
    readonly options: AppErrorOptions = {},
  ) {
    super(message);
  }
}

/**
 * 契約どおりの形（ErrorResponse）でエラーを返す。
 * requestId は request-id ミドルウェアが付けた X-Request-Id と同じ値にする。
 */
export function errorResponse(
  c: Context,
  status: ContentfulStatusCode,
  code: ErrorCode,
  message: string,
  options: AppErrorOptions = {},
): Response {
  const requestId = c.get("requestId");
  const body: ErrorResponse = {
    error: {
      code,
      message,
      field: options.field ?? null,
      retryable: RETRYABLE_CODES.has(code),
      requestId,
    },
  };
  if (options.retryAfterSeconds !== undefined) c.header("Retry-After", String(options.retryAfterSeconds));
  return c.json(body, status);
}
