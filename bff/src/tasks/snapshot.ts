import { ApiError } from "../errors";
import type { GoogleTasksClient } from "../google/tasks-client";
import { nextPageToken, pageItems, type Task, type TaskList, toTask, toTaskList } from "./google-model";

/** Google の1ページの上限（tasks.list）。tasklists.list も同じにそろえる。 */
const PAGE_SIZE = "100";
/** 1リストで返すタスクの上限（D4）。未完了と完了を合わせて数え、未完了を先に残す。 */
const MAX_TASKS_PER_LIST = 1000;
/**
 * 1回にまとめる GET の数。Tasks API の文書に上限の記載はないので、
 * Gmail の文書が勧める「50まで」（それより多いと回数制限に当たりやすい）にそろえる。
 */
export const BATCH_SIZE = 50;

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

type Fetched = { tasks: Task[]; truncated: boolean };

/** 1つのリストの「未完了」か「完了」の取得。続きのページがある間、残る。 */
type Job = Fetched & {
  readonly listId: string;
  readonly filter: Readonly<Record<string, string>>;
  readonly keep: (task: Task) => boolean;
  received: number;
  pageToken: string | null;
};

/**
 * すべてのリストのタスクを取る。未完了は全部、完了は completedMin（ミリ秒）以降だけで、null なら取らない。
 *
 * 全リストの1ページ目をまとめて取り、続きがあるものだけを次の回でまとめる。まとめた呼び出しは1つずつ順に送る。
 * 1つでも失敗したら全体を失敗にし（D6）、残りは送らない。
 */
export async function fetchTasks(
  client: GoogleTasksClient,
  lists: readonly TaskList[],
  completedMin: number | null,
): Promise<Fetched> {
  const start = (listId: string, filter: Job["filter"], keep: Job["keep"]): Job => ({
    listId,
    filter,
    keep,
    tasks: [],
    received: 0,
    pageToken: null,
    truncated: false,
  });
  const open = new Map(
    lists.map(({ id }) => [id, start(id, { showCompleted: "false" }, (task) => task.status === "needsAction")]),
  );
  const completed = new Map(
    completedMin === null
      ? []
      : lists.map(({ id }) => [
          id,
          start(
            id,
            { showCompleted: "true", showHidden: "true", completedMin: new Date(completedMin).toISOString() },
            (task) => task.completedAt !== null,
          ),
        ]),
  );

  let active = lists.flatMap(({ id }) => [open.get(id), completed.get(id)].filter((job) => job !== undefined));
  while (active.length > 0) {
    for (let i = 0; i < active.length; i += BATCH_SIZE) {
      await runBatch(client, active.slice(i, i + BATCH_SIZE), lists.length);
    }
    active = active.filter((job) => job.pageToken !== null && !job.truncated);
  }
  return mergeFetched(lists, open, completed);
}

async function runBatch(client: GoogleTasksClient, jobs: readonly Job[], listCount: number): Promise<void> {
  const pages = await client.getMany(
    jobs.map(({ listId, filter, pageToken }) => ({
      path: `lists/${encodeURIComponent(listId)}/tasks`,
      query: {
        maxResults: PAGE_SIZE,
        showDeleted: "false",
        showAssigned: "false", // D12
        ...filter,
        ...(pageToken !== null && { pageToken }),
      },
    })),
  );

  const failedLists = new Set<string>();
  jobs.forEach((job, index) => {
    try {
      const page = pages[index];
      if (page === undefined || page instanceof Error) throw page;
      readPage(job, page);
    } catch (err) {
      // 許可の取り消しや回数制限は、502 に丸めずにそのまま伝える
      if (!(err instanceof ApiError && err.code === "UPSTREAM_ERROR")) throw err;
      failedLists.add(job.listId);
    }
  });
  if (failedLists.size > 0) {
    throw new ApiError(502, "UPSTREAM_ERROR", `tasks.list failed for ${failedLists.size} of ${listCount} lists`);
  }
}

function readPage(job: Job, page: Record<string, unknown>): void {
  const items = pageItems(page);
  job.received += items.length;
  for (const item of items) {
    const task = toTask(item, job.listId);
    if (task !== null && job.keep(task)) job.tasks.push(task);
  }
  job.pageToken = nextPageToken(page);
  job.truncated = job.pageToken !== null && job.received >= MAX_TASKS_PER_LIST;
}

/** リストごとの未完了と完了を、1リスト1,000件までにして、1つにまとめる。 */
function mergeFetched(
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
