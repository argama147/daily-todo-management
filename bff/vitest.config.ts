import { cloudflareTest, readD1Migrations } from "@cloudflare/vitest-plugin";
import { defineConfig } from "vitest/config";

export default defineConfig({
  plugins: [
    // テストも Workers の実行環境（workerd）で動かし、wrangler.jsonc の束ね（D1 など）をそのまま使う
    cloudflareTest(async () => ({
      wrangler: { configPath: "./wrangler.jsonc" },
      // test/setup.ts がテスト用の D1 に当てる
      miniflare: { bindings: { TEST_MIGRATIONS: await readD1Migrations("./migrations") } },
    })),
  ],
  test: {
    setupFiles: ["./test/setup.ts"],
  },
  server: {
    fs: {
      // 契約の正（../api/openapi.yaml と ../api/fixtures/）を読む
      allow: [".", "../api"],
    },
  },
});
