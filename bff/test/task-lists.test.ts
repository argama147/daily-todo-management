// 一覧の取得（B3）: T1 snapshot と T2 lists。ページ送り、打ち切り、一部の失敗、Google のエラーの変換。
// Google の応答は test/google-tasks.ts の代わりのもので、本物の Google とのやり取りは確かめていない。
import { env } from "cloudflare:workers";
import { afterEach, beforeEach, describe, expect, it, type MockInstance, vi } from "vitest";
import { createApp } from "../src/app";
import type { components } from "../src/generated/openapi";
import { findOperation, validateResponse } from "./contract";
import { clearDb, count, seedSession } from "./db";
import { googleError, googleTokens } from "./google";
import {
  ACCESS_TOKEN,
  mockTasksApi,
  rawList,
  rawTask,
  type RawTask,
  saveGoogleAccount,
  tasksError,
  type TasksRequest,
} from "./google-tasks";

type Snapshot = components["schemas"]["Snapshot"];

const NOW = Date.parse("2026-12-23T12:00:00Z");
const COMPLETED_MIN = "2026-12-16T15:00:00Z";

let logs: MockInstance;
const app = createApp({ now: () => NOW });

beforeEach(async () => {
  await clearDb();
  await saveGoogleAccount(NOW);
  await seedSession({
    accessToken: "at_test",
    accessExpiresAt: NOW + 60_000,
    refreshToken: "rt_test",
    refreshExpiresAt: NOW + 60_000,
  });
  logs = vi.spyOn(console, "error").mockImplementation(() => {});
});
afterEach(() => vi.restoreAllMocks());

async function get(operationId: "getSnapshot" | "listTaskLists", query: Record<string, string> = {}) {
  const path = operationId === "getSnapshot" ? "/api/v1/snapshot" : "/api/v1/lists";
  const res = await app.request(
    `${path}?${new URLSearchParams(query).toString()}`,
    { headers: { "X-App-Version": "1.0.0+1", Authorization: "Bearer at_test" } },
    env,
  );
  const result = { status: res.status, headers: Object.fromEntries(res.headers), body: (await res.json()) as unknown };
  expect(validateResponse(findOperation(operationId), result)).toEqual([]);
  return result;
}

async function snapshot(query: Record<string, string> = { completedMin: COMPLETED_MIN }): Promise<Snapshot> {
  const res = await get("getSnapshot", query);
  expect(res.status).toBe(200);
  return res.body as Snapshot;
}

const ids = (s: Snapshot) => s.tasks.map((t) => t.id).sort();
const many = (n: number, prefix: string, overrides: Record<string, unknown> = {}): RawTask[] =>
  Array.from({ length: n }, (_, i) => rawTask(`${prefix}${i}`, overrides));
const done = (completed: string) => ({ status: "completed", completed, hidden: true });

