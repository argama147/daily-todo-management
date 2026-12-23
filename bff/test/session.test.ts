// セッションの土台（B1）: 15分・90日の期限、refreshToken の入れ替わり、60秒の猶予、サインアウト。
// 時刻は createApp に渡す時計で進める。
import { env } from "cloudflare:workers";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { createApp } from "../src/app";
import { createSession, type SessionTokens } from "../src/auth/sessions";
import { ROUTES } from "../src/routes";
import { findOperation, openapi, validateResponse } from "./contract";
import { count, markReauthRequired, resetDb, saveDummyAccount, USER_ID } from "./db";

const SECOND = 1000;
const MINUTE = 60 * SECOND;
const DAY = 24 * 60 * MINUTE;
const START = Date.parse("2026-12-23T00:00:00Z");

let now = START;
const app = createApp({ now: () => now });

beforeEach(async () => {
  now = START;
  await resetDb();
});

async function signIn(): Promise<SessionTokens> {
  const tokens = await createSession(
    env.DB,
    { userId: USER_ID, platform: "android", saveAccount: saveDummyAccount() },
    now,
  );
  if (tokens === null) throw new Error("session was not created");
  return tokens;
}

async function call(method: string, path: string, init: { bearer?: string; authorization?: string; body?: string } = {}) {
  const headers = new Headers({ "X-App-Version": "1.0.0+1" });
  const authorization = init.authorization ?? (init.bearer === undefined ? undefined : `Bearer ${init.bearer}`);
  if (authorization !== undefined) headers.set("Authorization", authorization);
  if (init.body !== undefined) headers.set("Content-Type", "application/json");
  const res = await app.request(path, { method, headers, ...(init.body === undefined ? {} : { body: init.body }) }, env);
  const text = await res.text();
  return {
    status: res.status,
    headers: Object.fromEntries(res.headers),
    body: text === "" ? null : (JSON.parse(text) as unknown),
  };
}

const refresh = (refreshToken: string) =>
  call("POST", "/api/v1/auth/refresh", { body: JSON.stringify({ refreshToken }) });
const signOut = (accessToken: string) => call("POST", "/api/v1/auth/signout", { bearer: accessToken });

/** Bearer の確認を通ると、T1 が形の違う completedMin を 400 で断る（Google は呼ばない）。通らないと 401。 */
const isSignedIn = async (accessToken: string) =>
  (await call("GET", "/api/v1/snapshot?completedMin=x", { bearer: accessToken })).status === 400;

async function refreshOk(refreshToken: string): Promise<SessionTokens> {
  const res = await refresh(refreshToken);
  expect(res.status).toBe(200);
  expect(validateResponse(findOperation("authRefresh"), res)).toEqual([]);
  return res.body as SessionTokens;
}

function expectError(res: Awaited<ReturnType<typeof call>>, status: number, code: string, field: string | null = null) {
  expect(res.status).toBe(status);
  expect(res.body).toMatchObject({ error: { code, field, retryable: false } });
}

async function expectExpired(refreshToken: string) {
  const res = await refresh(refreshToken);
  expectError(res, 401, "SESSION_EXPIRED");
  expect(validateResponse(findOperation("authRefresh"), res)).toEqual([]);
}

describe("Bearer の確認", () => {
  it("accessToken は15分で切れる", async () => {
    const s = await signIn();
    expect(s.accessTokenExpiresAt).toBe("2026-12-23T00:15:00.000Z");
    now = START + 15 * MINUTE - 1;
    expect(await isSignedIn(s.accessToken)).toBe(true);
    now = START + 15 * MINUTE;
    const res = await call("GET", "/api/v1/lists", { bearer: s.accessToken });
    expectError(res, 401, "UNAUTHENTICATED");
    expect(validateResponse(findOperation("listTaskLists"), res)).toEqual([]);
  });

  it.each([
    ["ヘッダーがない", undefined],
    ["Bearer ではない", "Basic dXNlcjpwYXNz"],
    ["トークンが空", "Bearer "],
    ["知らないトークン", "Bearer at_unknown"],
  ])("%s と 401 UNAUTHENTICATED", async (_name, authorization) => {
    const res = await call("GET", "/api/v1/lists", authorization === undefined ? {} : { authorization });
    expectError(res, 401, "UNAUTHENTICATED");
  });

  it("refreshToken を Bearer に使えない", async () => {
    const s = await signIn();
    expect(await isSignedIn(s.refreshToken)).toBe(false);
  });

  it.each(ROUTES.map((r) => [r.operationId, r] as const))("%s: 要るかどうかが openapi.yaml と同じ", async (_id, route) => {
    const security = (findOperation(route.operationId).node.security ?? openapi.security) as unknown[];
    expect(route.auth).toBe(security.length === 0 ? "none" : "bearer");
    const res = await call(route.method, route.path.replace(/:\w+/g, "x"));
    expect(res.status === 401).toBe(route.auth === "bearer");
  });
});

