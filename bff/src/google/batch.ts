import { parseObject } from "./http";

/**
 * Google の「まとめて送る」呼び出し（batch）の、要求の組み立てと応答の読み取り。
 *
 * 1回の POST に GET をいくつも入れ、1回の応答でそれぞれの結果を受け取る。形は multipart/mixed で、
 * 1つの部分が1つの HTTP の要求・応答になる。中の要求には、外側の Authorization がそのまま効く。
 */

/** まとめて送る GET 1つ。path は "/tasks/v1/..." から始まるパスとクエリ（URL 全体は使えない）。 */
export type BatchGet = { readonly path: string };

/** 中の応答1つ。 */
export type BatchPart = {
  readonly status: number;
  readonly retryAfter: string | null;
  readonly body: Record<string, unknown> | null;
};

const CRLF = "\r\n";
const partId = (index: number) => `r${index}`;

export function buildBatch(gets: readonly BatchGet[]): { contentType: string; body: string } {
  const boundary = `batch_${crypto.randomUUID()}`;
  const parts = gets.map(({ path }, index) => {
    // 改行が入ると、ヘッダーや別の要求を足せてしまう。URL を通した値なら入らないが、念のため止める
    if (!/^\/[\x21-\x7e]*$/.test(path)) throw new Error("batch path must be an absolute ASCII path");
    return [
      `--${boundary}`,
      "Content-Type: application/http",
      `Content-ID: <${partId(index)}>`,
      "",
      `GET ${path} HTTP/1.1`,
      "Accept: application/json",
      "",
      "",
    ].join(CRLF);
  });
  return {
    contentType: `multipart/mixed; boundary=${boundary}`,
    body: `${parts.join(CRLF)}${CRLF}--${boundary}--${CRLF}`,
  };
}

/**
 * 応答を、送った順に並べて返す。Google は順番を約束していないので、Content-ID で対応をとる。
 * 届かなかったものと読めなかったものは null。応答の全体が読めなければ、すべて null になる。
 */
export function parseBatch(contentType: string | null, text: string, count: number): (BatchPart | null)[] {
  const results = new Array<BatchPart | null>(count).fill(null);
  const boundary = /^multipart\/mixed\s*;.*?\bboundary=(?:"([^"]+)"|([^\s;]+))/i.exec(contentType ?? "");
  const delimiter = boundary?.[1] ?? boundary?.[2];
  if (delimiter === undefined) return results;

  // JSON の文字列には生の改行が入らないので、タスクの中身に区切りと同じ文字があっても、行頭には現れない
  for (const part of `\n${text}`.split(`\n--${delimiter}`).slice(1)) {
    const [partHeaders, rest] = splitHead(part);
    const id = /^content-id:\s*<?response-r(\d+)>?\s*$/im.exec(partHeaders)?.[1];
    const [head, body] = splitHead(rest);
    const status = /^HTTP\/\d(?:\.\d)?\s+(\d{3})\b/.exec(head)?.[1];
    const index = Number(id);
    if (id === undefined || status === undefined || index >= count) continue;
    results[index] = {
      status: Number(status),
      retryAfter: /^retry-after:\s*(.+?)\s*$/im.exec(head)?.[1] ?? null,
      body: parseObject(body),
    };
  }
  return results;
}

/** 最初の空行の前と後ろに分ける。 */
function splitHead(text: string): [head: string, rest: string] {
  const blank = /\r?\n\r?\n/.exec(text);
  return blank === null ? [text, ""] : [text.slice(0, blank.index), text.slice(blank.index + blank[0].length)];
}
