import { createMiddleware } from "hono/factory";
import { errorResponse } from "../errors";

export const APP_VERSION_HEADER = "X-App-Version";

/** versionName と versionCode を + でつないだ形（例: 1.0.0+1）。 */
const APP_VERSION_PATTERN = /^(\d+)\.(\d+)\.(\d+)\+(\d+)$/;
const VERSION_NAME_PATTERN = /^(\d+)\.(\d+)\.(\d+)$/;

type VersionName = readonly [number, number, number];

export function parseAppVersion(value: string): VersionName | null {
  const m = APP_VERSION_PATTERN.exec(value);
  return m ? [Number(m[1]), Number(m[2]), Number(m[3])] : null;
}

export function parseVersionName(value: string): VersionName | null {
  const m = VERSION_NAME_PATTERN.exec(value);
  return m ? [Number(m[1]), Number(m[2]), Number(m[3])] : null;
}

export function compareVersionName(a: VersionName, b: VersionName): number {
  for (let i = 0; i < 3; i++) {
    const diff = (a[i] ?? 0) - (b[i] ?? 0);
    if (diff !== 0) return diff;
  }
  return 0;
}

/**
 * X-App-Version を確かめる（D11）。
 * - ない、または形が違う: 400 INVALID_ARGUMENT（field は X-App-Version）
 * - versionName が MIN_APP_VERSION より古い: 426 UPGRADE_REQUIRED
 */
export const appVersion = () =>
  createMiddleware<{ Bindings: Env }>(async (c, next) => {
    const raw = c.req.header(APP_VERSION_HEADER);
    if (raw === undefined || raw === "") {
      return errorResponse(c, 400, "INVALID_ARGUMENT", "X-App-Version header is required", {
        field: APP_VERSION_HEADER,
      });
    }
    const version = parseAppVersion(raw);
    if (version === null) {
      return errorResponse(
        c,
        400,
        "INVALID_ARGUMENT",
        "X-App-Version must look like <major>.<minor>.<patch>+<versionCode>",
        { field: APP_VERSION_HEADER },
      );
    }
    const min = parseVersionName(c.env.MIN_APP_VERSION);
    if (min === null) {
      throw new Error(`MIN_APP_VERSION is not a valid version name: ${c.env.MIN_APP_VERSION}`);
    }
    if (compareVersionName(version, min) < 0) {
      return errorResponse(c, 426, "UPGRADE_REQUIRED", `app version ${raw} is no longer supported`);
    }
    await next();
  });
