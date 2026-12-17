import { Hono } from "hono";
import { errorResponse } from "./errors";
import { appVersion } from "./middleware/app-version";
import { requestId } from "./middleware/request-id";
import { ROUTES } from "./routes";

export type AppEnv = {
  Bindings: Env;
  Variables: { requestId: string };
};

export function createApp() {
  const app = new Hono<AppEnv>();

  app.use("*", requestId());
  app.use("/api/v1/*", appVersion());

  for (const route of ROUTES) {
    app.on(route.method, route.path, (c) =>
      // 未実装の印。501 は契約（openapi.yaml）にない一時的な状態で、実装フェーズで各ルートの中身に置き換える。
      // 形だけは契約の ErrorResponse に合わせ、code は INTERNAL にする。
      errorResponse(c, 501, "INTERNAL", `${route.operationId} is not implemented yet`),
    );
  }

  app.notFound((c) => errorResponse(c, 404, "NOT_FOUND", "route not found"));

  app.onError((err, c) => {
    console.error(err);
    return errorResponse(c, 500, "INTERNAL", "internal error");
  });

  return app;
}
