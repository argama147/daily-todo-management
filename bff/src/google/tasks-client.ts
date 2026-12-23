import type { Session } from "../auth/sessions";
import type { Clock } from "../clock";
import { ApiError } from "../errors";
import { getGoogleAccessToken } from "./accounts";
import { asObject, parseObject, rateLimited } from "./http";

const BASE_URL = "https://tasks.googleapis.com/tasks/v1/";
/** Google への呼び出し1回の時間切れ。 */
const CALL_TIMEOUT_MS = 10_000;
/** 端末からの1つの要求にかけてよい時間。アプリの時間切れ（30秒、design.md）より先に、契約の形で答えるため。 */
const TOTAL_TIMEOUT_MS = 25_000;

// 403 と 429 の中身の見分け方。新旧2つの形（errors[].reason と details[].reason）の両方を見る
const RATE_LIMIT_REASONS = [
  "rateLimitExceeded",
  "userRateLimitExceeded",
  "quotaExceeded",
  "dailyLimitExceeded",
  "RATE_LIMIT_EXCEEDED",
];
const SCOPE_REASONS = ["insufficientPermissions", "ACCESS_TOKEN_SCOPE_INSUFFICIENT"];

type Query = Readonly<Record<string, string>>;

type Call = {
  readonly method: "GET" | "POST" | "PATCH" | "DELETE";
  readonly path: string;
  readonly query?: Query;
  readonly body?: Readonly<Record<string, unknown>>;
  /** Google の 404 を NOT_FOUND にするときの message。なければ 502 にする */
  readonly notFound?: string;
  /** Google の 400・422 を、端末に 400 で返すときの code。なければ 500 にする */
  readonly rejected?: "INVALID_ARGUMENT" | "MOVE_NOT_ALLOWED";
};

/**
 * Google Tasks API の呼び出し。端末からの要求1つごとに作り、使い回さない。
 *
 * access_token を断られたら（401）1回だけ取り直してやり直す。同時に何本も断られても、取り直しは1回にまとめる。
 * 失敗はどれも契約のエラー（ApiError）にする。ログには状態と理由の種類だけを出し、トークンやタスクの中身は出さない。
 */
export class GoogleTasksClient {
  private readonly deadline = AbortSignal.timeout(TOTAL_TIMEOUT_MS);
  private token: Promise<string> | null = null;
  private renewed: Promise<string> | null = null;
  /** Google Tasks API を呼んだ回数。Workers のサブリクエスト数の上限に近いかを、ログで見分けるため。 */
  private calls = 0;

  constructor(
    private readonly env: Env,
    private readonly session: Session,
    private readonly now: Clock,
  ) {}

  get(path: string, query: Query): Promise<Record<string, unknown>> {
    return this.request({ method: "GET", path, query });
  }

  /** 1つのタスクを読む。リストかタスクがなければ、notFound を message にした 404 にする。 */
  getTask(path: string, { notFound }: { notFound: string }): Promise<Record<string, unknown>> {
    return this.request({ method: "GET", path, notFound, rejected: "INVALID_ARGUMENT" });
  }

  /**
   * 追加と変更。リストかタスクがなければ、notFound を message にした 404 にする。
   *
   * 時間切れや 5xx のときは、Google の側では済んでいるかもしれないので、ここではやり直さない（追加が2件になる、D8）。
   * 401 は Google が中身を見る前に断った応答なので、取り直してもう一度送っても2件にはならない。
   */
  write(
    method: "POST" | "PATCH",
    path: string,
    body: Readonly<Record<string, unknown>>,
    { notFound }: { notFound: string },
  ): Promise<Record<string, unknown>> {
    return this.request({ method, path, body, notFound, rejected: "INVALID_ARGUMENT" });
  }

  /** 移動と並べ替え。Google の移動の制限に当たったら MOVE_NOT_ALLOWED にする。追加・変更と同じく、やり直さない。 */
  move(path: string, query: Query, { notFound }: { notFound: string }): Promise<Record<string, unknown>> {
    return this.request({ method: "POST", path, query, notFound, rejected: "MOVE_NOT_ALLOWED" });
  }