describe("T1 一覧の中身", () => {
  it("未完了の全部と completedMin 以降の完了を、契約の形にして返す", async () => {
    mockTasksApi({
      lists: [rawList("A", { title: "" }), rawList("B")],
      tasks: {
        A: [
          rawTask("full", {
            title: "",
            notes: "メモ",
            due: "2026-12-24T00:00:00.000Z",
            parent: "p",
            position: "00000000000000000007",
            webViewLink: "https://tasks.google.com/task/full",
          }),
          rawTask("bare", { title: undefined, notes: "" }),
        ],
        B: [
          rawTask("onTime", done("2026-12-16T15:00:00.000Z")),
          rawTask("tooOld", done("2026-12-16T14:59:59.999Z")),
          rawTask("visible", { status: "completed", completed: "2026-12-20T01:00:00.000Z" }),
        ],
      },
    });
    const s = await snapshot();
    expect(s.lists).toEqual([
      { id: "A", title: "", updatedAt: "2026-12-20T00:00:00.000Z" },
      { id: "B", title: "list B", updatedAt: "2026-12-20T00:00:00.000Z" },
    ]);
    expect(ids(s)).toEqual(["bare", "full", "onTime", "visible"]);
    expect(s.tasks.find((t) => t.id === "full")).toEqual({
      id: "full",
      listId: "A",
      title: "",
      notes: "メモ",
      status: "needsAction",
      due: "2026-12-24",
      completedAt: null,
      parentId: "p",
      position: "00000000000000000007",
      updatedAt: "2026-12-20T00:00:00.000Z",
      etag: '"etag-full"',
      webViewLink: "https://tasks.google.com/task/full",
    });
    expect(s.tasks.find((t) => t.id === "bare")).toMatchObject({ title: "", notes: null, due: null, webViewLink: null });
    expect(s.tasks.find((t) => t.id === "onTime")).toMatchObject({
      listId: "B",
      status: "completed",
      completedAt: "2026-12-16T15:00:00.000Z",
    });
    expect(s).toMatchObject({ completedMin: COMPLETED_MIN, fetchedAt: "2026-12-23T12:00:00.000Z", truncated: false });
  });

  it("completedMin を省くと、完了は返さず、取りにも行かない", async () => {
    const { requests } = mockTasksApi({
      lists: [rawList("A")],
      tasks: { A: [rawTask("open"), rawTask("done", { status: "completed", completed: "2026-12-23T00:00:00.000Z" })] },
    });
    const s = await snapshot({});
    expect(ids(s)).toEqual(["open"]);
    expect(s.completedMin).toBeNull();
    expect(requests.map((r) => r.target)).toEqual(["lists", "A"]);
  });

  it("削除済みと割り当てタスクは、Google が返しても除く（D12）", async () => {
    mockTasksApi({
      lists: [rawList("A")],
      intercept: ({ target }) =>
        target === "A"
          ? Response.json({
              items: [
                rawTask("ok"),
                rawTask("deleted", { deleted: true }),
                rawTask("assigned", { assignmentInfo: { surfaceType: "DOCUMENT" } }),
              ],
            })
          : undefined,
    });
    expect(ids(await snapshot({}))).toEqual(["ok"]);
  });

  it("削除済みと割り当てタスクを求めない", async () => {
    const { requests } = mockTasksApi({ lists: [rawList("A")] });
    await snapshot();
    for (const { query } of requests.slice(1)) expect(query).toMatchObject({ showDeleted: "false", showAssigned: "false" });
  });

  it("リストもタスクもなければ空の配列", async () => {
    mockTasksApi({ lists: [] });
    expect(await snapshot()).toMatchObject({ lists: [], tasks: [], truncated: false });
    mockTasksApi({ lists: [rawList("A")] });
    expect(await snapshot()).toMatchObject({ tasks: [], truncated: false });
  });

  it("取っている間に完了・移動したタスクは、新しいほうだけを返す", async () => {
    mockTasksApi({
      lists: [rawList("A"), rawList("B")],
      intercept: ({ target, query }) => {
        if (target === "lists") return undefined;
        const open = query.showCompleted === "false";
        if (target === "A" && open) {
          return Response.json({ items: [rawTask("x"), rawTask("moved", { updated: "2026-12-23T11:59:59.000Z" })] });
        }
        if (target === "A") {
          return Response.json({
            items: [rawTask("x", { ...done("2026-12-23T11:59:59.000Z"), updated: "2026-12-23T11:59:59.000Z" })],
          });
        }
        return Response.json(open ? { items: [rawTask("moved")] } : {});
      },
    });
    const s = await snapshot();
    expect(s.tasks).toHaveLength(2);
    expect(s.tasks.find((t) => t.id === "x")?.status).toBe("completed");
    expect(s.tasks.find((t) => t.id === "moved")?.listId).toBe("A");
  });

  it("UTC でない時刻は UTC に直す", async () => {
    mockTasksApi({ lists: [rawList("A", { updated: "2026-12-20T09:00:00+09:00" })] });
    expect((await snapshot()).lists[0]?.updatedAt).toBe("2026-12-20T00:00:00.000Z");
  });

  it("リストのIDをパスに入れるとき、記号を変換する", async () => {
    const { requests } = mockTasksApi({ lists: [rawList("a/b?c")], tasks: { "a/b?c": [rawTask("t")] } });
    expect((await snapshot({})).tasks[0]?.listId).toBe("a/b?c");
    expect(requests[1]?.target).toBe("a/b?c");
  });

  it("応答をキャッシュさせず、Google のトークンを返さない", async () => {
    mockTasksApi({ lists: [rawList("A")], tasks: { A: [rawTask("t")] } });
    const res = await get("getSnapshot");
    expect(res.headers["cache-control"]).toBe("no-store");
    expect(JSON.stringify(res)).not.toContain("ya29");
  });
});

