// 移動と削除（B5）: T5 と T6。Google に送る中身、親の引き継ぎ、取り消し、やり直さないこと、Google のエラーの変換。
// Google の応答は test/google-tasks.ts の代わりのもので、本物の Google とのやり取りは確かめていない。
import { env } from "cloudflare:workers";
import { afterEach, beforeEach, describe, expect, it, type MockInstance, vi } from "vitest";
import { createApp } from "../src/app";
import type { components } from "../src/generated/openapi";
import { findOperation, validate, validateResponse } from "./contract";
import { clearDb, count, seedSession } from "./db";
import { googleError } from "./google";
import { ACCESS_TOKEN, mockTasksApi, type RawTask, rawList, rawTask, saveGoogleAccount, tasksError } from "./google-tasks";

type Task = components["schemas"]["Task"];
type OperationId = "moveTask" | "deleteTask";
type Ids = { listId?: string; taskId?: string };

const NOW = Date.parse("2026-12-23T12:00:00Z");
const DONE_AT = "2026-12-20T00:00:00.000Z";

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

/** body が文字列なら、そのまま送る。削除では送らない。 */
async function send(operationId: OperationId, body: unknown = {}, { listId = "A", taskId = "t" }: Ids = {}) {
  const moves = operationId === "moveTask";
  const path = `/api/v1/lists/${encodeURIComponent(listId)}/tasks/${encodeURIComponent(taskId)}`;
  const res = await app.request(
    moves ? `${path}/move` : path,
    {
      method: moves ? "POST" : "DELETE",
      headers: {
        "X-App-Version": "1.0.0+1",
        Authorization: "Bearer at_test",
        ...(moves && { "Content-Type": "application/json" }),
      },
      ...(moves && { body: typeof body === "string" ? body : JSON.stringify(body) }),
    },
    env,
  );
  const text = await res.text();
  const result = {
    status: res.status,
    headers: Object.fromEntries(res.headers),
    body: text === "" ? null : (JSON.parse(text) as unknown),
  };
  expect(validateResponse(findOperation(operationId), result)).toEqual([]);
  return result;
}

async function moved(body: unknown, ids?: Ids): Promise<Task> {
  const res = await send("moveTask", body, ids);
  expect(res.status).toBe(200);
  return (res.body as { task: Task }).task;
}

/** リスト A に、親 p とそのサブタスク s1・t・s2、親のない x・y。リスト B に b。 */
const google = ({
  t = {},
  ...overrides
}: Partial<Parameters<typeof mockTasksApi>[0]> & { t?: Partial<RawTask> } = {}) => {
  const tasks: Record<string, RawTask[]> = {
    A: [
      rawTask("p"),
      rawTask("x"),
      rawTask("y"),
      rawTask("s1", { parent: "p" }),
      rawTask("t", { parent: "p", notes: "メモ", due: "2026-12-24T00:00:00.000Z", ...t }),
      rawTask("s2", { parent: "p" }),
    ],
    B: [rawTask("b")],
  };
  const seen = mockTasksApi({ lists: [rawList("A"), rawList("B")], tasks, ...overrides });
  /** リストの中を、手動順の「親/ID」で並べたもの */
  const order = (listId: string) =>
    (tasks[listId] ?? []).map(({ id, parent }) => (parent === undefined ? id : `${String(parent)}/${id}`)).toSorted(
      // 親ごとにまとめるだけで、同じ親の中の順番は変えない
      (a, b) => (a.split("/").at(-2) ?? "").localeCompare(b.split("/").at(-2) ?? ""),
    );
  return { seen, requests: seen.requests, order };
};

/** T5 で Google に送った移動。先に送る tasks.get は除く。 */
const moves = (requests: ReturnType<typeof google>["requests"]) => requests.filter(({ method }) => method === "POST");

const TOP_LEVEL = { parent: undefined };