describe("A2 更新", () => {
  it("新しい組を返し、どちらも使える", async () => {
    const s0 = await signIn();
    now += 20 * MINUTE;
    const s1 = await refreshOk(s0.refreshToken);
    expect(s1.accessToken).not.toBe(s0.accessToken);
    expect(s1.refreshToken).not.toBe(s0.refreshToken);
    expect(s1.accessTokenExpiresAt).toBe("2026-12-23T00:35:00.000Z");
    expect(await isSignedIn(s1.accessToken)).toBe(true);
    await refreshOk(s1.refreshToken);
  });

  it("応答をキャッシュさせない", async () => {
    const s = await signIn();
    expect((await refresh(s.refreshToken)).headers["cache-control"]).toBe("no-store");
  });

  it("更新しても、前の accessToken は自分の期限まで使える（送信中の要求を落とさない）", async () => {
    const s = await signIn();
    now += 5 * MINUTE;
    await refreshOk(s.refreshToken);
    expect(await isSignedIn(s.accessToken)).toBe(true);
    now = START + 15 * MINUTE;
    expect(await isSignedIn(s.accessToken)).toBe(false);
  });

  it("refreshToken は90日で切れる", async () => {
    const s = await signIn();
    now = START + 90 * DAY;
    await expectExpired(s.refreshToken);
  });

  it("90日より前に更新すると、そこからまた90日使える", async () => {
    const s0 = await signIn();
    now = START + 90 * DAY - 1;
    const s1 = await refreshOk(s0.refreshToken);
    now += 90 * DAY - 1;
    await refreshOk(s1.refreshToken);
  });

  it("知らない refreshToken と accessToken では更新できない", async () => {
    const s = await signIn();
    await expectExpired("rt_unknown");
    await expectExpired(s.accessToken);
  });

  it.each([
    ["ボディがない", undefined, null],
    ["JSON ではない", "{", null],
    ["オブジェクトではない", "[]", null],
    ["null", "null", null],
    ["refreshToken がない", "{}", "refreshToken"],
    ["refreshToken が空", '{"refreshToken":""}', "refreshToken"],
    ["refreshToken が文字列ではない", '{"refreshToken":1}', "refreshToken"],
    ["契約にない項目がある", '{"refreshToken":"rt_x","extra":1}', "extra"],
  ])("%s と 400 INVALID_ARGUMENT", async (_name, body, field) => {
    const res = await call("POST", "/api/v1/auth/refresh", body === undefined ? {} : { body });
    expectError(res, 400, "INVALID_ARGUMENT", field);
    expect(validateResponse(findOperation("authRefresh"), res)).toEqual([]);
  });
});

