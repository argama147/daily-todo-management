import { cloudflareTest } from "@cloudflare/vitest-plugin";
import { defineConfig } from "vitest/config";

export default defineConfig({
  plugins: [
    // テストも Workers の実行環境（workerd）で動かし、wrangler.jsonc の束ね（D1 など）をそのまま使う
    cloudflareTest({ wrangler: { configPath: "./wrangler.jsonc" } }),
  ],
  server: {
    fs: {
      // 契約の正（../api/openapi.yaml と ../api/fixtures/）を読む
      allow: [".", "../api"],
    },
  },
});
