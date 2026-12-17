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
};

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
  return c.json(body, status);
}