describe("使い終わった refreshToken がもう一度届いたとき（N3）", () => {
  it("60秒ちょうどまでは通し、新しい組を返す", async () => {
    const s0 = await signIn();
    const lost = await refreshOk(s0.refreshToken); // この応答が端末に届かなかったとする
    now += 60 * SECOND;
    const retried = await refreshOk(s0.refreshToken);
    expect(retried.refreshToken).not.toBe(lost.refreshToken);
    expect(await isSignedIn(retried.accessToken)).toBe(true);
    now += DAY;
    await refreshOk(retried.refreshToken);
  });

  it("60秒を過ぎたら 401 にして、その端末のセッションを切る", async () => {
    const warn = vi.spyOn(console, "warn").mockImplementation(() => {});
    const s0 = await signIn();
    const s1 = await refreshOk(s0.refreshToken);
    now += 60 * SECOND + 1;
    await expectExpired(s0.refreshToken);
    expect(await isSignedIn(s1.accessToken)).toBe(false);
    await expectExpired(s1.refreshToken);
    expect(await count("sessions")).toBe(0);
    // ログにトークンを出さない
    expect(warn).toHaveBeenCalledOnce();
    expect(JSON.stringify(warn.mock.calls)).not.toMatch(/[ar]t_/);
    warn.mockRestore();
  });

  it("切るのはその端末だけで、同じ利用者のほかの端末は続けて使える", async () => {
    const phone = await signIn();
    const tablet = await signIn();
    await refreshOk(phone.refreshToken);
    now += 2 * MINUTE;
    await expectExpired(phone.refreshToken);
    expect(await isSignedIn(tablet.accessToken)).toBe(true);
    await refreshOk(tablet.refreshToken);
  });

  it("猶予は最初に使ったときから数え、使い直しても延びない", async () => {
    const s0 = await signIn();
    await refreshOk(s0.refreshToken);
    now += 40 * SECOND;
    await refreshOk(s0.refreshToken);
    now += 40 * SECOND;
    await expectExpired(s0.refreshToken);
  });

  it("その間にもう1回入れ替わっていても、60秒以内なら通す", async () => {
    const s0 = await signIn();
    const s1 = await refreshOk(s0.refreshToken);
    now += 10 * SECOND;
    await refreshOk(s1.refreshToken);
    now += 10 * SECOND;
    const s2 = await refreshOk(s0.refreshToken);
    now += DAY;
    await refreshOk(s2.refreshToken);
  });

  it("猶予で2組できても、片方が使われて60秒を過ぎると、もう片方は使えない", async () => {
    const s0 = await signIn();
    const a = await refreshOk(s0.refreshToken);
    const b = await refreshOk(s0.refreshToken);
    now += DAY;
    const next = await refreshOk(a.refreshToken);
    now += 61 * SECOND;
    await expectExpired(b.refreshToken);
    expect(await isSignedIn(next.accessToken)).toBe(false);
  });

  it("同時に届いても両方に使える組を返し、世代は1つしか進まない", async () => {
    const s0 = await signIn();
    const results = await Promise.all(Array.from({ length: 5 }, () => refreshOk(s0.refreshToken)));
    expect(new Set(results.map((r) => r.refreshToken)).size).toBe(5);
    expect(await env.DB.prepare("SELECT generation FROM sessions").first("generation")).toBe(1);
    for (const r of results) expect(await isSignedIn(r.accessToken)).toBe(true);
    now += DAY;
    await refreshOk(results[4]!.refreshToken);
  });
});

describe("A3 サインアウト", () => {
  it("204 を返し、この端末のトークンがどれも使えなくなる", async () => {
    const s0 = await signIn();
    const s1 = await refreshOk(s0.refreshToken);
    const res = await signOut(s1.accessToken);
    expect(res.status).toBe(204);
    expect(validateResponse(findOperation("authSignout"), res)).toEqual([]);
    expect(await isSignedIn(s0.accessToken)).toBe(false);
    expect(await isSignedIn(s1.accessToken)).toBe(false);
    await expectExpired(s1.refreshToken);
    expect(await count("access_tokens")).toBe(0);
    expect(await count("refresh_tokens")).toBe(0);
  });

  it("同じ利用者のほかの端末はサインインしたまま（N2）", async () => {
    const phone = await signIn();
    const tablet = await signIn();
    await signOut(phone.accessToken);
    expect(await isSignedIn(tablet.accessToken)).toBe(true);
    await refreshOk(tablet.refreshToken);
  });

  it("ほかの端末が残っているうちは Google のトークンを残し、最後の端末でサインアウトしたら消す", async () => {
    const phone = await signIn();
    const tablet = await signIn();
    await signOut(phone.accessToken);
    expect(await count("google_accounts")).toBe(1);
    await signOut(tablet.accessToken);
    expect(await count("google_accounts")).toBe(0);
  });

  it("90日使われていない端末は、残っている端末に数えない", async () => {
    await signIn(); // もう使っていない端末
    now += 90 * DAY - 10 * MINUTE;
    const phone = await signIn();
    now += 10 * MINUTE; // ここで、使っていない端末の90日が過ぎる
    await signOut(phone.accessToken);
    expect(await count("google_accounts")).toBe(0);
  });

  it("ほかの利用者の Google のトークンには触らない", async () => {
    await env.DB.prepare(
      `INSERT INTO google_accounts
         (user_id, refresh_token_ciphertext, refresh_token_iv, encryption_key_version, created_at, updated_at)
       VALUES ('other', 'x', 'x', 1, 0, 0)`,
    ).run();
    await createSession(env.DB, { userId: "other", platform: "android", saveAccount: null }, now);
    await signOut((await signIn()).accessToken);
    expect(await env.DB.prepare("SELECT user_id FROM google_accounts").first("user_id")).toBe("other");
  });

  it("更新と同時に届いても、消えたセッションのトークンは残らない", async () => {
    const s = await signIn();
    await Promise.all([refresh(s.refreshToken), signOut(s.accessToken)]);
    expect(await count("sessions")).toBe(0);
    expect(await count("access_tokens")).toBe(0);
    expect(await count("refresh_tokens")).toBe(0);
  });
});