describe("T5 同じリストの中の並べ替え", () => {
  it("サブタスクは、今の親を引き継いで動かし、親から外さない", async () => {
    const { requests, order } = google();
    const task = await moved({ previousId: "s2" });
    expect(requests).toEqual([
      { method: "GET", target: "A", taskId: "t", query: {}, token: ACCESS_TOKEN },
      { method: "POST", target: "A", taskId: "t", query: { parent: "p", previous: "s2" }, token: ACCESS_TOKEN },
    ]);
    expect(task).toMatchObject({ id: "t", listId: "A", parentId: "p", notes: "メモ", due: "2026-12-24" });
    expect(order("A")).toEqual(["p", "x", "y", "p/s1", "p/s2", "p/t"]);
  });

  it("親のないタスクは、親を送らない", async () => {
    const { requests, order } = google({ t: TOP_LEVEL });
    expect(await moved({ previousId: "x" })).toMatchObject({ parentId: null, position: "00000000000000000002" });
    expect(moves(requests).map(({ query }) => query)).toEqual([{ previous: "x" }]);
    expect(order("A")).toEqual(["p", "x", "t", "y", "p/s1", "p/s2"]);
  });

  it.each([{}, { previousId: null }, { previousId: "" }])("%j なら、同じ親の中の先頭に置く", async (body) => {
    const { requests, order } = google();
    await moved(body);
    expect(moves(requests).map(({ query }) => query)).toEqual([{ parent: "p" }]);
    expect(order("A")).toEqual(["p", "x", "y", "p/t", "p/s1", "p/s2"]);
  });

  it("destinationListId が今のリストなら、並べ替えとみて親を引き継ぐ", async () => {
    const { requests } = google();
    expect((await moved({ destinationListId: "A", previousId: "s2" })).parentId).toBe("p");
    expect(moves(requests).map(({ query }) => query)).toEqual([{ parent: "p", previous: "s2" }]);
  });
});

describe("T5 別のリストへの移動", () => {
  it("ID は変わらず、一番上の階層の先頭に入る", async () => {
    const { requests, order } = google();
    const task = await moved({ destinationListId: "B" });
    expect(moves(requests).map(({ target, query }) => [target, query])).toEqual([["A", { destinationTasklist: "B" }]]);
    expect(task).toMatchObject({ id: "t", listId: "B", parentId: null, notes: "メモ", due: "2026-12-24" });
    expect(order("A")).toEqual(["p", "x", "y", "p/s1", "p/s2"]);
    expect(order("B")).toEqual(["t", "b"]);
  });

  it("操作履歴の取り消し: 元のリストの、直前にあったタスクの下に戻せる", async () => {
    const { order } = google({ t: TOP_LEVEL });
    await moved({ previousId: "x" });
    const before = order("A");
    await moved({ destinationListId: "B" });
    expect(order("A")).not.toEqual(before);
    expect(await moved({ destinationListId: "A", previousId: "x" }, { listId: "B" })).toMatchObject({ id: "t", listId: "A" });
    expect(order("A")).toEqual(before);
    expect(order("B")).toEqual(["b"]);
  });

  it("移す先のリストがなければ 404 で、元のリストに残る", async () => {
    const { order } = google();
    expect(await send("moveTask", { destinationListId: "gone" })).toMatchObject({
      status: 404,
      body: { error: { code: "NOT_FOUND", message: "destination task list not found" } },
    });
    expect(order("A")).toContain("p/t");
  });
});

describe("T5 の制限", () => {
  const hidden = { ...TOP_LEVEL, status: "completed", completed: DONE_AT, hidden: true };

  it.each([{ previousId: "x" }, { destinationListId: "B", previousId: "b" }])(
    "完了して非表示のタスクを先頭以外に置く %j は 400 MOVE_NOT_ALLOWED で、動かさない",
    async (body) => {
      const { requests } = google({ t: hidden });
      expect(await send("moveTask", body)).toMatchObject({
        status: 400,
        body: { error: { code: "MOVE_NOT_ALLOWED", field: null, retryable: false } },
      });
      expect(moves(requests)).toEqual([]);
    },
  );

  it.each([{}, { destinationListId: "B" }])("完了して非表示でも、先頭になら置ける %j", async (body) => {
    google({ t: hidden });
    expect(await moved(body)).toMatchObject({ status: "completed", completedAt: DONE_AT });
  });

  it("完了していても、非表示でなければ好きな場所に置ける", async () => {
    google({ t: { ...hidden, hidden: undefined } });
    expect(await moved({ previousId: "x" })).toMatchObject({ status: "completed" });
  });

  it("完了して非表示のサブタスクの並べ替えは、親から外さず MOVE_NOT_ALLOWED にする", async () => {
    const { order } = google({ t: { ...hidden, parent: "p" } });
    expect(await send("moveTask", {})).toMatchObject({ status: 400, body: { error: { code: "MOVE_NOT_ALLOWED" } } });
    expect(order("A")).toContain("p/t");
  });

  it.each([
    ["ない", () => undefined, "gone"],
    ["削除済み", () => Response.json(rawTask("t", { deleted: true })), "t"],
    ["割り当てタスク（D12）", () => Response.json(rawTask("t", { assignmentInfo: { surfaceType: "DOCUMENT" } })), "t"],
  ] as const)("動かすタスクが%sなら 404 で、動かさない", async (_name, respond, taskId) => {
    const { requests } = google({ intercept: () => respond() });
    expect(await send("moveTask", {}, { taskId })).toMatchObject({
      status: 404,
      body: { error: { code: "NOT_FOUND", message: "task not found" } },
    });
    expect(moves(requests)).toEqual([]);
  });
});

