// Google サインイン（B2）: A1 の分岐、トークンの暗号化と更新、許可がなくなったとき。
// Google の応答は test/google.ts の代わりのもので、本物の Google とのやり取りは確かめていない。
import { env } from "cloudflare:workers";
import { afterEach, beforeEach, describe, expect, it, type MockInstance, vi } from "vitest";
import { createApp } from "../src/app";
import { type Session, type SessionTokens } from "../src/auth/sessions";
import type { components } from "../src/generated/openapi";
import { getGoogleAccessToken } from "../src/google/accounts";
import { TokenCipher } from "../src/google/encryption";
import { findOperation, validateResponse } from "./contract";
import { clearDb, count, USER_ID } from "./db";
import { googleError, googleTokens, idToken, mockGoogle } from "./google";

const SECOND = 1000;
const MINUTE = 60 * SECOND;
const DAY = 24 * 60 * MINUTE;
const START = Date.parse("2026-12-23T00:00:00Z");

let now = START;
let logs: MockInstance[] = [];
const app = createApp({ now: () => now });

beforeEach(async () => {
  now = START;
  await clearDb();
  logs = [
    vi.spyOn(console, "error").mockImplementation(() => {}),
    vi.spyOn(console, "warn").mockImplementation(() => {}),
  ];
});
afterEach(() => vi.restoreAllMocks());

async function post(path: string, body: unknown, bindings: Env = env) {
  const res = await app.request(
    path,
    {
      method: "POST",
      headers: { "X-App-Version": "1.0.0+1", "Content-Type": "application/json" },
      body: typeof body === "string" ? body : JSON.stringify(body),
    },
    bindings,
  );
  return { status: res.status, headers: Object.fromEntries(res.headers), body: (await res.json()) as unknown };
}

const signIn = (bindings?: Env) =>
  post("/api/v1/auth/google", { serverAuthCode: "4/0Aexample_server_auth_code", platform: "android" }, bindings);

async function signInOk(): Promise<components["schemas"]["AuthSession"]> {
  const res = await signIn();
  expect(res.status).toBe(200);
  expect(validateResponse(findOperation("authGoogle"), res)).toEqual([]);
  return res.body as components["schemas"]["AuthSession"];
}

const signOut = (s: SessionTokens) =>
  app.request(
    "/api/v1/auth/signout",
    { method: "POST", headers: { "X-App-Version": "1.0.0+1", Authorization: `Bearer ${s.accessToken}` } },
    env,
  );

function expectError(res: Awaited<ReturnType<typeof post>>, status: number, code: string, field: string | null = null) {
  expect(res.status).toBe(status);
  expect(res.body).toMatchObject({ error: { code, field } });
  expect(validateResponse(findOperation("authGoogle"), res)).toEqual([]);
}

const account = () => env.DB.prepare("SELECT * FROM google_accounts").first<Record<string, unknown>>();

async function session(): Promise<Session> {
  const id = await env.DB.prepare("SELECT id FROM sessions ORDER BY rowid DESC").first<string>("id");
  return { id: id ?? "", userId: USER_ID };
}