describe("サインアウト以外で最後の端末がなくなったとき", () => {
  it("使い終わった refreshToken の再使用でセッションを切ったら、Google のトークンも消す", async () => {
    vi.spyOn(console, "warn").mockImplementation(() => {});
    const s = await signIn();
    await refreshOk(s.refreshToken);
    now += 61 * SECOND;
    await expectExpired(s.refreshToken);
    expect(await count("google_accounts")).toBe(0);
    vi.restoreAllMocks();
  });

  it("90日の期限が切れた refreshToken が届いたら、Google のトークンも消す", async () => {
    const s = await signIn();
    now += 90 * DAY;
    await expectExpired(s.refreshToken);
    expect(await count("sessions")).toBe(0);
    expect(await count("google_accounts")).toBe(0);
  });

  it("届かなくても、ほかの利用者の更新のついでに消す", async () => {
    await signIn();
    now += DAY;
    await env.DB.prepare(
      `INSERT INTO google_accounts
         (user_id, refresh_token_ciphertext, refresh_token_iv, encryption_key_version, created_at, updated_at)
       VALUES ('other', 'x', 'x', 1, 0, 0)`,
    ).run();
    const other = await createSession(env.DB, { userId: "other", platform: "android", saveAccount: null }, now);
    now += 89 * DAY;
    await refreshOk(other!.refreshToken);
    expect(await env.DB.prepare("SELECT user_id FROM google_accounts").first("user_id")).toBe("other");
  });
});

describe("Google に許可を断られた印があるとき", () => {
  it("A2 は 401 REAUTH_REQUIRED を返してこの端末のセッションを消し、ほかの端末にも同じ答えを返す", async () => {
    const phone = await signIn();
    const tablet = await signIn();
    await markReauthRequired();
    const res = await refresh(phone.refreshToken);
    expectError(res, 401, "REAUTH_REQUIRED");
    expect(validateResponse(findOperation("authRefresh"), res)).toEqual([]);
    expect(await count("sessions")).toBe(1);
    expectError(await refresh(tablet.refreshToken), 401, "REAUTH_REQUIRED");
    expect(await count("google_accounts")).toBe(0);
  });
});

describe("D1 の中身", () => {
  it("トークンそのものは保存しない", async () => {
    const s0 = await signIn();
    const s1 = await refreshOk(s0.refreshToken);
    const dump = JSON.stringify(
      await env.DB.batch(
        ["sessions", "access_tokens", "refresh_tokens"].map((t) => env.DB.prepare(`SELECT * FROM ${t}`)),
      ).then((rs) => rs.map((r) => r.results)),
    );
    for (const token of [s0.accessToken, s0.refreshToken, s1.accessToken, s1.refreshToken]) {
      expect(token).toMatch(/^[ar]t_[A-Za-z0-9_-]{43}$/);
      expect(dump).not.toContain(token);
    }
  });

  it("更新のついでに、このセッションの期限切れのトークンを消す", async () => {
    const s0 = await signIn();
    now += DAY;
    const s1 = await refreshOk(s0.refreshToken);
    expect(await count("access_tokens")).toBe(1);
    expect(await count("refresh_tokens")).toBe(2); // 使い終わったものは、期限まで残す
    now = START + 90 * DAY;
    await refreshOk(s1.refreshToken);
    expect(await count("refresh_tokens")).toBe(2);
  });

  it("サインインのついでに、90日使われなかったセッションを消す", async () => {
    await signIn();
    now += 90 * DAY;
    await signIn();
    expect(await count("sessions")).toBe(1);
    expect(await count("refresh_tokens")).toBe(1);
  });
});