describe("T5 の入力", () => {
  const schema = { $ref: "#/components/schemas/MoveTaskRequest" };

  // 契約（openapi.yaml）と BFF の判断がずれないよう、同じ値を両方で確かめる
  it.each([
    [{ destinationListId: null }, "destinationListId"],
    [{ destinationListId: "" }, "destinationListId"],
    [{ destinationListId: 1 }, "destinationListId"],
    [{ previousId: 1 }, "previousId"],
    [{ previousId: ["x"] }, "previousId"],
    [{ parentId: "p" }, "parentId"],
  ])("契約に合わない %j は、項目名つきの 400 で、Google は呼ばない", async (body, field) => {
    const { requests } = google();
    expect(validate(schema, body)).not.toEqual([]);
    expect(await send("moveTask", body)).toMatchObject({
      status: 400,
      body: { error: { code: "INVALID_ARGUMENT", field, retryable: false } },
    });
    expect(requests).toEqual([]);
  });

  it.each(["", "{", "[]", "null"])("ボディが %j なら 400", async (body) => {
    const { requests } = google();
    expect(await send("moveTask", body)).toMatchObject({ status: 400, body: { error: { field: null } } });
    expect(requests).toEqual([]);
  });

  it("応答をキャッシュさせず、Google のトークンを返さない", async () => {
    google();
    const res = await send("moveTask");
    expect(res.headers["cache-control"]).toBe("no-store");
    expect(JSON.stringify(res)).not.toContain("ya29");
  });
});

describe("T6 削除", () => {
  it("Google に1回だけ送り、ボディのない 204 を返す。ほかのタスクは残る", async () => {
    const { requests, order } = google();
    expect(await send("deleteTask")).toMatchObject({ status: 204, body: null });
    expect(requests).toEqual([{ method: "DELETE", target: "A", taskId: "t", query: {}, token: ACCESS_TOKEN }]);
    expect(order("A")).toEqual(["p", "x", "y", "p/s1", "p/s2"]);
  });

  it("もう一度送っても 204。リストごと消えていても 204", async () => {
    google();
    expect((await send("deleteTask")).status).toBe(204);
    expect((await send("deleteTask")).status).toBe(204);
    expect((await send("deleteTask", undefined, { listId: "gone" })).status).toBe(204);
    expect(logs).not.toHaveBeenCalled();
  });

  it.each([200, 410])("Google の %i も、消えたものとして 204", async (status) => {
    google({ intercept: () => new Response(null, { status }) });
    expect((await send("deleteTask")).status).toBe(204);
  });

  it.each([400, 422])("Google の %i は、契約に 400 がないので 500", async (status) => {
    google({ intercept: () => tasksError(status, "invalid") });
    expect(await send("deleteTask")).toMatchObject({ status: 500, body: { error: { code: "INTERNAL" } } });
  });
});