describe("A1 サインイン", () => {
  it("コードを Google に渡して、セッションと利用者を返す", async () => {
    const requests = mockGoogle(() => googleTokens({ id_token: idToken({ picture: "https://example.com/p.png" }) }));
    const res = await signInOk();
    expect(requests).toEqual([
      {
        client_id: "test-client-id",
        client_secret: "test-client-secret",
        grant_type: "authorization_code",
        code: "4/0Aexample_server_auth_code",
        redirect_uri: "",
      },
    ]);
    expect(res.accessTokenExpiresAt).toBe("2026-12-23T00:15:00.000Z");
    expect(res.user).toEqual({
      id: USER_ID,
      email: "user@example.com",
      name: "アーガマ",
      pictureUrl: "https://example.com/p.png",
    });
    // 返したトークンで、そのままサインアウトまでできる
    expect((await signOut(res)).status).toBe(204);
  });

  it("応答をキャッシュさせず、Google のトークンを端末に返さない", async () => {
    mockGoogle(() => googleTokens());
    const res = await signIn();
    expect(res.headers["cache-control"]).toBe("no-store");
    expect(JSON.stringify(res)).not.toMatch(/ya29|1\/\/example/);
  });

  it("名前と写真がなければ null にする", async () => {
    mockGoogle(() => googleTokens({ id_token: idToken({ name: undefined }) }));
    expect((await signInOk()).user).toMatchObject({ name: null, pictureUrl: null });
  });

  it.each([
    ["JSON ではない", "{", null],
    ["オブジェクトではない", "[]", null],
    ["serverAuthCode が空", { serverAuthCode: "", platform: "android" }, "serverAuthCode"],
    ["serverAuthCode が文字列ではない", { serverAuthCode: 1, platform: "android" }, "serverAuthCode"],
    ["platform がない", { serverAuthCode: "x" }, "platform"],
    ["知らない platform", { serverAuthCode: "x", platform: "ios" }, "platform"],
    ["契約にない項目がある", { serverAuthCode: "x", platform: "android", extra: 1 }, "extra"],
  ])("%s と 400 INVALID_ARGUMENT で、Google は呼ばない", async (_name, body, field) => {
    const requests = mockGoogle(() => googleTokens());
    expectError(await post("/api/v1/auth/google", body), 400, "INVALID_ARGUMENT", field);
    expect(requests).toEqual([]);
  });

  it.each([
    ["コードが使えない", () => googleError(400, "invalid_grant"), 401, "AUTH_CODE_INVALID"],
    ["tasks の許可がない", () => googleTokens({ scope: "openid email" }), 403, "SCOPE_MISSING"],
    [
      "名前が似ているだけの別の許可しかない",
      () => googleTokens({ scope: "openid https://www.googleapis.com/auth/tasks.readonly" }),
      403,
      "SCOPE_MISSING",
    ],
    ["Google が 5xx", () => googleError(503, "backend_error"), 502, "UPSTREAM_ERROR"],
    ["Google の応答が JSON ではない", () => new Response("<html>"), 502, "UPSTREAM_ERROR"],
    ["Google につながらない", () => Promise.reject(new TypeError("network")), 502, "UPSTREAM_ERROR"],
    ["BFF のクライアントの設定が違う", () => googleError(401, "invalid_client"), 500, "INTERNAL"],
    ["id_token がない", () => googleTokens({ id_token: undefined }), 500, "INTERNAL"],
    ["id_token が壊れている", () => googleTokens({ id_token: "a.%%%.c" }), 500, "INTERNAL"],
    ["別のアプリ向けの id_token", () => googleTokens({ id_token: idToken({ aud: "other" }) }), 500, "INTERNAL"],
    ["別の発行者の id_token", () => googleTokens({ id_token: idToken({ iss: "https://evil.example" }) }), 500, "INTERNAL"],
    ["期限切れの id_token", () => googleTokens({ id_token: idToken({ exp: START / 1000 }) }), 500, "INTERNAL"],
    ["email がない id_token", () => googleTokens({ id_token: idToken({ email: undefined }) }), 500, "INTERNAL"],
  ] as const)("%s と、契約どおりのエラーを返して何も保存しない", async (_name, respond, status, code) => {
    mockGoogle(respond);
    expectError(await signIn(), status, code);
    expect(await count("google_accounts")).toBe(0);
    expect(await count("sessions")).toBe(0);
  });

  it.each([
    ["Google の Retry-After を伝える", { "Retry-After": "7" }, "7"],
    ["なければ30秒", {}, "30"],
    ["数字でなければ30秒", { "Retry-After": "Wed, 23 Dec 2026 00:00:00 GMT" }, "30"],
  ])("回数制限は 429 RATE_LIMITED: %s", async (_name, headers, expected) => {
    mockGoogle(() => googleError(429, "rate_limit_exceeded", headers));
    const res = await signIn();
    expectError(res, 429, "RATE_LIMITED");
    expect(res.headers["retry-after"]).toBe(expected);
  });

  it.each(["GOOGLE_OAUTH_CLIENT_ID", "GOOGLE_OAUTH_CLIENT_SECRET", "GOOGLE_TOKEN_ENCRYPTION_KEY_V1"] as const)(
    "%s がなければ 500 で、何も保存しない",
    async (name) => {
      mockGoogle(() => googleTokens());
      expectError(await signIn({ ...env, [name]: "" }), 500, "INTERNAL");
      expect(await count("google_accounts")).toBe(0);
    },
  );

  it("失敗しても、コード・トークン・秘密の値・Google の説明文をログに出さない", async () => {
    for (const respond of [
      () => googleError(503, "backend_error"),
      () => googleError(401, "invalid_client"),
      () => googleError(400, "secret value 1//example"),
      () => googleTokens({ id_token: undefined }),
      () => Promise.reject(new Error("4/0Aexample_server_auth_code")),
    ]) {
      mockGoogle(respond);
      await signIn();
    }
    const dump = logs.flatMap((l) => l.mock.calls.flat()).map((v) => (v instanceof Error ? `${v.message} ${v.stack}` : JSON.stringify(v)));
    expect(dump.length).toBeGreaterThanOrEqual(5);
    expect(dump.join("\n")).not.toMatch(/4\/0A|ya29|1\/\/|test-client-secret|must not be logged/);
  });
});

