import { ApiError } from "../errors";
import type { GoogleTasksClient } from "../google/tasks-client";
import { nextPageToken, pageItems, type Task, type TaskList, toTask, toTaskList } from "./google-model";

/** Google の1ページの上限（tasks.list）。tasklists.list も同じにそろえる。 */
export const PAGE_SIZE = "100";
/** 1リストで返すタスクの上限（D4）。未完了と完了を合わせて数え、未完了を先に残す。 */
export const MAX_TASKS_PER_LIST = 1000;
/** 同時に進める取得の数。Workers が同時に応答を待てる接続は6本まで。 */
const CONCURRENCY = 6;

/** リスト一覧を全ページ取る。 */
export async function fetchTaskLists(client: GoogleTasksClient): Promise<TaskList[]> {
  const lists: TaskList[] = [];
  let pageToken: string | null = null;
  do {
    const page: Record<string, unknown> = await client.get("users/@me/lists", {
      maxResults: PAGE_SIZE,
      ...(pageToken !== null && { pageToken }),
    });
    lists.push(...pageItems(page).map(toTaskList));
    pageToken = nextPageToken(page);
  } while (pageToken !== null);
  return lists;
}

export type Fetched = { tasks: Task[]; truncated: boolean };

/**
 * すべてのリストのタスクを取る。未完了は全部、完了は completedMin（ミリ秒）以降だけで、null なら取らない。
 *
 * 1つでも失敗したら全体を失敗にする（D6）。そのときは、まだ始めていない取得をやめる。
 */
export async function fetchTasks(
  client: GoogleTasksClient,
  lists: readonly TaskList[],
  completedMin: number | null,
): Promise<Fetched> {
  const open = new Map<string, Fetched>();
  const completed = new Map<string, Fetched>();
  const jobs = lists.flatMap(({ id }) => [
    { listId: id, run: async () => open.set(id, await fetchOpenTasks(client, id)) },
    ...(completedMin === null
      ? []
      : [{ listId: id, run: async () => completed.set(id, await fetchCompletedTasks(client, id, completedMin)) }]),
  ]);

  const failedLists = new Set<string>();
  let fatal: unknown = null;
  const queue = jobs.values(); // 6本で1つのイテレーターを分け合う
  const worker = async () => {
    for (const { listId, run } of queue) {
      try {
        await run();
      } catch (err) {
        if (err instanceof ApiError && err.code === "UPSTREAM_ERROR") failedLists.add(listId);
        // 許可の取り消しや回数制限は、502 に丸めずにそのまま伝える
        else fatal ??= err;
      }
      if (fatal !== null || failedLists.size > 0) return;
    }
  };
  await Promise.all(Array.from({ length: CONCURRENCY }, worker));
  if (fatal !== null) throw fatal;
  if (failedLists.size > 0) {
    throw new ApiError(502, "UPSTREAM_ERROR", `tasks.list failed for ${failedLists.size} of ${lists.length} lists`);
  }

  return mergeFetched(lists, open, completed);
}

/** リストごとの未完了と完了を、1リスト1,000件までにして、1つにまとめる。 */
export function mergeFetched(
  lists: readonly TaskList[],
  open: ReadonlyMap<string, Fetched>,
  completed: ReadonlyMap<string, Fetched>,
): Fetched {
  let truncated = false;
  // 取っている間に完了・移動したタスクは2回現れることがあるので、新しいほうだけを残す
  const byId = new Map<string, Task>();
  for (const { id } of lists) {
    const parts = [open.get(id), completed.get(id)].filter((part) => part !== undefined);
    const tasks = parts.flatMap((part) => part.tasks);
    truncated ||= tasks.length > MAX_TASKS_PER_LIST || parts.some((part) => part.truncated);
    for (const task of tasks.slice(0, MAX_TASKS_PER_LIST)) {
      const seen = byId.get(task.id);
      if (seen === undefined || Date.parse(seen.updatedAt) <= Date.parse(task.updatedAt)) byId.set(task.id, task);
    }
  }
  return { tasks: [...byId.values()], truncated };
}

const fetchOpenTasks = (client: GoogleTasksClient, listId: string) =>
  fetchPages(client, listId, { showCompleted: "false" }, (task) => task.status === "needsAction");

const fetchCompletedTasks = (client: GoogleTasksClient, listId: string, completedMin: number) =>
  fetchPages(
    client,
    listId,
    // Google のアプリで完了したタスクは非表示の扱いなので、showHidden も要る
    { showCompleted: "true", showHidden: "true", completedMin: new Date(completedMin).toISOString() },
    // completedMin を渡したときに未完了も混ざるかは文書にないので、ここで除く
    (task) => task.completedAt !== null,
  );

/** 1つのリストを、続きがなくなるか1,000件に届くまで取る。まだ続きがあれば truncated を true にする。 */
async function fetchPages(
  client: GoogleTasksClient,
  listId: string,
  filter: Readonly<Record<string, string>>,
  keep: (task: Task) => boolean,
): Promise<Fetched> {
  const tasks: Task[] = [];
  let received = 0;
  let pageToken: string | null = null;
  do {
    const page: Record<string, unknown> = await client.get(`lists/${encodeURIComponent(listId)}/tasks`, {
      maxResults: PAGE_SIZE,
      showDeleted: "false",
      showAssigned: "false", // D12
      ...filter,
      ...(pageToken !== null && { pageToken }),
    });
    const items = pageItems(page);
    received += items.length;
    for (const item of items) {
      const task = toTask(item, listId);
      if (task !== null && keep(task)) tasks.push(task);
    }
    pageToken = nextPageToken(page);
  } while (pageToken !== null && received < MAX_TASKS_PER_LIST);
  return { tasks, truncated: pageToken !== null };
}
