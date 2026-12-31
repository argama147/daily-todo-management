import type { Session } from "../auth/sessions";
import type { Clock } from "../clock";
import { ApiError } from "../errors";
import { getGoogleAccessToken } from "./accounts";
import { buildBatch, parseBatch } from "./batch";
import { asObject, parseObject, rateLimited } from "./http";

const BASE_URL = "https://tasks.googleapis.com/tasks/v1/";
/** Tasks API の discovery document の rootUrl と batchPath。Tasks API の GET だけをまとめられる。 */
const BATCH_URL = "https://tasks.googleapis.com/batch";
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

  /**
   * いくつもの GET を、Google への1回の呼び出しにまとめる（batch）。結果は渡した順で、失敗したものは契約のエラーを入れて返す。
   * まとめた呼び出しの全体が失敗したときは throw する。
   *
   * 1つでも 401 なら access_token を取り直して、全部を送り直す。読むだけなので、2回送っても変わらない。
   */
  async getMany(
    gets: readonly { readonly path: string; readonly query: Query }[],
  ): Promise<(Record<string, unknown> | Error)[]> {
    const paths = gets.map(({ path, query }) => {
      const url = toUrl(path, query);
      return { path: url.pathname + url.search };
    });
    let res = await this.sendBatch(paths, await this.accessToken());
    if (res.status === 401 || res.parts.some((part) => part?.status === 401)) {
      res = await this.sendBatch(paths, await this.renewAccessToken());
    }
    if (res.status !== 200) throw this.toError({ method: "POST", path: "batch" }, res);

    const failed = res.parts.filter((part) => part?.status !== 200);
    if (failed.length > 0) {
      // 1つずつ出すと最大50行になるので、1行にまとめる
      console.error("google tasks batch has failed parts", {
        parts: gets.length,
        failed: failed.length,
        statuses: [...new Set(failed.map((part) => part?.status ?? null))],
        reasons: [...new Set(failed.flatMap((part) => errorReasons(part?.body ?? null)))],
        calls: this.calls,
      });
    }
    return res.parts.map((part) => {
      if (part !== null && part.status !== 200) return classifyError({ method: "GET", path: "" }, part);
      return part?.body ?? new ApiError(502, "UPSTREAM_ERROR", "google tasks response is malformed");
    });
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
    const res = await this.fetchText(toUrl(path, query), {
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
    return { status: res.status, retryAfter: res.headers.get("Retry-After"), body: parseObject(res.text) };
  }

  private async sendBatch(gets: Parameters<typeof buildBatch>[0], accessToken: string) {
    const { contentType, body } = buildBatch(gets);
    const res = await this.fetchText(BATCH_URL, {
      method: "POST",
      headers: { Authorization: `Bearer ${accessToken}`, "Content-Type": contentType },
      body,
      // 何件分もまとめて待つので、1件用の10秒では足りないおそれがある。全体の時間切れだけにする
      signal: this.deadline,
    });
    const ok = res.status === 200;
    return {
      status: res.status,
      retryAfter: res.headers.get("Retry-After"),
      body: ok ? null : parseObject(res.text),
      parts: ok ? parseBatch(res.headers.get("Content-Type"), res.text, gets.length) : [],
    };
  }

  private async fetchText(url: URL | string, init: RequestInit) {
    this.calls++;
    try {
      const res = await fetch(url, init);
      return { status: res.status, headers: res.headers, text: await res.text() };
    } catch (err) {
      console.error("google tasks api is unreachable", {
        method: init.method,
        error: err instanceof Error ? err.name : "unknown",
        calls: this.calls,
      });
      throw new ApiError(502, "UPSTREAM_ERROR", "google tasks api is unreachable");
    }
  }

  private toError(call: Call, res: GoogleError): Error {
    const { method } = call;
    console.error("google tasks api returned an error", {
      method,
      status: res.status,
      reasons: errorReasons(res.body),
      calls: this.calls,
    });
    return classifyError(call, res);
  }
}

type GoogleError = {
  readonly status: number;
  readonly retryAfter: string | null;
  readonly body: Record<string, unknown> | null;
};

function toUrl(path: string, query?: Query): URL {
  const url = new URL(path, BASE_URL);
  url.search = new URLSearchParams(query).toString();
  return url;
}

/** Google の失敗を、契約のエラーにする。 */
function classifyError({ notFound, rejected }: Call, { status, retryAfter, body }: GoogleError): Error {
  const reasons = errorReasons(body);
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

function errorReasons(body: Record<string, unknown> | null): string[] {
  const error = asObject(body?.error);
  return [error?.errors, error?.details]
    .flatMap((entries): unknown[] => (Array.isArray(entries) ? entries : []))
    .map((entry) => asObject(entry)?.reason)
    .filter((reason) => typeof reason === "string" && /^\w{1,60}$/.test(reason)) as string[];
}
