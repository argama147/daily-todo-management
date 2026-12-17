import type { operations } from "./generated/openapi";

export type OperationId = keyof operations;

type Route = {
  readonly operationId: OperationId;
  readonly method: "GET" | "POST" | "PATCH" | "DELETE";
  /** Hono のパスの書き方（:listId など）。openapi.yaml の paths と同じ並び。 */
  readonly path: string;
};

/**
 * /api/v1 の9本（api/openapi.yaml）。中身はまだ作らず、どれも 501 を返す（I6）。
 * satisfies で、openapi.yaml の operationId がすべてそろっていることを型で確かめる。
 */
export const ROUTES = [
  { operationId: "authGoogle", method: "POST", path: "/api/v1/auth/google" },
  { operationId: "authRefresh", method: "POST", path: "/api/v1/auth/refresh" },
  { operationId: "authSignout", method: "POST", path: "/api/v1/auth/signout" },
  { operationId: "getSnapshot", method: "GET", path: "/api/v1/snapshot" },
  { operationId: "listTaskLists", method: "GET", path: "/api/v1/lists" },
  { operationId: "createTask", method: "POST", path: "/api/v1/lists/:listId/tasks" },
  { operationId: "updateTask", method: "PATCH", path: "/api/v1/lists/:listId/tasks/:taskId" },
  { operationId: "moveTask", method: "POST", path: "/api/v1/lists/:listId/tasks/:taskId/move" },
  { operationId: "deleteTask", method: "DELETE", path: "/api/v1/lists/:listId/tasks/:taskId" },
] as const satisfies readonly Route[];

type MissingOperations = Exclude<OperationId, (typeof ROUTES)[number]["operationId"]>;
// openapi.yaml にエンドポイントが増えて ROUTES に足し忘れると、ここで型エラーになる
const allOperationsCovered: MissingOperations extends never ? true : MissingOperations = true;
void allOperationsCovered;
