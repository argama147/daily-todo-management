// T1 の一覧の取得を Google のまとめた呼び出し（batch）にしたときの、組み立て、読み取り、一部の失敗、続きのページ、呼び出しの回数。
// 偽の Google に対するテスト。本物の応答の形は、2026-12-31 に見本のトークンで確かめたもの（401 だけ）にそろえてある。
import { env } from "cloudflare:workers";
import { afterEach, beforeEach, describe, expect, it, type MockInstance, vi } from "vitest";
import { ApiError } from "../src/errors";
import { buildBatch, parseBatch } from "../src/google/batch";
import { GoogleTasksClient } from "../src/google/tasks-client";
import { fetchTaskLists, fetchTasks } from "../src/tasks/snapshot";
import { clearDb, seedSession, USER_ID } from "./db";
import {
  ACCESS_TOKEN,
  mockTasksApi,
  rawList,
  rawTask,
  type RawTask,
  saveGoogleAccount,
  tasksError,
} from "./google-tasks";

const NOW = Date.parse("2026-12-23T12:00:00Z");
const COMPLETED_MIN = Date.parse("2026-12-16T15:00:00Z");

let logs: MockInstance;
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

const newClient = () => new GoogleTasksClient(env, { id: "session-test", userId: USER_ID }, () => NOW);
const listsOf = (n: number) => Array.from({ length: n }, (_, i) => rawList(`L${i}`));
const many = (n: number, prefix: string, overrides: Record<string, unknown> = {}): RawTask[] =>
  Array.from({ length: n }, (_, i) => rawTask(`${prefix}${i}`, overrides));
const done = (completed: string) => ({ status: "completed", completed, hidden: true });

async function load(completedMin: number | null = COMPLETED_MIN) {
  const client = newClient();
  return fetchTasks(client, await fetchTaskLists(client), completedMin);
}
const failure = (promise: Promise<unknown>) => promise.then(() => expect.unreachable(), (err: unknown) => err as ApiError);

describe("要求の組み立て", () => {
  it("GET を1つずつ部分に入れ、パスとクエリだけを書く", () => {
    const { contentType, body } = buildBatch([{ path: "/tasks/v1/lists/a/tasks?x=1" }, { path: "/tasks/v1/lists/b/tasks" }]);
    const boundary = contentType.replace("multipart/mixed; boundary=", "");
    expect(body.split("\r\n")).toEqual([
      `--${boundary}`,
      "Content-Type: application/http",
      "Content-ID: <r0>",
      "",
      "GET /tasks/v1/lists/a/tasks?x=1 HTTP/1.1",
      "Accept: application/json",
      "",
      "",
      `--${boundary}`,
      "Content-Type: application/http",
      "Content-ID: <r1>",
      "",
      "GET /tasks/v1/lists/b/tasks HTTP/1.1",
      "Accept: application/json",
      "",
      "",
      `--${boundary}--`,
      "",
    ]);
  });

  it.each(["/a\r\nX: y", "/a b", "https://example.com/", "/あ"])("%j のようなパスは送らない", (path) => {
    expect(() => buildBatch([{ path }])).toThrow();
  });
});

describe("応答の読み取り", () => {
  const TYPE = "multipart/mixed; boundary=batch_abc";
  const part = (id: string, json: string, status = "200 OK") =>
    `--batch_abc\r\nContent-Type: application/http\r\nContent-ID: <response-${id}>\r\n\r\nHTTP/1.1 ${status}\r\nRetry-After: 7\r\n\r\n${json}\r\n`;

  it("順番が違っても、Content-ID で元の順に戻す", () => {
    const text = `\r\n${part("r1", '{"n":1}')}${part("r0", '{"n":0}', "429 Too Many Requests")}--batch_abc--\r\n`;
    expect(parseBatch(TYPE, text, 2)).toEqual([
      { status: 429, retryAfter: "7", body: { n: 0 } },
      { status: 200, retryAfter: "7", body: { n: 1 } },
    ]);
  });

  it("区切りが引用符つきでも、タスクの中身に区切りと同じ文字があっても読める", () => {
    const body = { title: "--batch_abc--", notes: "1行目\r\n--batch_abc\r\n\r\nHTTP/1.1 500" };
    const text = `${part("r0", JSON.stringify(body, null, 2))}--batch_abc--`;
    expect(parseBatch('multipart/mixed; boundary="batch_abc"', text, 1)).toMatchObject([{ status: 200, body }]);
  });

  it.each([
    ["届かなかった部分がある", TYPE, part("r0", "{}"), [expect.anything(), null]],
    ["応答が途中で切れた", TYPE, `${part("r0", "{}")}--batch_abc\r\nContent-Ty`, [expect.anything(), null]],
    ["知らない番号", TYPE, `${part("r9", "{}")}--batch_abc--`, [null, null]],
    ["JSON ではない", TYPE, `${part("r0", "<html>")}--batch_abc--`, [{ status: 200, retryAfter: "7", body: null }, null]],
    ["multipart ではない", "text/html", "<html>", [null, null]],
    ["Content-Type がない", null, part("r0", "{}"), [null, null]],
  ])("%s", (_name, type, text, expected) => {
    expect(parseBatch(type, text, 2)).toEqual(expected);
  });
});

