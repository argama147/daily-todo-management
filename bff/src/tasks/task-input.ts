import type { Context } from "hono";
import type { components } from "../generated/openapi";
import { invalidArgument, type JsonBody, readBody, requiredString } from "../request-body";

type Schemas = components["schemas"];

const MAX_TITLE_LENGTH = 1024;
const MAX_NOTES_LENGTH = 8192;

/** Google に送るタスク。PATCH では、キーがない項目は変わらず、null の項目は消える。 */
type GoogleTaskInput = {
  title?: string;
  notes?: string | null;
  due?: string | null;
  status?: Schemas["TaskStatus"];
  completed?: null;
};

/** T3 のボディを読み、tasks.insert に送る形にする。 */
export async function readCreateTask(c: Context): Promise<GoogleTaskInput> {
  const body = await readBody(c, ["title", "notes", "due"] satisfies (keyof Schemas["CreateTaskRequest"])[]);
  if (body.title === undefined) throw invalidArgument("title is required", "title");
  const { notes, due, ...rest } = readFields(body);
  return { ...rest, ...(notes != null && { notes }), ...(due != null && { due }) };
}

/** T4 のボディを読み、tasks.patch に送る形にする。 */
export async function readUpdateTask(c: Context): Promise<GoogleTaskInput> {
  const body = await readBody(c, ["title", "notes", "due", "status"] satisfies (keyof Schemas["UpdateTaskRequest"])[]);
  if (Object.keys(body).length === 0) throw invalidArgument("request body must contain at least one field", null);
  return readFields(body);
}

/** T5 のボディを読む。どの項目も省略でき、previousId は null か省略なら先頭。 */
export async function readMoveTask(c: Context): Promise<{ destinationListId?: string; previousId: string | null }> {
  const body = await readBody(c, ["destinationListId", "previousId"] satisfies (keyof Schemas["MoveTaskRequest"])[]);
  const { previousId = null } = body;
  if (previousId !== null && typeof previousId !== "string") {
    throw invalidArgument("previousId must be a string or null", "previousId");
  }
  return {
    ...(body.destinationListId !== undefined && { destinationListId: requiredString(body, "destinationListId") }),
    // 契約は空の文字列も受ける。ID ではないので、先頭にする
    previousId: previousId || null,
  };
}

/** ボディにある項目だけを確かめて、Google の形にする。 */
function readFields({ title, notes, due, status }: JsonBody): GoogleTaskInput {
  return {
    ...(title !== undefined && { title: parseTitle(title) }),
    ...(notes !== undefined && { notes: parseNotes(notes) }),
    ...(due !== undefined && { due: parseDue(due) }),
    ...(status !== undefined && parseStatus(status)),
  };
}

function parseTitle(value: unknown): string {
  if (typeof value !== "string") throw invalidArgument("title must be a string", "title");
  if (!/\S/.test(value)) throw invalidArgument("title must not be blank", "title");
  return limited(value, MAX_TITLE_LENGTH, "title");
}

/** 空のメモは、メモがないのと同じにする。 */
function parseNotes(value: unknown): string | null {
  if (value === null) return null;
  if (typeof value !== "string") throw invalidArgument("notes must be a string or null", "notes");
  return limited(value, MAX_NOTES_LENGTH, "notes") || null;
}

/** 期限は日付だけ（Q1）。Google には UTC の0時で送る。 */
function parseDue(value: unknown): string | null {
  if (value === null) return null;
  const due = `${String(value)}T00:00:00.000Z`;
  const valid =
    typeof value === "string" &&
    /^\d{4}-\d{2}-\d{2}$/.test(value) &&
    !Number.isNaN(Date.parse(due)) &&
    new Date(due).toISOString() === due; // 2月30日のような日付は、読めても別の日になる
  if (!valid) throw invalidArgument("due must be a date (YYYY-MM-DD) or null", "due");
  return due;
}

/** 完了の時刻は Google が付ける。取消では、残った時刻を BFF が消す。 */
function parseStatus(value: unknown): Pick<GoogleTaskInput, "status" | "completed"> {
  if (value === "completed") return { status: value };
  if (value === "needsAction") return { status: value, completed: null };
  throw invalidArgument("status must be needsAction or completed", "status");
}

/** 長さは契約（JSON Schema の maxLength）と同じく、絵文字も1文字と数える。 */
function limited(value: string, max: number, field: string): string {
  if ([...value].length > max) throw invalidArgument(`${field} must be at most ${max} characters`, field);
  return value;
}