describe("Google が refresh_token を返さなかったとき", () => {
  it("初めての利用者なら 401 REAUTH_REQUIRED で、何も保存しない", async () => {
    mockGoogle(() => googleTokens({ refresh_token: undefined }));
    expectError(await signIn(), 401, "REAUTH_REQUIRED");
    expect(await count("google_accounts")).toBe(0);
  });

  it("最後の端末でサインアウトした後も同じで、許可画面を出し直せばサインインできる", async () => {
    mockGoogle(() => googleTokens());
    await signOut(await signInOk());
    mockGoogle(() => googleTokens({ refresh_token: undefined }));
    expectError(await signIn(), 401, "REAUTH_REQUIRED");
    mockGoogle(() => googleTokens({ refresh_token: "1//after_consent" }));
    await signInOk();
  });

  it("ほかの端末が残っていれば、保存したものが使えるかを確かめて2台目もサインインできる", async () => {
    mockGoogle(() => googleTokens());
    await signInOk();
    const requests = mockGoogle((form) =>
      form.get("grant_type") === "refresh_token"
        ? googleTokens({ access_token: "ya29.second", refresh_token: undefined })
        : googleTokens({ refresh_token: undefined }),
    );
    await signInOk();
    expect(requests[1]).toMatchObject({ grant_type: "refresh_token", refresh_token: "1//example_refresh" });
    expect(await count("sessions")).toBe(2);
    expect(await getGoogleAccessToken(env, await session(), now)).toBe("ya29.second");
  });

  it("保存したものが失効していたら 401 REAUTH_REQUIRED。使えないセッションは作らない", async () => {
    mockGoogle(() => googleTokens());
    const phone = await signInOk();
    mockGoogle((form) =>
      form.get("grant_type") === "refresh_token"
        ? googleError(400, "invalid_grant")
        : googleTokens({ refresh_token: undefined }),
    );
    expectError(await signIn(), 401, "REAUTH_REQUIRED");
    expect(await count("sessions")).toBe(1);
    // もう1台も、次の更新で同じ答えになる
    expect(await post("/api/v1/auth/refresh", { refreshToken: phone.refreshToken })).toMatchObject({
      status: 401,
      body: { error: { code: "REAUTH_REQUIRED" } },
    });
  });

  it("確かめている間に最後の端末がサインアウトしたら 401 REAUTH_REQUIRED", async () => {
    mockGoogle(() => googleTokens());
    const phone = await signInOk();
    mockGoogle(async (form) => {
      if (form.get("grant_type") === "refresh_token") await signOut(phone);
      return googleTokens({ refresh_token: undefined });
    });
    expectError(await signIn(), 401, "REAUTH_REQUIRED");
    expect(await count("google_accounts")).toBe(0);
    expect(await count("sessions")).toBe(0);
  });
});

