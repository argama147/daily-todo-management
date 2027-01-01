// 追加と変更（B4）: T3 と T4。Google に送る中身、入力の確認、やり直さないこと、Google のエラーの変換。
// Google の応答は test/google-tasks.ts の代わりのもので、本物の Google とのやり取りは確かめていない。
import { env } from "cloudflare:workers";
import { afterEach, beforeEach, describe, expect, it, type MockInstance, vi } from "vitest";
import { createApp } from "../src/app";
import type { components } from "../src/generated/openapi";
import { findOperation, validate, validateResponse } from "./contract";
import { clearDb, count, seedSession } from "./db";
import { googleError } from "./google";
import { ACCESS_TOKEN, mockTasksApi, rawList, rawTask, saveGoogleAccount, tasksError } from "./google-tasks";

type Task = components["schemas"]["Task"];
type OperationId = "createTask" | "updateTask";

const NOW = Date.parse("2026-12-23T12:00:00Z");
const DONE_AT = "2026-12-23T12:00:01.000Z";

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

/** body が文字列なら、そのまま送る。 */
async function send(operationId: OperationId, body: unknown, { listId = "A", taskId = "t" } = {}) {
  const tasks = `/api/v1/lists/${encodeURIComponent(listId)}/tasks`;
  const res = await app.request(
    operationId === "createTask" ? tasks : `${tasks}/${encodeURIComponent(taskId)}`,
    {
      method: operationId === "createTask" ? "POST" : "PATCH",
      headers: { "X-App-Version": "1.0.0+1", Authorization: "Bearer at_test", "Content-Type": "application/json" },
      body: typeof body === "string" ? body : JSON.stringify(body),
    },
    env,
  );
  const result = { status: res.status, headers: Object.fromEntries(res.headers), body: (await res.json()) as unknown };
  expect(validateResponse(findOperation(operationId), result)).toEqual([]);
  return result;
}

async function changed(operationId: OperationId, body: unknown, ids?: { listId?: string; taskId?: string }): Promise<Task> {
  const res = await send(operationId, body, ids);
  expect(res.status).toBe(operationId === "createTask" ? 201 : 200);
  return (res.body as { task: Task }).task;
}

const before = () =>
  rawTask("t", { title: "前のタイトル", notes: "前のメモ", due: "2026-12-20T00:00:00.000Z", parent: "p" });

/** リスト A に、タスク t が1件ある Google */
const google = (overrides: Partial<Parameters<typeof mockTasksApi>[0]> = {}) =>
  mockTasksApi({ lists: [rawList("A")], tasks: { A: [before()] }, assigned: { completed: DONE_AT }, ...overrides });

type Body = Record<string, unknown>;

describe("T3 追加", () => {
  it.each<[Body, Body]>([
    [{ title: "a" }, { title: "a" }],
    [{ title: "a", notes: null, due: null }, { title: "a" }],
    [{ title: "a", notes: "" }, { title: "a" }],
    [
      { title: " 前後の空白 ", notes: "1行目\n2行目", due: "2026-12-24" },
      { title: " 前後の空白 ", notes: "1行目\n2行目", due: "2026-12-24T00:00:00.000Z" },
    ],
  ])("%j は、Google に %j を1回だけ送る", async (body, sent) => {
    const { requests } = google();
    const task = await changed("createTask", body);
    expect(requests).toEqual([{ method: "POST", target: "A", query: {}, token: ACCESS_TOKEN, body: sent }]);
    expect(task).toMatchObject({
      id: "created",
      listId: "A",
      title: sent.title,
      notes: sent.notes ?? null,
      due: body.due ?? null,
      status: "needsAction",
      completedAt: null,
    });
  });

  it("status や親は受けない", async () => {
    const { requests } = google();
    for (const field of ["status", "parentId", "previousId"]) {
      expect(await send("createTask", { title: "a", [field]: "completed" })).toMatchObject({
        status: 400,
        body: { error: { field } },
      });
    }
    expect(requests).toEqual([]);
  });
});