describe("T1 completedMin の形", () => {
  it.each(["2026-12-15T15:00:00Z", "2026-12-15T15:00:00.123Z", "2026-12-15T15:00:00.123456789Z"])(
    "%s は通し、そのまま返す",
    async (completedMin) => {
      mockTasksApi({ lists: [] });
      expect((await snapshot({ completedMin })).completedMin).toBe(completedMin);
    },
  );

  it.each(["", "2026-12-16", "2026-12-16T00:00:00", "2026-12-16T00:00:00+09:00", "2026-02-30T00:00:00Z", "2026-13-01T00:00:00Z", "abc"])(
    "%j は 400 INVALID_ARGUMENT で、Google は呼ばない",
    async (completedMin) => {
      const { requests } = mockTasksApi({ lists: [] });
      const res = await get("getSnapshot", { completedMin });
      expect(res).toMatchObject({ status: 400, body: { error: { code: "INVALID_ARGUMENT", field: "completedMin" } } });
      expect(requests).toEqual([]);
    },
  );
});

describe("T1 ページ送りと打ち切り（D4）", () => {
  it.each([
    [100, 1],
    [101, 2],
    [250, 3],
    [1000, 10],
  ])("未完了が%i件なら、%iページ取って全部返す", async (n, pages) => {
    const { requests } = mockTasksApi({ lists: [rawList("A")], tasks: { A: many(n, "t") } });
    const s = await snapshot({});
    expect(new Set(ids(s)).size).toBe(n);
    expect(s.truncated).toBe(false);
    expect(requests.filter((r) => r.target === "A")).toHaveLength(pages);
  });

  it("1,001件なら1,000件で打ち切り、truncated を true にする。ほかのリストは全部返す", async () => {
    const { requests } = mockTasksApi({
      lists: [rawList("A"), rawList("B")],
      tasks: { A: many(1001, "a"), B: many(150, "b") },
    });
    const s = await snapshot({});
    expect(s.tasks.filter((t) => t.listId === "A")).toHaveLength(1000);
    expect(s.tasks.filter((t) => t.listId === "B")).toHaveLength(150);
    expect(s.truncated).toBe(true);
    expect(requests.filter((r) => r.target === "A")).toHaveLength(10);
  });

  it("未完了と完了を合わせて数え、未完了を先に残す", async () => {
    mockTasksApi({
      lists: [rawList("A")],
      tasks: { A: [...many(300, "done", done("2026-12-20T00:00:00.000Z")), ...many(900, "open")] },
    });
    const s = await snapshot();
    expect(s.tasks).toHaveLength(1000);
    expect(s.tasks.filter((t) => t.status === "needsAction")).toHaveLength(900);
    expect(s.truncated).toBe(true);
  });

  it("合わせてちょうど1,000件なら打ち切らない", async () => {
    mockTasksApi({
      lists: [rawList("A")],
      // 代わりの Google は completedMin でも未完了を混ぜるので、完了を取る側は10ページまで進む
      tasks: { A: [...many(100, "done", done("2026-12-20T00:00:00.000Z")), ...many(900, "open")] },
    });
    const s = await snapshot();
    expect(s.tasks).toHaveLength(1000);
    expect(s.truncated).toBe(false);
  });

  it("1ページの件数が少なくても、続きがある限り取る", async () => {
    mockTasksApi({
      lists: [rawList("A")],
      intercept: ({ target, query }) => {
        if (target === "lists") return undefined;
        const n = Number(query.pageToken ?? 0);
        return Response.json({ items: n === 5 ? [] : [rawTask(`t${n}`)], ...(n < 20 && { nextPageToken: `${n + 1}` }) });
      },
    });
    const s = await snapshot({});
    expect(s.tasks).toHaveLength(20);
    expect(s.truncated).toBe(false);
  });
});

