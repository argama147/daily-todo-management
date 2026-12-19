# bff/ — モバイル版の BFF（/api/v1）

モバイル版（Android、KMP）が使う BFF です。Cloudflare Workers の上で Hono（R3）を動かし、Google の refresh\_token とアプリ用セッションは D1（R4）に置きます。**契約の正は [api/openapi.yaml](../api/openapi.yaml)** で（D13）、決めた経緯は [mobile/docs/api-contract.md](../mobile/docs/api-contract.md) にあります。

今は実装準備の I6（骨組み）の段階で、/api/v1 の9本はどれも未実装の印（501）を返すだけです。各ルートの中身は実装フェーズで作ります。デプロイはまだしません（R5）。

## 中の作り

```mermaid
flowchart LR
  req["端末からの要求"] --> rid["request-id<br/>X-Request-Id を付ける"]
  rid --> ver{"app-version<br/>X-App-Version"}
  ver -->|"ない・形が違う"| e400["400 INVALID_ARGUMENT"]
  ver -->|"MIN_APP_VERSION より古い"| e426["426 UPGRADE_REQUIRED"]
  ver -->|"通す"| route{"/api/v1 の9本"}
  route -->|"I6 では"| e501["501（未実装の印）"]
  route -->|"どれにも当たらない"| e404["404 NOT_FOUND"]
  route -.->|"実装フェーズ"| impl["Google Tasks API と D1"]
  classDef now fill:#dbe8fb,stroke:#3b6db3,color:#1b1b1b
  classDef later fill:#e6e6e6,stroke:#888888,color:#1b1b1b
  class rid,ver,route,e400,e426,e501,e404 now
  class impl later
```

エラーはどれも契約の ErrorResponse の形（code、message、field、retryable、requestId）で返します。501 は契約にない一時的な状態なので、形だけを ErrorResponse に合わせ、code は INTERNAL にしています。

| パス | 中身 |
| --- | --- |
| `src/index.ts` | Worker の入口 |
| `src/app.ts` | Hono のアプリ。ミドルウェア、ルート、404 と 500 |
| `src/routes.ts` | /api/v1 の9本の一覧。openapi.yaml の operationId がそろっているかを型で確かめる |
| `src/errors.ts` | 契約どおりのエラーの応答を作る |
| `src/middleware/request-id.ts` | X-Request-Id（BFF が要求ごとに作る。端末から来た値は使わない） |
| `src/middleware/app-version.ts` | X-App-Version の確認と 426（D11） |
| `src/generated/openapi.d.ts` | openapi.yaml から生成した型。手で直さない |
| `test/fixtures.test.ts` | api/fixtures/ の JSON 例が openapi.yaml に合うか |
| `test/app.test.ts` | BFF の応答を JSON 例と比べる。実装したルートは `IMPLEMENTED` に足す |
| `test/contract.ts` | openapi.yaml と JSON 例を読んで照合する道具 |
| `wrangler.jsonc` | Worker の名前、互換日付、変数、D1 の束ね |

## 使い方

Node は 26（`.node-version`）を使います。

```bash
cd bff
npm ci
npm run typecheck   # wrangler types で Env の型を作ってから tsc
npm test            # Vitest（Workers の実行環境で動く）
npm run dev         # http://localhost:8787 で起動（ローカルの D1 を使う）
npm run gen:types   # api/openapi.yaml を変えたら型を作り直す
```

```bash
curl -i http://localhost:8787/api/v1/snapshot -H 'X-App-Version: 1.0.0+1'
# → 501（未実装の印）と X-Request-Id
```

`worker-configuration.d.ts` は `wrangler types` が作るファイルで、Git には入れません。`npm run typecheck` と `npm test` が毎回作り直します。

## 変数と秘密の値

| 名前 | 種類 | どこに置くか | 使い始める作業 |
| --- | --- | --- | --- |
| `MIN_APP_VERSION` | 変数 | `wrangler.jsonc` の vars（今は 1.0.0） | I6（426 の判定） |
| `DB` | D1 の束ね | `wrangler.jsonc`。database\_id は H2 で本人が作ってから書き換える | 実装フェーズ（A1） |
| `GOOGLE_OAUTH_CLIENT_ID` | 秘密 | 手元は `.dev.vars`、本番は `wrangler secret put` | 実装フェーズ（A1） |
| `GOOGLE_OAUTH_CLIENT_SECRET` | 秘密 | 手元は `.dev.vars`、本番は `wrangler secret put` | 実装フェーズ（A1） |

秘密の値はリポジトリにもチャットにも書きません。手元では [.dev.vars.example](.dev.vars.example) を `.dev.vars` にコピーして値を入れ（`.dev.vars` は Git に入りません）、本番は本人が `wrangler secret put <名前>` で入れます。

## CI

[.github/workflows/bff.yml](../.github/workflows/bff.yml)（I7）が、PR と main への push のたびに動きます。中身のジョブが走るのは `bff/`、`api/`、bff.yml 自身が変わったときだけで、それ以外は飛ばして緑になります。デプロイはしません（R5）。

```mermaid
flowchart LR
  ev["PR / main への push"] --> ch{"変更の確認<br/>bff/・api/・bff.yml"}
  ch -->|"変わった"| con["契約の構文チェック<br/>Redocly CLI"]
  ch -->|"変わった"| bff["生成した型 → 型チェック → テスト"]
  ch -->|"変わっていない"| skip["飛ばす"]
  con & bff & skip --> res["BFF CI 結果<br/>（H3 で必須チェックにする）"]
  classDef job fill:#dbe8fb,stroke:#3b6db3,color:#1b1b1b
  classDef req fill:#f9dca4,stroke:#b07a10,color:#1b1b1b
  class ch,con,bff,skip job
  class res req
```

| ジョブ | 確かめること | 手元で同じことをするには |
| --- | --- | --- |
| 契約の構文チェック | api/openapi.yaml が Redocly の recommended に合う | `cd api && npx @redocly/cli@2.97.0 lint` |
| 生成した型 | `src/generated/openapi.d.ts` が openapi.yaml から作り直したものと同じ | `npm run gen:types` のあと `git diff` が空 |
| 型チェック | tsc が通る | `npm run typecheck` |
| テスト | Vitest が通る（JSON 例と openapi.yaml の照合を含む） | `npm test` |
| BFF CI 結果 | 上のどれも失敗していない。H3 で main の必須チェックにするのはこのジョブ | — |

openapi.yaml を変えたのに型を作り直し忘れると「生成した型」のジョブが赤になります。`npm run gen:types` を実行して、変わった `openapi.d.ts` を同じ PR でコミットしてください。

## まだしないこと

- 各ルートの中身（認証、Google Tasks API の呼び出し、D1 の表とマイグレーション）: 実装フェーズ
- デプロイ、Cloudflare のアカウントと D1 の作成: H2 と実装フェーズ
