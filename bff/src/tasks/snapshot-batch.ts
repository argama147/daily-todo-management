import { ApiError } from "../errors";
import type { GoogleTasksClient } from "../google/tasks-client";
import { nextPageToken, pageItems, type Task, type TaskList, toTask } from "./google-model";
import { type Fetched, MAX_TASKS_PER_LIST, mergeFetched, PAGE_SIZE } from "./snapshot";

/**
 * 1回にまとめる GET の数。Tasks API の文書に上限の記載はないので、
 * Gmail の文書が勧める「50まで」（それより多いと回数制限に当たりやすい）にそろえる。
 */
export const BATCH_SIZE = 50;

/** 1つのリストの「未完了」か「完了」の取得。続きのページがある間、残る。 */
type Job = Fetched & {
  readonly listId: string;
  readonly filter: Readonly<Record<string, string>>;
  readonly keep: (task: Task) => boolean;
  received: number;
  pageToken: string | null;
};

/**
 * 試し: snapshot.ts の fetchTasks と同じ結果を、まとめた呼び出し（batch）で取る。まだ T1 からは使っていない。
 *
 * 全リストの1ページ目をまとめて取り、続きがあるものだけを次の回でまとめる。まとめた呼び出しは1つずつ順に送る。
 * 1つでも失敗したら全体を失敗にし（D6）、残りは送らない。
 */
export async function fetchTasksInBatches(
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