// T5 は、動かす前の確認（tasks.get）と移動（tasks.move）のどちらで失敗しても同じ
describe.each([
  ["T5 の確認", "moveTask", "GET", 1],
  ["T5 の移動", "moveTask", "POST", 2],
  ["T6", "deleteTask", "DELETE", 1],
] as const)("%s での Google の失敗", (_name, operationId, method, callsUntilFailure) => {
  const failing = (respond: () => Response | Promise<Response>) =>
    google({ intercept: (request) => (request.method === method ? respond() : undefined) });

  it.each([
    ["5xx", () => tasksError(503, "backendError")],
    ["つながらない・時間切れ", () => Promise.reject(new DOMException("timeout", "TimeoutError"))],
  ] as const)("%s なら、やり直さず 502 を返す", async (_failure, respond) => {
    const { requests } = failing(respond);
    expect(await send(operationId)).toMatchObject({
      status: 502,
      body: { error: { code: "UPSTREAM_ERROR", retryable: true } },
    });
    expect(requests).toHaveLength(callsUntilFailure);
  });

  it("401 なら access_token を1回だけ取り直し、同じ中身をもう一度送る", async () => {
    const { requests, seen, order } = google({
      intercept: (request) =>
        request.method === method && request.token === ACCESS_TOKEN ? tasksError(401, "authError") : undefined,
    });
    expect((await send(operationId, { destinationListId: "B" })).status).toBe(operationId === "moveTask" ? 200 : 204);
    expect(seen.refreshes).toBe(1);
    const [first, second, ...rest] = requests.filter((request) => request.method === method);
    expect(second).toEqual({ ...first, token: "ya29.renewed" });
    expect(rest).toEqual([]);
    expect(order("A")).not.toContain("p/t");
    expect(order("B")).toEqual(operationId === "moveTask" ? ["t", "b"] : ["b"]);
  });

  it("取り直した access_token も 401 なら 502 で、セッションは残す", async () => {
    const { seen } = failing(() => tasksError(401, "authError"));
    expect((await send(operationId)).status).toBe(502);
    expect(seen.refreshes).toBe(1);
    expect(await count("sessions")).toBe(1);
  });

  it("許可が取り消されていたら 401 REAUTH_REQUIRED で、この端末のセッションを消す", async () => {
    google({
      intercept: (request) => (request.method === method ? tasksError(401, "authError") : undefined),
      token: () => googleError(400, "invalid_grant"),
    });
    expect(await send(operationId)).toMatchObject({ status: 401, body: { error: { code: "REAUTH_REQUIRED" } } });
    expect(await count("sessions")).toBe(0);
  });

  it.each([
    [429, "rateLimitExceeded", 429, "RATE_LIMITED"],
    [403, "userRateLimitExceeded", 429, "RATE_LIMITED"],
    [403, "insufficientPermissions", 403, "SCOPE_MISSING"],
    [403, "accessNotConfigured", 500, "INTERNAL"],
  ] as const)("Google の %i %s は %i %s", async (status, reason, expected, code) => {
    const { requests } = failing(() => tasksError(status, reason));
    expect(await send(operationId)).toMatchObject({ status: expected, body: { error: { code } } });
    expect(requests).toHaveLength(callsUntilFailure);
  });

  it("リストとタスクの ID をパスに入れるとき、記号を変換する", async () => {
    const ids = { listId: "a/b?c", taskId: "x/../y%2F" };
    const { requests } = google({ lists: [rawList(ids.listId)], tasks: { [ids.listId]: [rawTask(ids.taskId)] } });
    expect((await send(operationId, {}, ids)).status).toBeLessThan(300);
    expect(requests).toHaveLength(operationId === "moveTask" ? 2 : 1);
    for (const request of requests) expect(request).toMatchObject({ target: ids.listId, taskId: ids.taskId });
  });

  it("ログに、トークン・タスクの中身・Google の説明文を出さない", async () => {
    for (const respond of [
      () => tasksError(400, "invalid"),
      () => tasksError(403, "accessNotConfigured"),
      () => Promise.reject(new Error(`failed with ${ACCESS_TOKEN} secret`)),
    ]) {
      failing(respond);
      expect((await send(operationId)).status).toBeGreaterThanOrEqual(400);
    }
    const dump = logs.mock.calls.flat().map((v) => (v instanceof Error ? `${v.message} ${v.stack}` : JSON.stringify(v)));
    expect(dump.length).toBeGreaterThanOrEqual(3);
    expect(dump.join("\n")).not.toMatch(/ya29|secret|must not be logged|メモ/);
  });
});

describe("T5 で Google が断ったとき", () => {
  it.each([
    ["GET", 400, "INVALID_ARGUMENT"],
    ["POST", 400, "MOVE_NOT_ALLOWED"],
    ["POST", 422, "MOVE_NOT_ALLOWED"],
  ] as const)("%s の %i は 400 %s", async (method, status, code) => {
    google({ intercept: (request) => (request.method === method ? tasksError(status, "invalid") : undefined) });
    expect(await send("moveTask", { previousId: "s2" })).toMatchObject({
      status: 400,
      body: { error: { code, field: null, retryable: false } },
    });
  });

  it("並べ替えの間に、タスクか直前のタスクが消えたら 404", async () => {
    google({ intercept: ({ method }) => (method === "POST" ? tasksError(404, "notFound") : undefined) });
    expect(await send("moveTask", { previousId: "s2" })).toMatchObject({ status: 404, body: { error: { code: "NOT_FOUND" } } });
  });

  it.each([
    ["JSON ではない", () => new Response("<html>")],
    ["ID がない", () => Response.json({ title: "a" })],
  ] as const)("移動の応答が%sなら 502", async (_name, respond) => {
    google({ intercept: ({ method }) => (method === "POST" ? respond() : undefined) });
    expect(await send("moveTask")).toMatchObject({ status: 502, body: { error: { code: "UPSTREAM_ERROR" } } });
  });
});
