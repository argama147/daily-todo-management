import type { Handler } from "hono";
import type { AppEnv } from "../app";
import type { Clock } from "../clock";
import { ApiError } from "../errors";
import type { components } from "../generated/openapi";
import { GoogleTasksClient } from "../google/tasks-client";
import { fetchTaskLists, fetchTasks } from "./snapshot";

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
