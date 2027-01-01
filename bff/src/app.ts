import { type Handler, Hono } from "hono";
import { authGoogle, authRefresh, authSignout } from "./auth/handlers";
import type { Session } from "./auth/sessions";
import type { Clock } from "./clock";
import { ApiError, errorResponse } from "./errors";
import { appVersion } from "./middleware/app-version";
import { bearerAuth } from "./middleware/bearer-auth";
import { requestId } from "./middleware/request-id";
import { type OperationId, ROUTES } from "./routes";
import { createTask, deleteTask, getSnapshot, listTaskLists, moveTask, updateTask } from "./tasks/handlers";

export type AppEnv = {
  Bindings: Env;
  Variables: {
    requestId: string;
    /** Bearer の確認を通ったルートだけに入る（routes.ts の auth が "bearer"）。 */
    session: Session;
  };
};

export function createApp({ now = Date.now }: { now?: Clock } = {}) {
  const app = new Hono<AppEnv>();
  const handlers: Record<OperationId, Handler<AppEnv>> = {
    authGoogle: authGoogle(now),
    authRefresh: authRefresh(now),
    authSignout: authSignout(now),
    getSnapshot: getSnapshot(now),
    listTaskLists: listTaskLists(now),
    createTask: createTask(now),
    updateTask: updateTask(now),
    moveTask: moveTask(now),
    deleteTask: deleteTask(now),
  };

  app.use("*", requestId());
  app.use("/api/v1/*", appVersion());

  for (const route of ROUTES) {
    if (route.auth === "bearer") app.on(route.method, route.path, bearerAuth(now));
    app.on(route.method, route.path, handlers[route.operationId]);
  }

  app.notFound((c) => errorResponse(c, 404, "NOT_FOUND", "route not found"));

  app.onError((err, c) => {
    if (err instanceof ApiError) return errorResponse(c, err.status, err.code, err.message, err.options);
    console.error(err);
    return errorResponse(c, 500, "INTERNAL", "unexpected error");
  });

  return app;
}