describe("T1 一部の失敗（D6）", () => {
  const lists = ["A", "B", "C"].map((id) => rawList(id));

  it.each([
    ["5xx", () => tasksError(503, "backendError")],
    ["一覧を取った直後にリストが消えた", () => tasksError(404, "notFound")],
    ["応答が JSON ではない", () => new Response("<html>")],
    ["タスクに ID がない", () => Response.json({ items: [{ title: "x" }] })],
    ["items が配列ではない", () => Response.json({ items: {} })],
  ] as const)("1つのリストだけ「%s」でも、全体を 502 にして件数を伝える", async (_name, respond) => {
    mockTasksApi({ lists, tasks: { A: [rawTask("a")] }, intercept: ({ target }) => (target === "B" ? respond() : undefined) });
    expect(await get("getSnapshot", { completedMin: COMPLETED_MIN })).toMatchObject({
      status: 502,
      body: { error: { code: "UPSTREAM_ERROR", message: "tasks.list failed for 1 of 3 lists", retryable: true } },
    });
  });

  it("まとめた呼び出し全体が「つながらない」ときも 502（件数は伝えられない）", async () => {
    mockTasksApi({ lists, intercept: ({ target }) => (target === "B" ? Promise.reject(new TypeError("network")) : undefined) });
    expect(await get("getSnapshot", { completedMin: COMPLETED_MIN })).toMatchObject({
      status: 502,
      body: { error: { code: "UPSTREAM_ERROR", message: "google tasks api is unreachable", retryable: true } },
    });
  });

  it("2ページ目で失敗しても 502", async () => {
    mockTasksApi({
      lists,
      tasks: { B: many(150, "b") },
      intercept: ({ query }) => (query.pageToken !== undefined ? tasksError(500, "backendError") : undefined),
    });
    expect((await get("getSnapshot")).status).toBe(502);
  });

  it("失敗が分かったら、まだ送っていないまとまりを送らない", async () => {
    const seen = mockTasksApi({
      lists: Array.from({ length: 60 }, (_, i) => rawList(`L${i}`)),
      intercept: ({ target }) => (target === "lists" ? undefined : tasksError(500, "backendError")),
    });
    // 未完了と完了で120件、3つのまとまりになる。1つ目で失敗するので、送るのはリスト一覧と1つ目だけ
    expect((await get("getSnapshot", { completedMin: COMPLETED_MIN })).status).toBe(502);
    expect(seen.fetches).toBe(2);
    expect(seen.requests).toHaveLength(1 + 50);
  });
});

describe("Google への負担", () => {
  it("まとまりは1つずつ順に送る。23個なら、リスト一覧の1回と、46件を入れたまとまり1回", async () => {
    const seen = mockTasksApi({ lists: Array.from({ length: 23 }, (_, i) => rawList(`L${i}`)) });
    await snapshot();
    // Workers の無料枠は、外への呼び出しが1つの要求で50回まで。1つずつ取ると47回になる
    expect(seen.fetches).toBe(2);
    expect(seen.requests).toHaveLength(47);
  });
});