  /** 削除。もう消えているときも、頼まれたとおりになっているので成功にする。 */
  async delete(path: string): Promise<void> {
    const call: Call = { method: "DELETE", path };
    const res = await this.sendAuthorized(call);
    if (![200, 204, 404, 410].includes(res.status)) throw this.toError(call, res);
  }

  /** access_token を断られたら（401）、1回だけ取り直して送り直す。 */
  private async sendAuthorized(call: Call) {
    const res = await this.send(call, await this.accessToken());
    return res.status === 401 ? this.send(call, await this.renewAccessToken()) : res;
  }

  private async request(call: Call): Promise<Record<string, unknown>> {
    const res = await this.sendAuthorized(call);
    if (res.status === 200) {
      if (res.body === null) throw new ApiError(502, "UPSTREAM_ERROR", "google tasks response is malformed");
      return res.body;
    }
    throw this.toError(call, res);
  }

  private accessToken(): Promise<string> {
    return (this.token ??= getGoogleAccessToken(this.env, this.session, this.now()));
  }

  private renewAccessToken(): Promise<string> {
    this.renewed ??= getGoogleAccessToken(this.env, this.session, this.now(), { forceRefresh: true });
    return (this.token = this.renewed);
  }

  private async send({ method, path, query, body }: Call, accessToken: string) {
    const url = new URL(path, BASE_URL);
    url.search = new URLSearchParams(query).toString();
    this.calls++;
    try {
      const res = await fetch(url, {
        method,
        headers: {
          Authorization: `Bearer ${accessToken}`,
          Accept: "application/json",
          ...(body && { "Content-Type": "application/json" }),
        },
        // ボディのない POST にも長さ0のボディを付ける。Content-Length がないと、Google は 411 で断る
        body: body !== undefined ? JSON.stringify(body) : method === "POST" ? new Uint8Array(0) : null,
        signal: AbortSignal.any([this.deadline, AbortSignal.timeout(CALL_TIMEOUT_MS)]),
      });
      return {
        status: res.status,
        retryAfter: res.headers.get("Retry-After"),
        body: parseObject(await res.text()),
      };
    } catch (err) {
      console.error("google tasks api is unreachable", {
        method,
        error: err instanceof Error ? err.name : "unknown",
        calls: this.calls,
      });
      throw new ApiError(502, "UPSTREAM_ERROR", "google tasks api is unreachable");
    }
  }

  private toError(
    { method, notFound, rejected }: Call,
    { status, retryAfter, body }: Awaited<ReturnType<GoogleTasksClient["send"]>>,
  ): Error {
    const reasons = errorReasons(body);
    console.error("google tasks api returned an error", { method, status, reasons, calls: this.calls });
    const has = (candidates: readonly string[]) => candidates.some((reason) => reasons.includes(reason));

    if (status === 429 || (status === 403 && has(RATE_LIMIT_REASONS))) return rateLimited(retryAfter);
    if (status === 403 && has(SCOPE_REASONS)) return new ApiError(403, "SCOPE_MISSING", "tasks scope is missing");
    if (status === 404 && notFound !== undefined) return new ApiError(404, "NOT_FOUND", notFound);
    // BFF の確認を通った値を、Google が受け付けなかったとき。何も変わっていない
    if (rejected !== undefined && (status === 400 || status === 422)) {
      return new ApiError(400, rejected, "google tasks api rejected the task");
    }
    // 401 は、取り直したばかりの access_token も断られたとき。許可の取り消しなら取り直しの段階で分かるので、
    // ここに来るのは Google の側の異常。一覧の 404 は、リスト一覧を取った直後にリストが消えたとき
    if (status === 401 || status === 404 || status >= 500) {
      return new ApiError(502, "UPSTREAM_ERROR", "google tasks api failed");
    }
    // API が有効になっていないなど。やり直しても直らないので 500 にする
    return new Error(`google tasks api rejected the BFF: ${status} ${reasons.join(",")}`);
  }
}

function errorReasons(body: Record<string, unknown> | null): string[] {
  const error = asObject(body?.error);
  return [error?.errors, error?.details]
    .flatMap((entries): unknown[] => (Array.isArray(entries) ? entries : []))
    .map((entry) => asObject(entry)?.reason)
    .filter((reason) => typeof reason === "string" && /^\w{1,60}$/.test(reason)) as string[];
}
