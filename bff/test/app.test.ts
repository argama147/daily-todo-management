// BFF の応答を api/fixtures/ の JSON 例と比べる。
import { exports } from "cloudflare:workers";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { components } from "../src/generated/openapi";
import type { OperationId } from "../src/routes";
import { findOperation, type Fixture, fixtures, validate, validateResponse } from "./contract";
import { clearDb, markReauthRequired, resetDb, seedSession } from "./db";
import { googleError, googleTokens, mockGoogle } from "./google";
import { mockTasksApi, rawList, rawTask, saveGoogleAccount, tasksError } from "./google-tasks";

/** BFF のコードが自分では返さない例。形が契約に合うことは fixtures.test.ts で確かめている。 */
const NOT_PRODUCED: ReadonlySet<string> = new Set([
  "listTaskLists/503-UNAVAILABLE.json", // BFF が止まっているときの応答
]);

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

/** T1〜T6 の例で、Google Tasks API の持ち物や失敗を指定するもの。書いていない例は、例の応答と同じ中身を Google が持っている。 */
const TASKS_API: Readonly<Record<string, () => void>> = {
  "getSnapshot/401-REAUTH_REQUIRED.json": () =>
    void mockTasksApi({
      lists: [],
      intercept: () => tasksError(401, "authError"),
      token: () => googleError(400, "invalid_grant"),
    }),
  "getSnapshot/502-UPSTREAM_ERROR.json": () =>
    void mockTasksApi({
      lists: ["A", "B", "C"].map((id) => rawList(id)),
      intercept: ({ target }) => (target === "B" ? tasksError(500, "backendError") : undefined),
    }),
  "createTask/429-RATE_LIMITED.json": () =>
    void mockTasksApi({ lists: [], intercept: () => tasksError(429, "rateLimitExceeded") }),
  "moveTask/400-MOVE_NOT_ALLOWED.json": () =>
    void mockTasksApi({
      lists: [rawList("MTIzNDU2Nzg5")],
      tasks: { MTIzNDU2Nzg5: [rawTask("dGFzay00", { status: "completed", hidden: true }), rawTask("dGFzay0x")] },
    }),
  "moveTask/404-NOT_FOUND.json": () =>
    void mockTasksApi({ lists: [rawList("MTIzNDU2Nzg5")], tasks: { MTIzNDU2Nzg5: [rawTask("dGFzay0x")] } }),
  "deleteTask/204.json": () =>
    void mockTasksApi({ lists: [rawList("MTIzNDU2Nzg5")], tasks: { MTIzNDU2Nzg5: [rawTask("dGFzay0x")] } }),
  "deleteTask/500-INTERNAL.json": () =>
    void mockTasksApi({ lists: [], intercept: () => tasksError(403, "accessNotConfigured") }),
  "common/403-SCOPE_MISSING.json": () =>
    void mockTasksApi({ lists: [], intercept: () => tasksError(403, "insufficientPermissions") }),
};

const toRawTask = (t: components["schemas"]["Task"]) =>
  rawTask(t.id, {
    etag: t.etag,
    title: t.title,
    notes: t.notes ?? undefined,
    status: t.status,
    due: t.due === null ? undefined : `${t.due}T00:00:00.000Z`,
    completed: t.completedAt ?? undefined,
    hidden: t.status === "completed" ? true : undefined,
    parent: t.parentId ?? undefined,
    position: t.position,
    updated: t.updatedAt,
  });

