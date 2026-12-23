// Google Tasks API の代わり。公式の文書にある絞り込み、ページ送り、追加、部分的な変更だけをまねる。本物の Google には接続しない。
import { env } from "cloudflare:workers";
import { expect, vi } from "vitest";
import { saveAccountStatement } from "../src/google/accounts";
import { USER_ID } from "./db";
import { googleTokens } from "./google";

export type RawTask = Record<string, unknown> & { id: string };
export type RawList = Record<string, unknown> & { id: string };

export const ACCESS_TOKEN = "ya29.stored";

/** 使える access_token を持つ利用者にする。 */
export async function saveGoogleAccount(now: number, expiresInSeconds = 3599): Promise<void> {
  const tokens = { accessToken: ACCESS_TOKEN, expiresInSeconds, refreshToken: "1//stored", scopes: new Set<string>(), idToken: null };
  await (await saveAccountStatement(env, USER_ID, tokens, now)).run();
}

export const rawTask = (id: string, overrides: Record<string, unknown> = {}): RawTask => ({
  kind: "tasks#task",
  id,
  etag: `"etag-${id}"`,
  title: `task ${id}`,
  updated: "2026-12-20T00:00:00.000Z",
  position: "00000000000000000000",
  status: "needsAction",
  selfLink: `https://www.googleapis.com/tasks/v1/${id}`,
  links: [],
  ...overrides,
});

export const rawList = (id: string, overrides: Record<string, unknown> = {}): RawList => ({
  kind: "tasks#taskList",
  id,
  etag: `"etag-${id}"`,
  title: `list ${id}`,
  updated: "2026-12-20T00:00:00.000Z",
  selfLink: `https://www.googleapis.com/tasks/v1/users/@me/lists/${id}`,
  ...overrides,
});

export const tasksError = (status: number, reason: string, headers: Record<string, string> = {}) =>
  Response.json(
    { error: { code: status, message: "message that must not be logged", errors: [{ domain: "global", reason }] } },
    { status, headers },
  );

export type TasksRequest = {
  method: string;
  /** "lists"（リスト一覧）か、リストのID */
  target: string;
  /** 1つのタスクを指す要求だけに入る */
  taskId?: string;
  query: Record<string, string>;
  token: string;
  /** 書き込みで届いたボディ */
  body?: unknown;
};

type FakeOptions = {
  lists: RawList[];
  tasks?: Record<string, RawTask[]>;
  /** 書き込んだタスクに Google が付ける値（id、etag、updated、completed など） */
  assigned?: Record<string, unknown>;
  /** 応答を差し替える。undefined を返せば、ふつうに答える */
  intercept?: (request: TasksRequest) => Response | Promise<Response> | undefined;
  /** トークンのエンドポイント */
  token?: (form: URLSearchParams) => Response;
};

function matches(task: RawTask, query: Record<string, string>): boolean {
  const flag = (name: string, fallback: boolean) => (query[name] === undefined ? fallback : query[name] === "true");
  if (task.deleted === true && !flag("showDeleted", false)) return false;
  if (task.hidden === true && !flag("showHidden", false)) return false;
  if (task.assignmentInfo !== undefined && !flag("showAssigned", false)) return false;
  if (task.status === "completed" && !flag("showCompleted", true)) return false;
  const { completedMin } = query;
  // 未完了のタスクも残す。本物がどちらかは文書にないので、混ざっても正しく動くことを確かめる
  return completedMin === undefined || task.completed === undefined || String(task.completed) >= completedMin;
}

function page<T>(items: T[], query: Record<string, string>, defaultSize: number, maxSize: number) {
  const size = Number(query.maxResults ?? defaultSize);
  expect(size).toBeLessThanOrEqual(maxSize);
  const start = Number(query.pageToken?.replace("page-", "") ?? 0);
  const next = start + size;
  // 本物と同じく、空のときは items を省く
  return Response.json({
    kind: "tasks#tasks",
    ...(items.length > start && { items: items.slice(start, next) }),
    ...(items.length > next && { nextPageToken: `page-${next}` }),
  });
}

/** tasks.insert と tasks.patch。変えた後のタスクを丸ごと返す。 */
function write(tasks: RawTask[], { method, taskId, body }: TasksRequest, assigned: Record<string, unknown>): Response {
  const input = body as Record<string, unknown>;
  const index = tasks.findIndex((task) => task.id === taskId);
  if (method === "PATCH" && index < 0) return tasksError(404, "notFound");
  const before = method === "POST" ? rawTask("created", { title: "" }) : tasks[index];
  const { completed, ...rest } = assigned;
  const merged = { ...before, ...input, ...rest, ...(input.status === "completed" && { completed }) };
  // null を送った項目は消える
  const after = Object.fromEntries(Object.entries(merged).filter(([, value]) => value !== null)) as RawTask;
  if (method === "POST") tasks.unshift(after);
  else tasks[index] = after;
  return Response.json(after);
}

/** 戻り値の requests に、Tasks API に届いた要求が順に入る。refreshes はトークンを取り直した回数。 */
export function mockTasksApi({ lists, tasks = {}, assigned = {}, intercept, token }: FakeOptions) {
  const seen = { requests: [] as TasksRequest[], refreshes: 0, maxInFlight: 0 };
  let inFlight = 0;
  vi.spyOn(globalThis, "fetch").mockImplementation(async (input, init) => {
    const request = new Request(input, init);
    const url = new URL(request.url);
    if (url.origin === "https://oauth2.googleapis.com") {
      seen.refreshes++;
      return (token ?? (() => googleTokens({ access_token: "ya29.renewed", refresh_token: undefined })))(
        new URLSearchParams(await request.text()),
      );
    }
    expect(url.origin).toBe("https://tasks.googleapis.com");
    const path = url.pathname.replace("/tasks/v1/", "");
    const [, listId, taskId] = /^lists\/([^/]+)\/tasks(?:\/([^/]+))?$/.exec(path) ?? [];
    if (listId === undefined) expect(path).toBe("users/@me/lists");
    // 1つのタスクを指すのは変更だけ。追加はリストを指す
    expect(["GET", "POST", "PATCH"]).toContain(request.method);
    expect(taskId !== undefined).toBe(request.method === "PATCH");
    const writes = request.method !== "GET";
    if (writes) expect(request.headers.get("Content-Type")).toContain("application/json");
    const entry: TasksRequest = {
      method: request.method,
      target: listId === undefined ? "lists" : decodeURIComponent(listId),
      query: Object.fromEntries(url.searchParams),
      token: request.headers.get("Authorization")?.replace("Bearer ", "") ?? "",
      ...(taskId !== undefined && { taskId: decodeURIComponent(taskId) }),
      ...(writes && { body: await request.json() }),
    };
    seen.requests.push(entry);

    seen.maxInFlight = Math.max(seen.maxInFlight, ++inFlight);
    try {
      await new Promise((resolve) => setTimeout(resolve, 0));
      const intercepted = await intercept?.(entry);
      if (intercepted !== undefined) return intercepted;
    } finally {
      inFlight--;
    }
    if (listId === undefined) return page(lists, entry.query, 1000, 1000);
    if (writes) {
      if (!lists.some((list) => list.id === entry.target)) return tasksError(404, "notFound");
      return write((tasks[entry.target] ??= []), entry, assigned);
    }
    const items = (tasks[entry.target] ?? []).filter((task) => matches(task, entry.query));
    return page(items, entry.query, 20, 100);
  });
  return seen;
}
