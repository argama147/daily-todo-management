// Google のトークンのエンドポイントの代わり。値はどれも見本で、本物の Google には接続しない。
import { expect, vi } from "vitest";
import { USER_ID } from "./db";

export const CLIENT_ID = "test-client-id";
export const FULL_SCOPE = "openid email profile https://www.googleapis.com/auth/tasks";

const base64url = (value: unknown) =>
  btoa(String.fromCharCode(...new TextEncoder().encode(JSON.stringify(value))))
    .replaceAll("+", "-")
    .replaceAll("/", "_")
    .replaceAll("=", "");

export const idToken = (claims: Record<string, unknown> = {}) =>
  [
    base64url({ alg: "RS256" }),
    base64url({
      iss: "https://accounts.google.com",
      aud: CLIENT_ID,
      exp: 4_102_444_800, // 2100年
      sub: USER_ID,
      email: "user@example.com",
      name: "アーガマ",
      ...claims,
    }),
    "signature",
  ].join(".");

export const googleTokens = (overrides: Record<string, unknown> = {}) =>
  Response.json({
    access_token: "ya29.example_access",
    expires_in: 3599,
    refresh_token: "1//example_refresh",
    scope: FULL_SCOPE,
    token_type: "Bearer",
    id_token: idToken(),
    ...overrides,
  });

export const googleError = (status: number, error: string, headers: Record<string, string> = {}) =>
  Response.json({ error, error_description: "description that must not be logged" }, { status, headers });

/** 送られたフォームを受け取って応答を返す。戻り値の requests に、届いたフォームが順に入る。 */
export function mockGoogle(respond: (form: URLSearchParams) => Response | Promise<Response>) {
  const requests: Record<string, string>[] = [];
  vi.spyOn(globalThis, "fetch").mockImplementation(async (input, init) => {
    const request = new Request(input, init);
    expect(request.url).toBe("https://oauth2.googleapis.com/token");
    expect(request.method).toBe("POST");
    expect(request.headers.get("Content-Type")).toContain("application/x-www-form-urlencoded");
    const form = new URLSearchParams(await request.text());
    requests.push(Object.fromEntries(form));
    return respond(form);
  });
  return requests;
}