describe("Google Tasks API のエラー（T1・T2 共通）", () => {
  const lists = [rawList("A"), rawList("B")];
  const operations = ["getSnapshot", "listTaskLists"] as const;

  describe.each(operations)("%s", (operationId) => {
    it("保存した access_token を使う", async () => {
      const seen = mockTasksApi({ lists });
      expect((await get(operationId)).status).toBe(200);
      expect(new Set(seen.requests.map((r) => r.token))).toEqual(new Set([ACCESS_TOKEN]));
      expect(seen.refreshes).toBe(0);
    });

    it("401 なら access_token を1回だけ取り直して続ける", async () => {
      const seen = mockTasksApi({
        lists,
        intercept: ({ token }) => (token === ACCESS_TOKEN ? tasksError(401, "authError") : undefined),
      });
      expect((await get(operationId)).status).toBe(200);
      expect(seen.refreshes).toBe(1);
      expect(seen.requests.filter((r) => r.token === ACCESS_TOKEN)).toHaveLength(1);
    });

    it("許可が取り消されていたら 401 REAUTH_REQUIRED で、この端末のセッションを消す", async () => {
      mockTasksApi({ lists, intercept: () => tasksError(401, "authError"), token: () => googleError(400, "invalid_grant") });
      expect(await get(operationId)).toMatchObject({ status: 401, body: { error: { code: "REAUTH_REQUIRED" } } });
      expect(await count("sessions")).toBe(0);
    });

    it("取り直した access_token も 401 なら 502 で、セッションは残す", async () => {
      const seen = mockTasksApi({ lists, intercept: () => tasksError(401, "authError") });
      expect(await get(operationId)).toMatchObject({ status: 502, body: { error: { code: "UPSTREAM_ERROR" } } });
      expect(seen.requests).toHaveLength(2);
      expect(await count("sessions")).toBe(1);
    });

    it.each([
      [429, "rateLimitExceeded", 429, "RATE_LIMITED"],
      [403, "userRateLimitExceeded", 429, "RATE_LIMITED"],
      [403, "quotaExceeded", 429, "RATE_LIMITED"],
      [403, "insufficientPermissions", 403, "SCOPE_MISSING"],
      [403, "accessNotConfigured", 500, "INTERNAL"],
      [400, "badRequest", 500, "INTERNAL"],
      [500, "backendError", 502, "UPSTREAM_ERROR"],
    ] as const)("Google の %i %s は %i %s", async (status, reason, expected, code) => {
      mockTasksApi({ lists, intercept: () => tasksError(status, reason) });
      expect(await get(operationId)).toMatchObject({ status: expected, body: { error: { code } } });
      expect(await count("sessions")).toBe(1);
    });

    it("新しい形の 403（details の reason）も見分ける", async () => {
      const details = (reason: string) => () =>
        Response.json({ error: { code: 403, status: "PERMISSION_DENIED", details: [{ reason }] } }, { status: 403 });
      mockTasksApi({ lists, intercept: details("ACCESS_TOKEN_SCOPE_INSUFFICIENT") });
      expect((await get(operationId)).body).toMatchObject({ error: { code: "SCOPE_MISSING" } });
      mockTasksApi({ lists, intercept: details("RATE_LIMIT_EXCEEDED") });
      expect((await get(operationId)).body).toMatchObject({ error: { code: "RATE_LIMITED" } });
    });

    it("回数制限の待ち時間は、Google の Retry-After を伝え、なければ30秒", async () => {
      mockTasksApi({ lists, intercept: () => tasksError(429, "rateLimitExceeded", { "Retry-After": "7" }) });
      expect((await get(operationId)).headers["retry-after"]).toBe("7");
      mockTasksApi({ lists, intercept: () => tasksError(403, "rateLimitExceeded") });
      expect((await get(operationId)).headers["retry-after"]).toBe("30");
    });
  });

  it("途中のリストで access_token を断られても、取り直しは1回にまとめる", async () => {
    const seen = mockTasksApi({
      lists: Array.from({ length: 5 }, (_, i) => rawList(`L${i}`)),
      tasks: { L0: [rawTask("t")] },
      intercept: ({ target, token }: TasksRequest) =>
        target !== "lists" && token === ACCESS_TOKEN ? tasksError(401, "authError") : undefined,
    });
    expect(ids(await snapshot())).toEqual(["t"]);
    expect(seen.refreshes).toBe(1);
  });

  it.each([
    ["回数制限", () => tasksError(429, "rateLimitExceeded"), 429, "RATE_LIMITED"],
    ["許可がない", () => tasksError(403, "insufficientPermissions"), 403, "SCOPE_MISSING"],
    ["BFF の設定まちがい", () => tasksError(403, "accessNotConfigured"), 500, "INTERNAL"],
  ] as const)("1つのリストだけ「%s」なら、502 に丸めずにそのまま伝える", async (_name, respond, status, code) => {
    mockTasksApi({ lists, intercept: ({ target }) => (target === "B" ? respond() : undefined) });
    expect(await get("getSnapshot")).toMatchObject({ status, body: { error: { code } } });
  });

  it("access_token の期限が切れていたら、呼ぶ前に取り直す", async () => {
    await saveGoogleAccount(NOW - 3600_000);
    const seen = mockTasksApi({ lists });
    await snapshot();
    expect(seen.refreshes).toBe(1);
    expect(new Set(seen.requests.map((r) => r.token))).toEqual(new Set(["ya29.renewed"]));
  });

  it("ログに、トークン・タスクの中身・Google の説明文を出さない", async () => {
    for (const respond of [
      () => tasksError(500, "backendError"),
      () => tasksError(403, "accessNotConfigured"),
      () => tasksError(403, "secret ya29.x"),
      () => Promise.reject(new Error(`failed with ${ACCESS_TOKEN}`)),
      () => Response.json({ items: [{ title: "task secret" }] }),
    ]) {
      mockTasksApi({ lists, tasks: {}, intercept: ({ target }) => (target === "A" ? respond() : undefined) });
      expect((await get("getSnapshot")).status).toBeGreaterThanOrEqual(500);
    }
    const dump = logs.mock.calls.flat().map((v) => (v instanceof Error ? `${v.message} ${v.stack}` : JSON.stringify(v)));
    expect(dump.length).toBeGreaterThanOrEqual(4);
    expect(dump.join("\n")).not.toMatch(/ya29|1\/\/|secret|must not be logged/);
  });
});

