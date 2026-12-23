import { ApiError } from "../errors";

/** Google が 429 に Retry-After を付けなかったときに、端末へ伝える秒数。 */
const DEFAULT_RETRY_AFTER_SECONDS = 30;

/** Google の回数制限に当たったときのエラー。Google の Retry-After（秒数の形だけ）をそのまま端末へ伝える。 */
export function rateLimited(retryAfter: string | null): ApiError {
  const seconds = /^\d{1,5}$/.test(retryAfter ?? "") ? Number(retryAfter) : DEFAULT_RETRY_AFTER_SECONDS;
  return new ApiError(429, "RATE_LIMITED", "google rate limit exceeded", { retryAfterSeconds: seconds });
}

/** JSON のオブジェクトでなければ null。 */
export function parseObject(text: string): Record<string, unknown> | null {
  try {
    return asObject(JSON.parse(text));
  } catch {
    return null;
  }
}

export const asObject = (value: unknown): Record<string, unknown> | null =>
  value !== null && typeof value === "object" && !Array.isArray(value) ? (value as Record<string, unknown>) : null;