describe("T4 変更", () => {
  it.each([
    ["タイトル", { title: "新" }, { title: "新" }, { title: "新" }],
    ["メモ", { notes: "新" }, { notes: "新" }, { notes: "新" }],
    ["メモを消す", { notes: null }, { notes: null }, { notes: null }],
    ["メモを空にする", { notes: "" }, { notes: null }, { notes: null }],
    ["期限", { due: "2027-01-01" }, { due: "2027-01-01T00:00:00.000Z" }, { due: "2027-01-01" }],
    ["期限を消す", { due: null }, { due: null }, { due: null }],
    ["完了", { status: "completed" }, { status: "completed" }, { status: "completed", completedAt: DONE_AT }],
  ])("%s: ボディにある項目だけを送り、ほかの項目は変わらない", async (_name, body, sent, expected) => {
    const { requests } = google();
    const task = await changed("updateTask", body);
    expect(requests).toEqual([
      { method: "PATCH", target: "A", taskId: "t", query: {}, token: ACCESS_TOKEN, body: sent },
    ]);
    expect(task).toEqual({
      id: "t",
      listId: "A",
      title: "前のタイトル",
      notes: "前のメモ",
      status: "needsAction",
      due: "2026-12-20",
      completedAt: null,
      parentId: "p",
      position: "00000000000000000000",
      updatedAt: "2026-12-20T00:00:00.000Z",
      etag: '"etag-t"',
      webViewLink: null,
      ...expected,
    });
  });

  it("完了の取消では、完了の時刻も消す", async () => {
    const { requests } = google({ tasks: { A: [{ ...before(), status: "completed", completed: DONE_AT, hidden: true }] } });
    expect(await changed("updateTask", { status: "needsAction" })).toMatchObject({
      status: "needsAction",
      completedAt: null,
      due: "2026-12-20",
    });
    expect(requests[0]?.body).toEqual({ status: "needsAction", completed: null });
  });

  it("複数の項目をまとめて変える（Undo）", async () => {
    const { requests } = google();
    await changed("updateTask", { title: "新", notes: null, due: "2027-01-01", status: "completed" });
    expect(requests.map((r) => r.body)).toEqual([
      { title: "新", notes: null, due: "2027-01-01T00:00:00.000Z", status: "completed" },
    ]);
  });

  it("空のボディと、契約にない項目は断る。リストの移動は T5 で行う", async () => {
    const { requests } = google();
    expect(await send("updateTask", {})).toMatchObject({ status: 400, body: { error: { field: null } } });
    for (const field of ["newListId", "completedAt", "etag"]) {
      expect(await send("updateTask", { title: "a", [field]: "x" })).toMatchObject({
        status: 400,
        body: { error: { field } },
      });
    }
    expect(requests).toEqual([]);
  });

  it.each([
    ["削除済み", { deleted: true }],
    ["割り当てタスク（D12）", { assignmentInfo: { surfaceType: "DOCUMENT" } }],
  ])("Google が%sのタスクを返したら 404", async (_name, overrides) => {
    google({ intercept: () => Response.json(rawTask("t", overrides)) });
    expect(await send("updateTask", { title: "a" })).toMatchObject({ status: 404, body: { error: { code: "NOT_FOUND" } } });
  });
});

const operations = [
  ["createTask", "task list not found"],
  ["updateTask", "task not found"],
] as const;

