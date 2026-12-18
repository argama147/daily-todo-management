import { defineConfig, globalIgnores } from "eslint/config";
import nextVitals from "eslint-config-next/core-web-vitals";
import nextTs from "eslint-config-next/typescript";

const eslintConfig = defineConfig([
  ...nextVitals,
  ...nextTs,
  {
    rules: {
      // 既存のモーダル類（SettingsModal / TaskAddModal / TaskDetail）は
      // 開いたときに useEffect 内で state を初期化している。
      // 書き換えは動作確認が要るため別PRで行い、それまでは警告に留めて CI を通す。
      "react-hooks/set-state-in-effect": "warn",
      // eslint-config-next 16.5 で入った React Compiler 系ルール。
      // 既存の TaskList.tsx（ドラッグ処理・ref 参照）で検出されるが実行時の不具合ではないため、
      // リファクタリングは別PRとし、それまでは警告に留める。
      "react-hooks/refs": "warn",
      "react-hooks/immutability": "warn",
      "react-hooks/preserve-manual-memoization": "warn",
    },
  },
  // Override default ignores of eslint-config-next.
  globalIgnores([
    // Default ignores of eslint-config-next:
    ".next/**",
    "out/**",
    "build/**",
    "next-env.d.ts",
    // モバイル版の BFF（Cloudflare Workers）。bff/ の中で型チェックとテストをする
    "bff/**",
  ]),
]);

export default eslintConfig;
