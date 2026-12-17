// 契約（api/openapi.yaml）と JSON 例（api/fixtures/）を読み、JSON Schema で照合する道具。
// @cfworker/json-schema は eval を使わないので、テストを動かす workerd の中でも使える。
import { Validator, type Schema } from "@cfworker/json-schema";
import { parse } from "yaml";
import openapiSource from "../../api/openapi.yaml?raw";

export type Fixture = {
  description: string;
  operationId: string | null;
  requestValid: boolean;
  request: {
    method: string;
    path: string;
    query: Record<string, string>;
    headers: Record<string, string>;
    body: unknown;
  };
  response: {
    status: number;
    headers: Record<string, string>;
    body: unknown;
  };
};

type JsonObject = Record<string, unknown>;

const OPENAPI_ID = "https://daily-todo.invalid/api/openapi.yaml";

export const openapi = parse(openapiSource) as JsonObject;

// fixtures/categorize/ は区分の表で、要求と応答の例ではないので外す
const fixtureModules = import.meta.glob<Fixture>(
  ["../../api/fixtures/**/*.json", "!../../api/fixtures/categorize/**"],
  { eager: true, import: "default" },
);

/** api/fixtures/ からの相対パス（例: getSnapshot/200.json）と中身。 */
export const fixtures: ReadonlyArray<readonly [string, Fixture]> = Object.entries(fixtureModules)
  .map(([path, fixture]) => [path.replace("../../api/fixtures/", ""), fixture] as const)
  .sort(([a], [b]) => a.localeCompare(b));

function get(obj: unknown, ...keys: string[]): unknown {
  let cur = obj;
  for (const key of keys) {
    if (cur === null || typeof cur !== "object") return undefined;
    cur = (cur as JsonObject)[key];
  }
  return cur;
}

/** "#/components/..." の $ref をたどる。 */
function deref(node: unknown): unknown {
  const ref = get(node, "$ref");
  if (typeof ref !== "string") return node;
  if (!ref.startsWith("#/")) throw new Error(`unsupported $ref: ${ref}`);
  return deref(get(openapi, ...ref.slice(2).split("/")));
}

/** OpenAPI の schema を、文書全体を土台にした JSON Schema（2020-12）として検証する。 */
function validator(schema: unknown): Validator {
  const v = new Validator(
    { $id: "https://daily-todo.invalid/inline", ...(schema as JsonObject) } as Schema,
    "2020-12",
    false,
  );
  // $ref の "#/components/schemas/..." を文書全体から引けるようにする
  v.addSchema({ $id: OPENAPI_ID, ...openapi } as Schema);
  return v;
}

/** schema の "$ref": "#/..." を文書の絶対 ID に書き換える（inline の schema から文書を引くため）。 */
function absolutize(node: unknown): unknown {
  if (Array.isArray(node)) return node.map(absolutize);
  if (node === null || typeof node !== "object") return node;
  const out: JsonObject = {};
  for (const [k, v] of Object.entries(node)) {
    out[k] = k === "$ref" && typeof v === "string" && v.startsWith("#/") ? `${OPENAPI_ID}${v}` : absolutize(v);
  }
  return out;
}

export function validate(schema: unknown, value: unknown): string[] {
  const result = validator(absolutize(schema)).validate(value);
  return result.valid ? [] : result.errors.map((e) => `${e.instanceLocation}: ${e.error}`);
}

export type Operation = {
  method: string;
  /** openapi.yaml のパス（{listId} など） */
  path: string;
  node: JsonObject;
};

export function findOperation(operationId: string): Operation {
  const paths = get(openapi, "paths") as Record<string, JsonObject>;
  for (const [path, item] of Object.entries(paths)) {
    for (const [method, node] of Object.entries(item)) {
      if (get(node, "operationId") === operationId) {
        return { method: method.toUpperCase(), path, node: node as JsonObject };
      }
    }
  }
  throw new Error(`operationId not found in openapi.yaml: ${operationId}`);
}

/** /api/v1/lists/{listId}/tasks を正規表現にして、実際のパスがそのエンドポイントに当たるかを見る。 */
export function pathMatches(template: string, actual: string): Record<string, string> | null {
  const names: string[] = [];
  const source = template.replace(/\{(\w+)\}/g, (_, name: string) => {
    names.push(name);
    return "([^/]+)";
  });
  const m = new RegExp(`^${source}$`).exec(actual);
  if (!m) return null;
  return Object.fromEntries(names.map((name, i) => [name, decodeURIComponent(m[i + 1] ?? "")]));
}

type Parameter = { name: string; in: string; required?: boolean; schema: unknown };

function parametersOf(op: Operation): Parameter[] {
  return ((op.node.parameters as unknown[] | undefined) ?? []).map((p) => deref(p) as Parameter);
}

/** 要求が openapi.yaml に合うか。合わない点を返す（空なら合う）。 */
export function validateRequest(op: Operation, request: Fixture["request"]): string[] {
  const errors: string[] = [];
  if (request.method !== op.method) errors.push(`method ${request.method} != ${op.method}`);
  const pathParams = pathMatches(op.path, request.path);
  if (pathParams === null) errors.push(`path ${request.path} does not match ${op.path}`);

  const headers = Object.fromEntries(Object.entries(request.headers).map(([k, v]) => [k.toLowerCase(), v]));
  for (const p of parametersOf(op)) {
    const value =
      p.in === "path"
        ? pathParams?.[p.name]
        : p.in === "query"
          ? request.query[p.name]
          : p.in === "header"
            ? headers[p.name.toLowerCase()]
            : undefined;
    if (value === undefined) {
      if (p.required) errors.push(`${p.in} parameter ${p.name} is required`);
      continue;
    }
    errors.push(...validate(p.schema, value).map((e) => `${p.in} ${p.name}${e}`));
  }

  const requestBody = deref(op.node.requestBody) as JsonObject | undefined;
  const bodySchema = get(requestBody, "content", "application/json", "schema");
  if (bodySchema === undefined) {
    if (request.body !== null) errors.push("body must be null");
  } else if (request.body === null) {
    if (get(requestBody, "required") === true) errors.push("body is required");
  } else {
    errors.push(...validate(bodySchema, request.body).map((e) => `body${e}`));
  }
  return errors;
}

/** 応答が openapi.yaml に合うか。合わない点を返す（空なら合う）。 */
export function validateResponse(op: Operation, response: Fixture["response"]): string[] {
  const def = deref(get(op.node, "responses", String(response.status))) as JsonObject | undefined;
  if (def === undefined) return [`status ${response.status} is not defined for ${String(op.node.operationId)}`];
  const errors: string[] = [];

  const headers = Object.fromEntries(Object.entries(response.headers).map(([k, v]) => [k.toLowerCase(), v]));
  for (const [name, h] of Object.entries((def.headers as JsonObject | undefined) ?? {})) {
    const header = deref(h) as { required?: boolean; schema: JsonObject };
    const value = headers[name.toLowerCase()];
    if (value === undefined) {
      if (header.required) errors.push(`header ${name} is required`);
      continue;
    }
    const typed = header.schema.type === "integer" ? Number(value) : value;
    errors.push(...validate(header.schema, typed).map((e) => `header ${name}${e}`));
  }

  const bodySchema = get(def, "content", "application/json", "schema");
  if (bodySchema === undefined) {
    if (response.body !== null) errors.push("body must be null");
  } else {
    errors.push(...validate(bodySchema, response.body).map((e) => `body${e}`));
  }
  return errors;
}

export function errorResponseSchema(): unknown {
  return { $ref: "#/components/schemas/ErrorResponse" };
}
