import { ApiError } from "../errors";
import type { components } from "../generated/openapi";
import { asObject } from "../google/http";

export type TaskList = components["schemas"]["TaskList"];
export type Task = components["schemas"]["Task"];

const malformed = (what: string) => new ApiError(502, "UPSTREAM_ERROR", `google ${what} is malformed`);

const stringOrNull = (value: unknown): string | null => (typeof value === "string" ? value : null);

/** Google の時刻（RFC 3339）を、契約の形（UTC、末尾 Z）にする。すでにその形なら変えない。読めなければ null。 */
function instantOrNull(value: unknown): string | null {
  if (typeof value !== "string" || Number.isNaN(Date.parse(value))) return null;
  return value.endsWith("Z") ? value : new Date(value).toISOString();
}

/** 応答の items。空のとき、Google は items を省く。 */
export function pageItems(page: Record<string, unknown>): unknown[] {
  const { items = [] } = page;
  if (!Array.isArray(items)) throw malformed("page");
  return items;
}

export const nextPageToken = (page: Record<string, unknown>): string | null => stringOrNull(page.nextPageToken) || null;

export function toTaskList(value: unknown): TaskList {
  const raw = asObject(value);
  const id = stringOrNull(raw?.id);
  const updatedAt = instantOrNull(raw?.updated);
  if (!id || updatedAt === null) throw malformed("task list");
  return { id, title: stringOrNull(raw?.title) ?? "", updatedAt };
}

/**
 * Google のタスクを契約の形にする。削除済みと割り当てタスク（D12）は null。
 * どちらも要求の時点で除いてあるので、ここは念のため。
 */
export function toTask(value: unknown, listId: string): Task | null {
  const raw = asObject(value);
  if (raw?.deleted === true || raw?.assignmentInfo != null) return null;
  const id = stringOrNull(raw?.id);
  const updatedAt = instantOrNull(raw?.updated);
  if (!id || updatedAt === null) throw malformed("task");
  const completed = raw?.status === "completed";
  return {
    id,
    listId,
    title: stringOrNull(raw?.title) ?? "",
    notes: stringOrNull(raw?.notes) || null,
    status: completed ? "completed" : "needsAction",
    // Google の due は時刻つきでも、意味があるのは日付だけ（Q1）
    due: stringOrNull(raw?.due)?.slice(0, 10) || null,
    completedAt: completed ? instantOrNull(raw?.completed) : null,
    parentId: stringOrNull(raw?.parent) || null,
    position: stringOrNull(raw?.position) ?? "",
    updatedAt,
    etag: stringOrNull(raw?.etag) ?? "",
    webViewLink: stringOrNull(raw?.webViewLink) || null,
  };
}
