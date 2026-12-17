// api/fixtures/ の JSON 例が、契約の正（api/openapi.yaml）に合っているかを確かめる。
// BFF の実装がなくても回り、契約か例のどちらかを直し忘れると落ちる。
import { describe, expect, it } from "vitest";
import { findOperation, fixtures, validate, validateRequest, validateResponse } from "./contract";

describe("api/fixtures と api/openapi.yaml", () => {
  it("JSON 例が読める", () => {
    expect(fixtures.length).toBeGreaterThan(0);
  });

  describe.each(fixtures)("%s", (_path, fixture) => {
    if (fixture.operationId === null) {
      // 初版では返さない 412 CONFLICT のように、どのエンドポイントにも結ばない例は形だけを見る
      it("応答のボディが ErrorResponse の形", () => {
        expect(validate({ $ref: "#/components/schemas/ErrorResponse" }, fixture.response.body)).toEqual([]);
      });
      return;
    }

    const op = findOperation(fixture.operationId);

    it(fixture.requestValid ? "要求が契約に合う" : "要求が契約に合わない（BFF は 400 で断る）", () => {
      const errors = validateRequest(op, fixture.request);
      if (fixture.requestValid) {
        expect(errors).toEqual([]);
      } else {
        expect(errors).not.toEqual([]);
      }
    });

    it("応答が契約に合う", () => {
      expect(validateResponse(op, fixture.response)).toEqual([]);
    });

    it("エラーの requestId が X-Request-Id と同じ", () => {
      const requestId = (fixture.response.body as { error?: { requestId?: string } } | null)?.error?.requestId;
      if (requestId !== undefined) {
        expect(requestId).toBe(fixture.response.headers["X-Request-Id"]);
      }
    });
  });
});
