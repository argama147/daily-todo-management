// Google Tasks API の代わり。公式の文書にある絞り込み、ページ送り、追加、部分的な変更、移動、削除だけをまねる。本物の Google には接続しない。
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
  /** 1つのタスクを指す要求だけに入る。POST なら移動 */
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
  /** まとめた呼び出し（batch）の全体の応答を差し替える。parts は中の応答で、undefined を返せば、ふつうに答える */
  batch?: (parts: string[], boundary: string) => Response | Promise<Response> | undefined;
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

/**
 * tasks.move。parent を省くと一番上の階層へ、previous を省くと先頭へ移す。移した後のタスクを返す。
 * 同じ親を持つタスクは、配列の順が手動順。
 */
function move(
  lists: RawList[],
  tasks: Record<string, RawTask[]>,
  { target, taskId, query }: TasksRequest,
  { completed: _, ...assigned }: Record<string, unknown>,
): Response {
  const { parent, previous, destinationTasklist = target } = query;
  const task = tasks[target]?.find(({ id }) => id === taskId);
  if (task === undefined || !lists.some(({ id }) => id === destinationTasklist)) return tasksError(404, "notFound");
  // 完了して非表示のタスクは、先頭にしか置けず、親も持てない
  if (task.status === "completed" && task.hidden === true && (parent ?? previous) !== undefined) {
    return tasksError(400, "invalid");
  }

  tasks[target] = (tasks[target] ?? []).filter((other) => other !== task);
  const others = tasks[destinationTasklist] ?? [];
  const siblings = others.filter((other) => other.parent === parent);
  const index = previous === undefined ? 0 : siblings.findIndex(({ id }) => id === previous) + 1;
  expect(index > 0 || previous === undefined).toBe(true);
  const { parent: __, ...rest } = task;
  const ordered = siblings.toSpliced(index, 0, { ...rest, ...(parent !== undefined && { parent }) });
  const placed = ordered.map((other, i): RawTask => ({
    ...other,
    position: String(i).padStart(20, "0"),
    ...(other.id === taskId && assigned),
  }));
  tasks[destinationTasklist] = [...others.filter((other) => other.parent !== parent), ...placed];
  return Response.json(placed[index]);
}

/** 応答1つを、batch の応答の部分にする。形は、2026-12-31 に本物の https://tasks.googleapis.com/batch が返したものにそろえた。 */
async function toPart(id: string, res: Response): Promise<string> {
  const retryAfter = res.headers.get("Retry-After");
  return [
    "Content-Type: application/http",
    `Content-ID: <response-${id}>`,
    "",
    `HTTP/1.1 ${res.status} ${res.status === 200 ? "OK" : "Error"}`,
    ...(retryAfter === null ? [] : [`Retry-After: ${retryAfter}`]),
    "Vary: Origin",
    "Content-Type: application/json; charset=UTF-8",
    "",
    await res.text(),
  ].join("\r\n");
}

/** batch の要求を読み、中の GET を1つずつ handle に渡す。外側の Authorization は、中の要求にも効く。 */
async function handleBatch(
  request: Request,
  handle: (input: string, init: RequestInit) => Promise<Response>,
  respond: FakeOptions["batch"],
): Promise<Response> {
  expect(request.method).toBe("POST");
  const sent = /^multipart\/mixed; boundary=(\S+)$/.exec(request.headers.get("Content-Type") ?? "")?.[1];
  const body = await request.text();
  expect(body.endsWith(`\r\n--${sent}--\r\n`)).toBe(true);
  const sentParts = body.slice(0, body.lastIndexOf(`--${sent}--`)).split(`--${sent}\r\n`).slice(1);
  expect(sentParts.length).toBeGreaterThan(0);
  expect(sentParts.length).toBeLessThanOrEqual(50);
  const Authorization = request.headers.get("Authorization") ?? "";
  const parts = await Promise.all(
    sentParts.map(async (part) => {
      const [, id = "", path = ""] =
        /^Content-Type: application\/http\r\nContent-ID: <([^>]+)>\r\n\r\nGET (\/tasks\/v1\/\S+) HTTP\/1\.1\r\nAccept: application\/json\r\n\r\n\r\n$/.exec(
          part,
        ) ?? [];
      expect(path).not.toBe("");
      return toPart(id, await handle(`https://tasks.googleapis.com${path}`, { headers: { Authorization } }));
    }),
  );
  // 本物は順番を約束していないので、逆の順で返す
  parts.reverse();
  const boundary = "batch_response-1";
  return (
    (await respond?.(parts, boundary)) ??
    new Response(`\r\n${parts.map((part) => `--${boundary}\r\n${part}\r\n`).join("")}--${boundary}--\r\n`, {
      headers: { "Content-Type": `multipart/mixed; boundary=${boundary}` },
    })
  );
}