describe("呼び出しの回数（リスト一覧の1回を含む。無料枠は50回まで）", () => {
  // 今の形は 1 ＋ リスト数 × 2。まとめると 1 ＋ 切り上げ（リスト数 × 2 ÷ 50）
  it.each([
    [21, 43, 2],
    [23, 47, 2],
    [50, 101, 3],
    [100, 201, 5],
  ])("リスト%i個: 1つずつ取ると%i回、まとめると%i回", async (n, before, after) => {
    const batched = mockTasksApi({ lists: listsOf(n) });
    await load();
    expect(batched.fetches).toBe(after);
    // Google の側には、まとめても同じ数の読み取りが届く
    expect(batched.requests).toHaveLength(before);
  });

  it.each([
    // [リスト数, 1リストの未完了, 外への呼び出し]
    [21, 101, 3], // 1 ＋ 1ページ目 1回 ＋ 続き 1回
    [21, 1000, 11], // 1 ＋ 10ページぶん
    [100, 101, 7], // 1 ＋ 4 ＋ 2
    [100, 1000, 23], // 1 ＋ 4 ＋ 2 × 9
  ])("リスト%i個に未完了が%i件ずつなら%i回", async (n, perList, fetches) => {
    const lists = listsOf(n);
    const seen = mockTasksApi({
      lists,
      // 中身は軽くする。完了の側は0件で1ページだけ
      intercept: ({ target, query }) => {
        if (target === "lists") return undefined;
        if (query.showCompleted === "true") return Response.json({});
        const from = Number(query.pageToken ?? 0);
        const size = Math.min(100, perList - from);
        return Response.json({
          items: Array.from({ length: size }, (_, i) => ({ id: `${target}-${from + i}`, updated: "2026-12-20T00:00:00Z" })),
          ...(from + size < perList && { nextPageToken: String(from + size) }),
        });
      },
    });
    expect((await load()).tasks).toHaveLength(n * perList);
    expect(seen.fetches).toBe(fetches);
  });

  it("access_token を取り直したときは、取り直しの1回と送り直しの1回が増える", async () => {
    const seen = mockTasksApi({
      lists: listsOf(21),
      intercept: ({ target, token }) =>
        target !== "lists" && token === ACCESS_TOKEN ? tasksError(401, "authError") : undefined,
    });
    await load();
    expect(seen).toMatchObject({ fetches: 4, refreshes: 1 });
  });
});

describe("一覧の中身", () => {
  it("未完了・完了・続きのページ・打ち切りが混ざっていても同じ", async () => {
    const lists = [...listsOf(30), rawList("a/b?c")];
    const tasks = {
      L0: many(250, "p", { notes: "--batch_response-1\r\n\r\nHTTP/1.1 500" }),
      L1: many(1001, "cut"),
      L2: [...many(300, "done", done("2026-12-20T00:00:00.000Z")), ...many(900, "open")],
      L3: [rawTask("old", done("2026-12-16T14:59:59.999Z")), rawTask("assigned", { assignmentInfo: {} })],
      "a/b?c": [rawTask("日本語", { title: "牛乳を買う 🥛" })],
    };
    mockTasksApi({ lists, tasks });
    const result = await load();
    const idsOf = (listId: string) => result.tasks.filter((t) => t.listId === listId).map((t) => t.id);
    expect(result.truncated).toBe(true);
    expect(idsOf("L0")).toHaveLength(250);
    expect(idsOf("L1")).toHaveLength(1000);
    // 1,000件を超えるときは、未完了を先に残す
    expect(idsOf("L2")).toHaveLength(1000);
    expect(idsOf("L2").filter((id) => id.startsWith("open"))).toHaveLength(900);
    // completedMin より前の完了と、割り当てタスクは含めない（D12）
    expect(idsOf("L3")).toEqual([]);
    expect(idsOf("a/b?c")).toEqual(["日本語"]);
    expect(result.tasks.find((t) => t.id === "日本語")?.title).toBe("牛乳を買う 🥛");
    expect(result.tasks).toHaveLength(250 + 1000 + 1000 + 1);
  });

  it("completedMin がなければ、完了は取りに行かない", async () => {
    const seen = mockTasksApi({ lists: listsOf(21), tasks: { L0: [rawTask("a")] } });
    expect((await load(null)).tasks.map((t) => t.id)).toEqual(["a"]);
    expect(seen.requests).toHaveLength(22);
    expect(seen.fetches).toBe(2);
  });

  it("リストがなければ、まとめた呼び出しをしない", async () => {
    const seen = mockTasksApi({ lists: [] });
    expect(await load()).toEqual({ tasks: [], truncated: false });
    expect(seen.fetches).toBe(1);
  });
});