/** 書き込みの例の、書き込む前の Google を作る。変える項目には、例と違う値を入れておく。 */
function mockTasksApiBefore({ request, response }: Fixture) {
  const { task } = (response.body ?? {}) as Partial<components["schemas"]["TaskResponse"]>;
  // 404 と、もう消えている例には、例の ID と違うリストとタスクだけを置く
  if (task === undefined) return void mockTasksApi({ lists: [rawList("MTIzNDU2Nzg5")] });
  const { id, etag, updated, position, completed } = toRawTask(task);
  const old: Record<string, unknown> = {
    title: "変える前",
    notes: "変える前",
    due: "2026-01-01T00:00:00.000Z",
    status: task.status === "completed" ? "needsAction" : "completed",
  };
  const changed = Object.fromEntries(Object.entries(old).filter(([key]) => key in (request.body as object)));
  const before = {
    ...toRawTask(task),
    ...changed,
    etag: '"before"',
    updated: "2026-01-01T00:00:00.000Z",
    completed: changed.status === "completed" ? "2026-01-01T00:00:00.000Z" : undefined,
  };
  const listId = request.path.split("/")[4] ?? ""; // /api/v1/lists/{listId}/…
  const { previousId } = request.body as components["schemas"]["MoveTaskRequest"];
  const exists = request.method === "PATCH" || request.path.endsWith("/move");
  mockTasksApi({
    lists: [...new Set([listId, task.listId])].map((id) => rawList(id)),
    tasks: { [listId]: [...(exists ? [before] : []), ...(previousId ? [rawTask(previousId)] : [])] },
    assigned: { id, etag, updated, position, completed },
  });
}

/** 例の応答と同じ中身を持つ Google を作る。 */
function mockTasksApiFrom(body: unknown) {
  const { lists = [], tasks = [], truncated = false } = (body ?? {}) as Partial<components["schemas"]["Snapshot"]>;
  const raw = tasks.map((t) => ({ listId: t.listId, task: toRawTask(t) }));
  // 打ち切りの例は tasks を1件しか載せていないので、残りの1,000件を足す
  const extra = truncated ? Array.from({ length: 1000 }, (_, i) => rawTask(`extra-${i}`)) : [];
  mockTasksApi({
    lists: lists.map((l) => rawList(l.id, { title: l.title, updated: l.updatedAt })),
    tasks: Object.fromEntries(
      lists.map((l) => [l.id, [...raw.filter((r) => r.listId === l.id).map((r) => r.task), ...extra]]),
    ),
  });
}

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

/** T1 の時刻は毎回変わり、tasks の順番に意味はないので、比べる前に例にそろえる。 */
function withSnapshot(actual: unknown, example: unknown): unknown {
  if (actual === null || typeof actual !== "object" || !("fetchedAt" in actual)) return actual;
  const { tasks, ...rest } = actual as components["schemas"]["Snapshot"];
  const { tasks: expected, fetchedAt } = example as components["schemas"]["Snapshot"];
  const order = new Map(expected.map((t, i) => [t.id, i]));
  if (rest.truncated) expect(tasks).toHaveLength(1000);
  const listed = rest.truncated ? tasks.filter((t) => order.has(t.id)) : tasks;
  return { ...rest, fetchedAt, tasks: listed.toSorted((a, b) => (order.get(a.id) ?? -1) - (order.get(b.id) ?? -1)) };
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

    beforeEach(async () => {
      // A1 は、BFF がまだ何も知らない利用者のサインインとして確かめる
      if (operationId === "authGoogle") {
        await clearDb();
        mockGoogle(GOOGLE[path] ?? (() => googleError(500, "unexpected_call")));
        return;
      }
      const state = SEEDS[path] ?? "valid";
      if (state !== "none") await seed(state);
      if (operationId === "authRefresh" || operationId === "authSignout") return;
      await saveGoogleAccount(Date.now());
      vi.spyOn(console, "error").mockImplementation(() => {});
      const reads = operationId === "getSnapshot" || operationId === "listTaskLists";
      const mock = reads ? () => mockTasksApiFrom(fixture.response.body) : () => mockTasksApiBefore(fixture);
      (TASKS_API[path] ?? mock)();
    });

    if (NOT_PRODUCED.has(path)) {
      it.todo("BFF のコードは自分では返さない");
      return;
    }

    it("例と同じ応答を返す", async () => {
      const res = await send(toRequest(fixture));
      expect(res.status).toBe(fixture.response.status);
      expect(validateResponse(findOperation(operationId), res)).toEqual([]);
      expect(withSnapshot(withTokens(res.body, fixture.response.body), fixture.response.body)).toEqual(
        withRequestId(fixture.response.body, res.headers["x-request-id"] ?? ""),
      );
    });
  });
});