describe("Google のトークンの保管（N4）", () => {
  it("D1 には暗号文だけを置き、同じ値でも毎回違う暗号文になる", async () => {
    mockGoogle(() => googleTokens());
    await signInOk();
    const first = await account();
    await signInOk();
    const second = await account();
    expect(JSON.stringify([first, second])).not.toMatch(/ya29|1\/\/example/);
    expect(first?.encryption_key_version).toBe(1);
    expect(second?.refresh_token_ciphertext).not.toBe(first?.refresh_token_ciphertext);
    expect(await count("google_accounts")).toBe(1);
  });

  it("利用者・トークンの種類・鍵・暗号文のどれかが違うと復号できない", async () => {
    const cipher = await TokenCipher.create(env);
    const encrypted = await cipher.encrypt("1//日本語も通る", "user-a", "refresh");
    expect(await cipher.decrypt(encrypted, "user-a", "refresh")).toBe("1//日本語も通る");
    await expect(cipher.decrypt(encrypted, "user-b", "refresh")).rejects.toThrow();
    await expect(cipher.decrypt(encrypted, "user-a", "access")).rejects.toThrow();
    await expect(
      cipher.decrypt({ ...encrypted, ciphertext: btoa("x".repeat(40)) }, "user-a", "refresh"),
    ).rejects.toThrow();
    const other = await TokenCipher.create({
      ...env,
      GOOGLE_TOKEN_ENCRYPTION_KEY_V1: btoa("b".repeat(32)),
    });
    await expect(other.decrypt(encrypted, "user-a", "refresh")).rejects.toThrow();
  });

  it.each([
    ["空", "", 1],
    ["base64 ではない", "%%%", 1],
    ["短い", btoa("short-key"), 1],
    ["用意していない版", btoa("a".repeat(32)), 2],
  ])("鍵が%sなら使わず、値をエラーに出さない", async (_name, key, version) => {
    const error = await TokenCipher.create({ ...env, GOOGLE_TOKEN_ENCRYPTION_KEY_V1: key }, version).catch(
      (e: unknown) => e as Error,
    );
    expect(error).toBeInstanceOf(Error);
    if (key !== "") expect((error as Error).message).not.toContain(key);
  });
});