/**
 * 戻り値の requests に、Tasks API に届いた要求が順に入る（batch は中の要求を1つずつ数える）。refreshes はトークンを取り直した回数。
 * fetches は外への呼び出しの回数で、batch は1回、トークンの取り直しも1回と数える（Workers の上限と同じ数え方）。
 */
export function mockTasksApi({ lists, tasks = {}, assigned = {}, intercept, token, batch }: FakeOptions) {
  const seen = { requests: [] as TasksRequest[], refreshes: 0, maxInFlight: 0, fetches: 0 };
  let inFlight = 0;
  vi.spyOn(globalThis, "fetch").mockImplementation((input, init) => {
    seen.fetches++;
    const request = new Request(input, init);
    if (request.url === "https://tasks.googleapis.com/batch") return handleBatch(request, handle, batch);
    return handle(input, init);
  });
  const handle = async (input: RequestInfo | URL, init?: RequestInit): Promise<Response> => {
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
    const [, listId, taskId, moves] = /^lists\/([^/]+)\/tasks(?:\/([^/]+)(\/move)?)?$/.exec(path) ?? [];
    if (listId === undefined) expect(path).toBe("users/@me/lists");
    expect(["GET", "POST", "PATCH", "DELETE"]).toContain(request.method);
    // 変更と削除はタスクを、追加はリストを指す。タスクを指す POST は移動だけ
    if (request.method === "PATCH" || request.method === "DELETE") expect(taskId).toBeDefined();
    expect(moves !== undefined).toBe(request.method === "POST" && taskId !== undefined);
    // ボディがあるのは、追加と変更だけ
    const body = await request.text();
    const writes = request.method === "PATCH" || (request.method === "POST" && taskId === undefined);
    expect(request.headers.get("Content-Type")).toEqual(writes ? expect.stringContaining("application/json") : null);
    if (!writes) expect(body).toBe("");
    // 移動のボディは空でも付ける。Content-Length がないと、本物の Google は 411 で断る
    if (moves !== undefined) expect(init?.body).toHaveLength(0);
    const entry: TasksRequest = {
      method: request.method,
      target: listId === undefined ? "lists" : decodeURIComponent(listId),
      query: Object.fromEntries(url.searchParams),
      token: request.headers.get("Authorization")?.replace("Bearer ", "") ?? "",
      ...(taskId !== undefined && { taskId: decodeURIComponent(taskId) }),
      ...(writes && { body: JSON.parse(body) as unknown }),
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
    if (moves !== undefined) return move(lists, tasks, entry, assigned);
    if (writes) {
      if (!lists.some((list) => list.id === entry.target)) return tasksError(404, "notFound");
      return write((tasks[entry.target] ??= []), entry, assigned);
    }
    if (entry.taskId !== undefined) {
      const task = tasks[entry.target]?.find(({ id }) => id === entry.taskId);
      if (task === undefined) return tasksError(404, "notFound");
      if (entry.method === "GET") return Response.json(task);
      tasks[entry.target] = (tasks[entry.target] ?? []).filter((other) => other !== task);
      return new Response(null, { status: 204 });
    }
    const items = (tasks[entry.target] ?? []).filter((task) => matches(task, entry.query));
    return page(items, entry.query, 20, 100);
  };
  return seen;
}
