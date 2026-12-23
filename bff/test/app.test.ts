// BFF の応答を api/fixtures/ の JSON 例と比べる。
// 中身を作ったルート（IMPLEMENTED）だけを例と比べ、残りは「契約の形の 501」を確かめる。
// 実装フェーズでルートを作ったら、その operationId を IMPLEMENTED に足す。
import { exports } from "cloudflare:workers";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { OperationId } from "../src/routes";
import { findOperation, type Fixture, fixtures, validate, validateResponse } from "./contract";
import { clearDb, markReauthRequired, resetDb, seedSession } from "./db";
import { googleError, googleTokens, mockGoogle } from "./google";

const IMPLEMENTED: ReadonlySet<OperationId> = new Set<OperationId>(["authGoogle", "authRefresh", "authSignout"]);

const ORIGIN = "https://bff.test";

const ACCESS_TOKEN = "at_example_access_0001";
const REFRESH_TOKEN = "rt_example_refresh_0001";

/** 例のトークンが D1 にどんな状態で入っているか。書いていない例は、使えるセッションがある。 */
const SEEDS: Readonly<Record<string, "none" | "expired" | "revoked">> = {
  "authRefresh/401-REAUTH_REQUIRED.json": "revoked",
  "authRefresh/401-SESSION_EXPIRED.json": "none",
  "authSignout/401-UNAUTHENTICATED.json": "expired",
};

/** A1 の例で、Google がコードの交換に何を返すか。 */
const GOOGLE: Readonly<Record<string, () => Response>> = {
  "authGoogle/200.json": () => googleTokens(),
  "authGoogle/401-AUTH_CODE_INVALID.json": () => googleError(400, "invalid_grant"),
  "authGoogle/401-REAUTH_REQUIRED.json": () => googleTokens({ refresh_token: undefined }),
  "authGoogle/403-SCOPE_MISSING.json": () => googleTokens({ scope: "openid email profile" }),
};

beforeEach(resetDb);
afterEach(() => vi.restoreAllMocks());

const seed = async (state: "valid" | "expired" | "revoked") => {
  await seedSession({
    accessToken: ACCESS_TOKEN,
    accessExpiresAt: state === "expired" ? 0 : Date.now() + 60_000,
    refreshToken: REFRESH_TOKEN,
    refreshExpiresAt: Date.now() + 60_000,
  });
  if (state === "revoked") await markReauthRequired();
};

function toRequest(fixture: Fixture): Request {
  const url = new URL(fixture.request.path, ORIGIN);
  for (const [k, v] of Object.entries(fixture.request.query)) url.searchParams.set(k, v);
  return new Request(url, {
    method: fixture.request.method,
    headers: fixture.request.headers,
    body: fixture.request.body === null ? null : JSON.stringify(fixture.request.body),
  });
}

async function send(request: Request) {
  const res = await exports.default.fetch(request);
  const text = await res.text();
  return {
    status: res.status,
    headers: Object.fromEntries(res.headers),
    body: text === "" ? null : (JSON.parse(text) as unknown),
  };
}

/** requestId は要求ごとに変わるので、比べる前に例の値にそろえる。 */
function withRequestId(body: unknown, requestId: string): unknown {
  if (body === null || typeof body !== "object" || !("error" in body)) return body;
  const { error } = body as { error: Record<string, unknown> };
  return { error: { ...error, requestId } };
}

/** トークンと期限は毎回変わるので、比べる前に例の値にそろえる。形は validateResponse で確かめる。 */
function withTokens(actual: unknown, example: unknown): unknown {
  if (actual === null || typeof actual !== "object" || !("accessToken" in actual)) return actual;
  const { accessToken, accessTokenExpiresAt, refreshToken } = example as Record<string, unknown>;
  return { ...actual, accessToken, accessTokenExpiresAt, refreshToken };
}

function expectErrorShape(res: Awaited<ReturnType<typeof send>>, code: string) {
  expect(validate({ $ref: "#/components/schemas/ErrorResponse" }, res.body)).toEqual([]);
  const error = (res.body as { error: { code: string; requestId: string } }).error;
  expect(error.code).toBe(code);
  expect(error.requestId).toBe(res.headers["x-request-id"]);
}

describe("共通の決まり", () => {
  it("すべての応答に X-Request-Id を付け、端末から来た値は使わない", async () => {
    const res = await send(
      new Request(`${ORIGIN}/api/v1/snapshot`, {
        headers: { "X-App-Version": "1.0.0+1", "X-Request-Id": "from-client" },
      }),
    );
    expect(res.headers["x-request-id"]).toBeTruthy();
    expect(res.headers["x-request-id"]).not.toBe("from-client");
  });

  it("X-App-Version がないと 400 INVALID_ARGUMENT（field は X-App-Version）", async () => {
    const res = await send(new Request(`${ORIGIN}/api/v1/snapshot`));
    expect(res.status).toBe(400);
    expectErrorShape(res, "INVALID_ARGUMENT");
    expect((res.body as { error: { field: string } }).error.field).toBe("X-App-Version");
  });

  it("X-App-Version の形が違うと 400 INVALID_ARGUMENT", async () => {
    const res = await send(new Request(`${ORIGIN}/api/v1/lists`, { headers: { "X-App-Version": "1.0" } }));
    expect(res.status).toBe(400);
    expectErrorShape(res, "INVALID_ARGUMENT");
  });

  it("MIN_APP_VERSION と同じ版は通す", async () => {
    const res = await send(new Request(`${ORIGIN}/api/v1/lists`, { headers: { "X-App-Version": "1.0.0+7" } }));
    expect(res.status).not.toBe(426);
  });

  it("知らないパスは 404 NOT_FOUND", async () => {
    const res = await send(new Request(`${ORIGIN}/api/v1/unknown`, { headers: { "X-App-Version": "1.0.0+1" } }));
    expect(res.status).toBe(404);
    expectErrorShape(res, "NOT_FOUND");
  });
});

describe("api/fixtures の例と BFF の応答", () => {
  describe.each(fixtures.filter(([, f]) => f.operationId !== null))("%s", (path, fixture) => {
    const operationId = fixture.operationId as OperationId;
    const isUpgrade = fixture.response.status === 426;

    beforeEach(async () => {
      // A1 は、BFF がまだ何も知らない利用者のサインインとして確かめる
      if (operationId === "authGoogle") {
        await clearDb();
        mockGoogle(GOOGLE[path] ?? (() => googleError(500, "unexpected_call")));
        return;
      }
      const state = SEEDS[path] ?? "valid";
      if (state !== "none") await seed(state);
    });

    if (isUpgrade || IMPLEMENTED.has(operationId)) {
      it("例と同じ応答を返す", async () => {
        const res = await send(toRequest(fixture));
        expect(res.status).toBe(fixture.response.status);
        expect(validateResponse(findOperation(operationId), res)).toEqual([]);
        expect(withTokens(res.body, fixture.response.body)).toEqual(
          withRequestId(fixture.response.body, res.headers["x-request-id"] ?? ""),
        );
      });
      return;
    }

    if (!fixture.requestValid) {
      // 入力のチェックは実装フェーズで作る。作ったら IMPLEMENTED に足して上の比較で確かめる
      it.todo("契約に合わない要求を 400 で断る");
      return;
    }

    it("未実装の印（501、ErrorResponse の形）を返す", async () => {
      const res = await send(toRequest(fixture));
      expect(res.status).toBe(501);
      expectErrorShape(res, "INTERNAL");
    });
    it.todo("例と同じ応答を返す（実装フェーズ）");
  });
});