describe("Google の access_token の更新（B3 から使う）", () => {
  beforeEach(async () => {
    mockGoogle(() => googleTokens());
    await signInOk();
  });

  it("期限の60秒前までは保存したものを使い、過ぎたら取り直して保存する", async () => {
    const s = await session();
    const requests = mockGoogle(() => googleTokens({ access_token: "ya29.renewed", refresh_token: undefined }));
    now = START + 3599 * SECOND - 61 * SECOND;
    expect(await getGoogleAccessToken(env, s, now)).toBe("ya29.example_access");
    expect(requests).toEqual([]);
    now += SECOND;
    expect(await getGoogleAccessToken(env, s, now)).toBe("ya29.renewed");
    expect(await getGoogleAccessToken(env, s, now)).toBe("ya29.renewed");
    expect(requests).toEqual([
      {
        client_id: "test-client-id",
        client_secret: "test-client-secret",
        grant_type: "refresh_token",
        refresh_token: "1//example_refresh",
      },
    ]);
  });

  it("forceRefresh なら期限内でも取り直す", async () => {
    mockGoogle(() => googleTokens({ access_token: "ya29.forced" }));
    expect(await getGoogleAccessToken(env, await session(), now, { forceRefresh: true })).toBe("ya29.forced");
  });

  it("Google が新しい refresh_token を返したら、次からそれを使う", async () => {
    const s = await session();
    const requests = mockGoogle(() => googleTokens({ refresh_token: "1//rotated" }));
    await getGoogleAccessToken(env, s, now, { forceRefresh: true });
    await getGoogleAccessToken(env, s, now, { forceRefresh: true });
    expect(requests.map((r) => r.refresh_token)).toEqual(["1//example_refresh", "1//rotated"]);
  });

  it("許可が取り消されていたら REAUTH_REQUIRED。最後の端末なら保存したものも消す", async () => {
    mockGoogle(() => googleError(400, "invalid_grant"));
    await expect(getGoogleAccessToken(env, await session(), now, { forceRefresh: true })).rejects.toMatchObject({
      status: 401,
      code: "REAUTH_REQUIRED",
    });
    expect(await count("sessions")).toBe(0);
    expect(await count("google_accounts")).toBe(0);
  });

  it("ほかの端末が残っていれば、使えなくなった暗号文だけを消し、Google にはもう聞かない", async () => {
    const phone = await session();
    mockGoogle(() => googleTokens());
    await signInOk();
    const tablet = await session();
    const requests = mockGoogle(() => googleError(400, "invalid_grant"));
    await expect(getGoogleAccessToken(env, phone, now, { forceRefresh: true })).rejects.toThrow();
    expect(await account()).toMatchObject({
      refresh_token_ciphertext: "",
      access_token_ciphertext: null,
      reauth_required_at: now,
    });
    await expect(getGoogleAccessToken(env, tablet, now)).rejects.toMatchObject({ code: "REAUTH_REQUIRED" });
    expect(requests).toHaveLength(1);
  });

  it("どれか1台がサインインし直すと、ほかの端末もまた使える", async () => {
    const phone = await session();
    mockGoogle(() => googleTokens());
    const tablet = await signInOk();
    mockGoogle(() => googleError(400, "invalid_grant"));
    await expect(getGoogleAccessToken(env, phone, now, { forceRefresh: true })).rejects.toThrow();
    mockGoogle(() => googleTokens({ access_token: "ya29.again" }));
    await signInOk();
    expect((await post("/api/v1/auth/refresh", { refreshToken: tablet.refreshToken })).status).toBe(200);
    expect(await getGoogleAccessToken(env, await session(), now)).toBe("ya29.again");
  });

  it("古い refresh_token が断られる間にサインインし直していたら、新しいほうを消さずに使う", async () => {
    const s = await session();
    let first = true;
    mockGoogle(async (form) => {
      if (form.get("grant_type") === "authorization_code") return googleTokens({ refresh_token: "1//new" });
      if (!first) return googleTokens({ access_token: `ya29.by_${form.get("refresh_token")?.slice(3)}` });
      first = false;
      await signInOk();
      return googleError(400, "invalid_grant");
    });
    expect(await getGoogleAccessToken(env, s, now, { forceRefresh: true })).toBe("ya29.by_new");
    expect(await count("sessions")).toBe(2);
  });

  it("Google の一時的な失敗では、セッションも保存したものも消さない", async () => {
    mockGoogle(() => googleError(500, "internal_failure"));
    await expect(getGoogleAccessToken(env, await session(), now, { forceRefresh: true })).rejects.toMatchObject({
      status: 502,
      code: "UPSTREAM_ERROR",
    });
    expect(await count("sessions")).toBe(1);
    expect((await account())?.reauth_required_at).toBeNull();
  });

  it("鍵の設定まちがいでも、セッションも保存したものも消さない", async () => {
    const wrong = { ...env, GOOGLE_TOKEN_ENCRYPTION_KEY_V1: btoa("b".repeat(32)) };
    await expect(getGoogleAccessToken(wrong, await session(), now)).rejects.toThrow();
    await expect(getGoogleAccessToken(wrong, await session(), now, { forceRefresh: true })).rejects.toThrow();
    expect(await count("sessions")).toBe(1);
    expect(await getGoogleAccessToken(env, await session(), now)).toBe("ya29.example_access");
  });

  it("90日使わなかった後のサインインは、受け取ったばかりのトークンを消さない", async () => {
    now += 90 * DAY;
    mockGoogle(() => googleTokens({ access_token: "ya29.back" }));
    await signInOk();
    expect(await count("sessions")).toBe(1);
    expect(await getGoogleAccessToken(env, await session(), now)).toBe("ya29.back");
  });
});