describe("T2 リスト一覧", () => {
  it("タスクは取りに行かず、リストを全ページ取る", async () => {
    const seen = mockTasksApi({ lists: Array.from({ length: 230 }, (_, i) => rawList(`L${i}`)) });
    const res = await get("listTaskLists");
    expect((res.body as { lists: unknown[] }).lists).toHaveLength(230);
    expect(seen.requests.map((r) => [r.target, r.query.pageToken])).toEqual([
      ["lists", undefined],
      ["lists", "page-100"],
      ["lists", "page-200"],
    ]);
    expect(res.headers["cache-control"]).toBe("no-store");
  });

  it("リストの形が違えば 502", async () => {
    mockTasksApi({ lists: [], intercept: () => Response.json({ items: [{ title: "no id" }] }) });
    expect(await get("listTaskLists")).toMatchObject({ status: 502, body: { error: { code: "UPSTREAM_ERROR" } } });
  });
});

describe("時間切れ", () => {
  it("Google が答えなければ 502 にする", async () => {
    // 時計を進める代わりに、時間切れの印をすぐ出す
    vi.spyOn(AbortSignal, "timeout").mockImplementation(() => AbortSignal.abort(new DOMException("timeout", "TimeoutError")));
    const fetchMock = vi.spyOn(globalThis, "fetch").mockImplementation(async (_input, init) => {
      init?.signal?.throwIfAborted();
      return googleTokens();
    });
    expect(await get("listTaskLists")).toMatchObject({ status: 502, body: { error: { code: "UPSTREAM_ERROR" } } });
    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect(vi.mocked(AbortSignal.timeout).mock.calls.flat().sort()).toEqual([10_000, 25_000]);
  });
});
