import type { Handler } from "hono";
import type { AppEnv } from "../app";
import type { Clock } from "../clock";
import { ApiError } from "../errors";
import type { components } from "../generated/openapi";
import { GoogleTasksClient } from "../google/tasks-client";
import { type Task, toTask } from "./google-model";
import { fetchTaskLists, fetchTasks } from "./snapshot";
import { readCreateTask, readMoveTask, readUpdateTask } from "./task-input";

type Schemas = components["schemas"];

/** RFC 3339 の UTC（末尾 Z）。端末の Instant.toString() は、小数部が0桁から9桁まである。 */
const UTC_INSTANT_PATTERN = /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d{1,9})?Z$/;

function parseUtcInstant(value: string, field: string): number {
  const millis = UTC_INSTANT_PATTERN.test(value) ? Date.parse(value) : Number.NaN;
  // 2月30日のような日付は、読めても別の日になる
  if (Number.isNaN(millis) || new Date(millis).toISOString().slice(0, 19) !== value.slice(0, 19)) {
    throw new ApiError(400, "INVALID_ARGUMENT", `${field} must be an RFC 3339 UTC timestamp`, { field });
  }
  return millis;
}

/** T1 GET /api/v1/snapshot */
export const getSnapshot =
  (now: Clock): Handler<AppEnv> =>
  async (c) => {
    const completedMin = c.req.query("completedMin") ?? null;
    const completedMinMillis = completedMin === null ? null : parseUtcInstant(completedMin, "completedMin");
    // 取り終えた時刻にすると、取っている間の変更まで入っているように見えるので、始めた時刻にする
    const fetchedAt = new Date(now()).toISOString();

    const client = new GoogleTasksClient(c.env, c.get("session"), now);
    const lists = await fetchTaskLists(client);
    const { tasks, truncated } = await fetchTasks(client, lists, completedMinMillis);

    c.header("Cache-Control", "no-store");
    return c.json({ lists, tasks, completedMin, fetchedAt, truncated } satisfies Schemas["Snapshot"], 200);
  };

/** T2 GET /api/v1/lists */
export const listTaskLists =
  (now: Clock): Handler<AppEnv> =>
  async (c) => {
    const lists = await fetchTaskLists(new GoogleTasksClient(c.env, c.get("session"), now));
    c.header("Cache-Control", "no-store");
    return c.json({ lists } satisfies Schemas["TaskListsResponse"], 200);
  };

const tasksPath = (listId: string) => `lists/${encodeURIComponent(listId)}/tasks`;
const taskPath = (listId: string, taskId: string) => `${tasksPath(listId)}/${encodeURIComponent(taskId)}`;

const TASK_NOT_FOUND = "task not found";

/** 1つのタスクの応答を契約の形にする。削除済みは、消えたものとして扱う。割り当てタスクは一覧にも出さない（D12）。 */
function toExistingTask(raw: Record<string, unknown>, listId: string): Task {
  const task = toTask(raw, listId);
  if (task === null) throw new ApiError(404, "NOT_FOUND", TASK_NOT_FOUND);
  return task;
}

/** T3 POST /api/v1/lists/{listId}/tasks */
export const createTask =
  (now: Clock): Handler<AppEnv, "/:listId"> =>
  async (c) => {
    const listId = c.req.param("listId");
    const input = await readCreateTask(c);
    const client = new GoogleTasksClient(c.env, c.get("session"), now);
    const created = await client.write("POST", tasksPath(listId), input, { notFound: "task list not found" });
    const task = toTask(created, listId);
    if (task === null) throw new ApiError(502, "UPSTREAM_ERROR", "google task is malformed");
    c.header("Cache-Control", "no-store");
    return c.json({ task } satisfies Schemas["TaskResponse"], 201);
  };

/** T4 PATCH /api/v1/lists/{listId}/tasks/{taskId} */
export const updateTask =
  (now: Clock): Handler<AppEnv, "/:listId/:taskId"> =>
  async (c) => {
    const { listId, taskId } = c.req.param();
    const input = await readUpdateTask(c);
    const client = new GoogleTasksClient(c.env, c.get("session"), now);
    const updated = await client.write("PATCH", taskPath(listId, taskId), input, { notFound: TASK_NOT_FOUND });
    const task = toExistingTask(updated, listId);
    c.header("Cache-Control", "no-store");
    return c.json({ task } satisfies Schemas["TaskResponse"], 200);
  };

/** T5 POST /api/v1/lists/{listId}/tasks/{taskId}/move */
export const moveTask =
  (now: Clock): Handler<AppEnv, "/:listId/:taskId"> =>
  async (c) => {
    const { listId, taskId } = c.req.param();
    const { destinationListId = listId, previousId } = await readMoveTask(c);
    const client = new GoogleTasksClient(c.env, c.get("session"), now);
    const path = taskPath(listId, taskId);

    const raw = await client.getTask(path, { notFound: TASK_NOT_FOUND });
    const current = toExistingTask(raw, listId);
    if (current.status === "completed" && raw.hidden === true && previousId !== null) {
      throw new ApiError(400, "MOVE_NOT_ALLOWED", "hidden completed tasks can only be moved to the top");
    }

    const toOtherList = destinationListId !== listId;
    const moved = await client.move(
      `${path}/move`,
      {
        // Google は parent を省くと一番上の階層へ移す。並べ替えでは今の親を渡し、サブタスクを親から外さない
        ...(!toOtherList && current.parentId !== null && { parent: current.parentId }),
        ...(toOtherList && { destinationTasklist: destinationListId }),
        ...(previousId !== null && { previous: previousId }),
      },
      { notFound: toOtherList ? "destination task list not found" : "task or its new neighbor not found" },
    );
    const task = toExistingTask(moved, destinationListId);
    c.header("Cache-Control", "no-store");
    return c.json({ task } satisfies Schemas["TaskResponse"], 200);
  };

/** T6 DELETE /api/v1/lists/{listId}/tasks/{taskId} */
export const deleteTask =
  (now: Clock): Handler<AppEnv, "/:listId/:taskId"> =>
  async (c) => {
    const { listId, taskId } = c.req.param();
    await new GoogleTasksClient(c.env, c.get("session"), now).delete(taskPath(listId, taskId));
    return c.body(null, 204);
  };