describe("失敗", () => {
  const lists = listsOf(100);

  it.each([
    ["5xx", () => tasksError(503, "backendError"), { status: 502, code: "UPSTREAM_ERROR" }],
    ["リストが消えた", () => tasksError(404, "notFound"), { status: 502, code: "UPSTREAM_ERROR" }],
    ["中身が JSON ではない", () => new Response("<html>"), { status: 502, code: "UPSTREAM_ERROR" }],
    ["タスクに ID がない", () => Response.json({ items: [{}] }), { status: 502, code: "UPSTREAM_ERROR" }],
    ["回数制限", () => tasksError(429, "rateLimitExceeded", { "Retry-After": "7" }), { status: 429, code: "RATE_LIMITED" }],
    ["回数制限（403）", () => tasksError(403, "userRateLimitExceeded"), { status: 429, code: "RATE_LIMITED" }],
    ["許可がない", () => tasksError(403, "insufficientPermissions"), { status: 403, code: "SCOPE_MISSING" }],
  ] as const)("1つのリストだけ「%s」でも全体を失敗にし、残りは送らない", async (_name, respond, expected) => {
    const seen = mockTasksApi({ lists, intercept: ({ target }) => (target === "L3" ? respond() : undefined) });
    const err = await failure(load());
    expect(err).toBeInstanceOf(ApiError);
    expect(err).toMatchObject(expected);
    if (expected.status === 502) expect(err.message).toBe("tasks.list failed for 1 of 100 lists");
    expect(seen.fetches).toBe(2); // リスト一覧と、最初のまとまりだけ
  });

  it("続きのページだけが失敗しても 502", async () => {
    mockTasksApi({
      lists: listsOf(3),
      tasks: { L1: many(150, "b") },
      intercept: ({ query }) => (query.pageToken !== undefined ? tasksError(500, "backendError") : undefined),
    });
    expect(await failure(load())).toMatchObject({ status: 502 });
  });

  it("中の応答が1つ足りなければ、空のリストとみなさず 502", async () => {
    mockTasksApi({
      lists: listsOf(3),
      batch: (parts, b) =>
        new Response(`${parts.slice(1).map((part) => `--${b}\r\n${part}\r\n`).join("")}--${b}--`, {
          headers: { "Content-Type": `multipart/mixed; boundary=${b}` },
        }),
    });
    expect(await failure(load())).toMatchObject({ status: 502, message: "tasks.list failed for 1 of 3 lists" });
  });

  it.each([
    ["5xx", () => tasksError(503, "backendError"), { status: 502 }],
    ["回数制限", () => tasksError(429, "rateLimitExceeded", { "Retry-After": "9" }), { status: 429 }],
    ["つながらない", () => Promise.reject(new TypeError("network")), { status: 502 }],
  ] as const)("まとめた呼び出しの全体が「%s」", async (_name, respond, expected) => {
    mockTasksApi({ lists: listsOf(3), batch: () => respond() });
    expect(await failure(load())).toMatchObject(expected);
  });

  it("取り直した access_token も 401 なら 502 で、取り直しは1回だけ", async () => {
    const seen = mockTasksApi({
      lists: listsOf(3),
      intercept: ({ target }) => (target === "lists" ? undefined : tasksError(401, "authError")),
    });
    expect(await failure(load())).toMatchObject({ status: 502 });
    expect(seen.refreshes).toBe(1);
  });

  it("失敗が何件あってもログは1行で、トークンやタスクの中身は出さない", async () => {
    mockTasksApi({ lists, intercept: ({ target }) => (target === "lists" ? undefined : tasksError(500, "backendError")) });
    await failure(load());
    expect(logs).toHaveBeenCalledTimes(1);
    expect(logs.mock.calls[0]?.[1]).toEqual({ parts: 50, failed: 50, statuses: [500], reasons: ["backendError"], calls: 2 });
    expect(JSON.stringify(logs.mock.calls)).not.toMatch(/ya29|must not be logged/);
  });
});
