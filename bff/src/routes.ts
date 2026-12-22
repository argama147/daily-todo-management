import type { operations } from "./generated/openapi";

export type OperationId = keyof operations;

type Route = {
  readonly operationId: OperationId;
  readonly method: "GET" | "POST" | "PATCH" | "DELETE";
  /** Hono のパスの書き方（:listId など）。openapi.yaml の paths と同じ並び。 */
  readonly path: string;
  /** Bearer の確認が要るか。openapi.yaml の security と同じ（A1・A2 だけは要らない）。 */
  readonly auth: "bearer" | "none";
};

/**
 * /api/v1 の9本（api/openapi.yaml）。中身を作ったルートは app.ts の handlers に足し、残りは 501 を返す。
 * satisfies で、openapi.yaml の operationId がすべてそろっていることを型で確かめる。
 */
export const ROUTES = [
  { operationId: "authGoogle", method: "POST", path: "/api/v1/auth/google", auth: "none" },
  { operationId: "authRefresh", method: "POST", path: "/api/v1/auth/refresh", auth: "none" },
  { operationId: "authSignout", method: "POST", path: "/api/v1/auth/signout", auth: "bearer" },
  { operationId: "getSnapshot", method: "GET", path: "/api/v1/snapshot", auth: "bearer" },
  { operationId: "listTaskLists", method: "GET", path: "/api/v1/lists", auth: "bearer" },
  { operationId: "createTask", method: "POST", path: "/api/v1/lists/:listId/tasks", auth: "bearer" },
  { operationId: "updateTask", method: "PATCH", path: "/api/v1/lists/:listId/tasks/:taskId", auth: "bearer" },
  { operationId: "moveTask", method: "POST", path: "/api/v1/lists/:listId/tasks/:taskId/move", auth: "bearer" },
  { operationId: "deleteTask", method: "DELETE", path: "/api/v1/lists/:listId/tasks/:taskId", auth: "bearer" },
] as const satisfies readonly Route[];

type MissingOperations = Exclude<OperationId, (typeof ROUTES)[number]["operationId"]>;
// openapi.yaml にエンドポイントが増えて ROUTES に足し忘れると、ここで型エラーになる
const allOperationsCovered: MissingOperations extends never ? true : MissingOperations = true;
void allOperationsCovered;
