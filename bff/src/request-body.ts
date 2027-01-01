import type { Context } from "hono";
import { ApiError } from "./errors";

export type JsonBody = Readonly<Record<string, unknown>>;

export const invalidArgument = (message: string, field: string | null) =>
  new ApiError(400, "INVALID_ARGUMENT", message, { field });

/** ボディを JSON のオブジェクトとして読む。契約にない項目があれば 400。 */
export async function readBody(c: Context, keys: readonly string[]): Promise<JsonBody> {
  const body: unknown = await c.req.json().catch(() => undefined);
  if (body === null || typeof body !== "object" || Array.isArray(body)) {
    throw invalidArgument("body must be a JSON object", null);
  }
  const unknownKey = Object.keys(body).find((key) => !keys.includes(key));
  if (unknownKey !== undefined) throw invalidArgument("unknown property", unknownKey);
  return body as JsonBody;
}

export function requiredString(body: JsonBody, key: string): string {
  const value = body[key];
  if (value === undefined) throw invalidArgument(`${key} is required`, key);
  if (typeof value !== "string" || value === "") throw invalidArgument(`${key} must be a non-empty string`, key);
  return value;
}