describe.each(operations)("%s の入力", (operationId, notFound) => {
  const schema = { $ref: `#/components/schemas/${operationId === "createTask" ? "CreateTaskRequest" : "UpdateTaskRequest"}` };

  // 契約（openapi.yaml）と BFF の判断がずれないよう、同じ値を両方で確かめる
  it.each([
    { title: "あ".repeat(1024) },
    { title: "😀".repeat(1024) },
    { title: "a", notes: "あ".repeat(8192) },
    { title: "a", due: "2028-02-29" },
  ])("上限ちょうど、うるう日は通す", async (body) => {
    google();
    expect(validate(schema, body)).toEqual([]);
    await changed(operationId, body);
  });

  it.each<[Body, string]>([
    [{ title: "" }, "title"],
    [{ title: " \n　" }, "title"],
    [{ title: null }, "title"],
    [{ title: 1 }, "title"],
    [{ title: "あ".repeat(1025) }, "title"],
    [{ title: "a", notes: 1 }, "notes"],
    [{ title: "a", notes: "あ".repeat(8193) }, "notes"],
    [{ title: "a", due: "" }, "due"],
    [{ title: "a", due: "2026-2-3" }, "due"],
    [{ title: "a", due: "2026-02-30" }, "due"],
    [{ title: "a", due: "2026-12-24T00:00:00Z" }, "due"],
    [{ title: "a", due: 20261224 }, "due"],
    [{ title: "a", due: ["2026-12-24"] }, "due"],
    ...(operationId === "createTask"
      ? ([[{}, "title"], [{ notes: "a" }, "title"]] satisfies [Body, string][])
      : ([[{ status: null }, "status"], [{ status: "done" }, "status"]] satisfies [Body, string][])),
  ])("%# 契約に合わない値は、項目名つきの 400 で、Google は呼ばない", async (body, field) => {
    const { requests } = google();
    expect(validate(schema, body)).not.toEqual([]);
    expect(await send(operationId, body)).toMatchObject({
      status: 400,
      body: { error: { code: "INVALID_ARGUMENT", field, retryable: false } },
    });
    expect(requests).toEqual([]);
  });

  it.each(["", "{", "[]", "null", '"a"'])("ボディが %j なら 400", async (body) => {
    const { requests } = google();
    expect(await send(operationId, body)).toMatchObject({ status: 400, body: { error: { field: null } } });
    expect(requests).toEqual([]);
  });

  it("リストとタスクの ID をパスに入れるとき、記号を変換する", async () => {
    const ids = { listId: "a/b?c", taskId: "x/../y%2F" };
    const { requests } = google({ lists: [rawList(ids.listId)], tasks: { [ids.listId]: [rawTask(ids.taskId)] } });
    expect((await changed(operationId, { title: "a" }, ids)).listId).toBe(ids.listId);
    expect(requests[0]).toMatchObject({ target: ids.listId, ...(operationId === "updateTask" && { taskId: ids.taskId }) });
  });

  it("応答をキャッシュさせず、Google のトークンを返さない", async () => {
    google();
    const res = await send(operationId, { title: "a" });
    expect(res.headers["cache-control"]).toBe("no-store");
    expect(JSON.stringify(res)).not.toContain("ya29");
  });

  describe("Google の失敗", () => {
    it.each([
      ["5xx", () => tasksError(503, "backendError")],
      ["つながらない・時間切れ", () => Promise.reject(new DOMException("timeout", "TimeoutError"))],
      ["応答が JSON ではない", () => new Response("<html>")],
      ["応答に ID がない", () => Response.json({ title: "a" })],
    ] as const)("%s なら、済んでいるかもしれないのでやり直さず、502 を返す（D8）", async (_name, respond) => {
      const { requests } = google({ intercept: () => respond() });
      expect(await send(operationId, { title: "a" })).toMatchObject({
        status: 502,
        body: { error: { code: "UPSTREAM_ERROR", retryable: true } },
      });
      expect(requests).toHaveLength(1);
    });

    it("401 なら access_token を1回だけ取り直し、同じ中身をもう一度送る。書き込まれるのは1回", async () => {
      const tasks = { A: [before()] };
      const seen = google({
        tasks,
        intercept: ({ token }) => (token === ACCESS_TOKEN ? tasksError(401, "authError") : undefined),
      });
      expect((await changed(operationId, { title: "a" })).title).toBe("a");
      expect(seen.refreshes).toBe(1);
      expect(seen.requests.map((r) => [r.token, r.body])).toEqual([
        [ACCESS_TOKEN, { title: "a" }],
        ["ya29.renewed", { title: "a" }],
      ]);
      expect(tasks.A.filter((t) => t.title === "a")).toHaveLength(1);
    });

    it("取り直した access_token も 401 なら 502 で、セッションは残す", async () => {
      const { requests } = google({ intercept: () => tasksError(401, "authError") });
      expect(await send(operationId, { title: "a" })).toMatchObject({ status: 502 });
      expect(requests).toHaveLength(2);
      expect(await count("sessions")).toBe(1);
    });

    it("許可が取り消されていたら 401 REAUTH_REQUIRED で、この端末のセッションを消す", async () => {
      google({ intercept: () => tasksError(401, "authError"), token: () => googleError(400, "invalid_grant") });
      expect(await send(operationId, { title: "a" })).toMatchObject({
        status: 401,
        body: { error: { code: "REAUTH_REQUIRED" } },
      });
      expect(await count("sessions")).toBe(0);
    });

    it.each([
      [404, "notFound", 404, { code: "NOT_FOUND", message: notFound }],
      [400, "invalid", 400, { code: "INVALID_ARGUMENT", field: null }],
      [422, "invalid", 400, { code: "INVALID_ARGUMENT", field: null }],
      [429, "rateLimitExceeded", 429, { code: "RATE_LIMITED" }],
      [403, "userRateLimitExceeded", 429, { code: "RATE_LIMITED" }],
      [403, "insufficientPermissions", 403, { code: "SCOPE_MISSING" }],
      [403, "accessNotConfigured", 500, { code: "INTERNAL" }],
    ] as const)("Google の %i %s は %i", async (status, reason, expected, error) => {
      const { requests } = google({ intercept: () => tasksError(status, reason) });
      expect(await send(operationId, { title: "a" })).toMatchObject({ status: expected, body: { error } });
      expect(requests).toHaveLength(1);
      expect(await count("sessions")).toBe(1);
    });

    it("ログに、トークン・タスクの中身・Google の説明文を出さない", async () => {
      for (const respond of [
        () => tasksError(400, "invalid"),
        () => tasksError(403, "accessNotConfigured"),
        () => Promise.reject(new Error(`failed with ${ACCESS_TOKEN} secret`)),
      ]) {
        google({ intercept: () => respond() });
        expect((await send(operationId, { title: "secret title", notes: "secret notes" })).status).toBeGreaterThanOrEqual(400);
      }
      const dump = logs.mock.calls.flat().map((v) => (v instanceof Error ? `${v.message} ${v.stack}` : JSON.stringify(v)));
      expect(dump.length).toBeGreaterThanOrEqual(3);
      expect(dump.join("\n")).not.toMatch(/ya29|secret|must not be logged/);
    });
  });
});
