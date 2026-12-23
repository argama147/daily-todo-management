# bff/ — モバイル版の BFF（/api/v1）

モバイル版（Android、KMP）が使う BFF です。Cloudflare Workers の上で Hono（R3）を動かし、Google の refresh\_token とアプリ用セッションは D1（R4）に置きます。**契約の正は [api/openapi.yaml](../api/openapi.yaml)** で（D13）、決めた経緯は [mobile/docs/api-contract.md](../mobile/docs/api-contract.md) にあります。

デプロイはまだしません（R5）。/api/v1 の9本の進み具合は次のとおりで、まだのルートは未実装の印（501）を返します。

| ルート | 状態 |
| --- | --- |
| Bearer の確認、A2 更新、A3 サインアウト | できた（B1） |
| A1 Google サインイン、Google のトークンの保管と更新 | できた（B2）。本物の Google ではまだ確かめていない |
| T1・T2 一覧 | まだ（B3） |
| T3・T4 追加・変更 | まだ（B4） |
| T5・T6 移動・削除 | まだ（B5） |

## 中の作り

```mermaid
flowchart LR
  req["端末からの要求"] --> rid["request-id<br/>X-Request-Id を付ける"]
  rid --> ver{"app-version<br/>X-App-Version"}
  ver -->|"ない・形が違う"| e400["400 INVALID_ARGUMENT"]
  ver -->|"MIN_APP_VERSION より古い"| e426["426 UPGRADE_REQUIRED"]
  ver -->|"通す"| route{"/api/v1 の9本"}
  route -->|"どれにも当たらない"| e404["404 NOT_FOUND"]
  route -->|"A1・A2"| handler["ルートの中身"]
  route -->|"A3・T1〜T6"| bearer{"bearer-auth<br/>accessToken"}
  bearer -->|"ない・不正・15分を過ぎた"| e401["401 UNAUTHENTICATED"]
  bearer -->|"通す"| handler
  handler --> d1[("D1")]
  handler -->|"A1"| oauth["Google のトークン<br/>エンドポイント"]
  handler -.->|"まだ"| google["Google Tasks API"]
  classDef now stroke:#3b82f6,stroke-width:3px
  classDef later stroke:#888888,stroke-width:2px,stroke-dasharray:5 5
  class rid,ver,route,bearer,handler,d1,oauth,e400,e401,e404,e426 now
  class google later
```

青い枠はできているもの、灰色の点線の枠はこれから作るものです。

エラーはどれも契約の ErrorResponse の形（code、message、field、retryable、requestId）で返します。501 は契約にない一時的な状態なので、形だけを ErrorResponse に合わせ、code は INTERNAL にしています。

| パス | 中身 |
| --- | --- |
| `src/index.ts` | Worker の入口 |
| `src/app.ts` | Hono のアプリ。ミドルウェア、ルート、404 と 500 |
| `src/routes.ts` | /api/v1 の9本の一覧と、Bearer が要るか。openapi.yaml の operationId がそろっているかを型で確かめる |
| `src/auth/handlers.ts` | A1・A2・A3 の中身 |
| `src/auth/sessions.ts` | セッションの作成・確認・更新・削除。最後の端末がいなくなったら Google のトークンも消す |
| `src/auth/tokens.ts` | トークンの作り方とハッシュ、15分・90日・60秒の値 |
| `src/google/oauth.ts` | Google のトークンのエンドポイントの呼び出しと、id\_token の確認 |
| `src/google/encryption.ts` | Google のトークンの暗号化（AES-256-GCM） |
| `src/google/accounts.ts` | Google のトークンの保存と更新。T1〜T6 は `getGoogleAccessToken` で access\_token を受け取る |
| `src/clock.ts` | 今の時刻の型。テストで時刻を進めるために、外から渡す |
| `src/errors.ts` | 契約どおりのエラーの応答を作る。`ApiError` を投げると、その形で返る |
| `src/middleware/request-id.ts` | X-Request-Id（BFF が要求ごとに作る。端末から来た値は使わない） |
| `src/middleware/app-version.ts` | X-App-Version の確認と 426（D11） |
| `src/middleware/bearer-auth.ts` | Authorization: Bearer の確認（D10） |
| `src/generated/openapi.d.ts` | openapi.yaml から生成した型。手で直さない |
| `test/fixtures.test.ts` | api/fixtures/ の JSON 例が openapi.yaml に合うか |
| `test/app.test.ts` | BFF の応答を JSON 例と比べる。実装したルートは `IMPLEMENTED` に足す |
| `test/session.test.ts` | 15分・90日の期限、refreshToken の入れ替わり、60秒の猶予、サインアウト、最後の端末の後片付け |
| `test/google-signin.test.ts` | A1 の分岐、暗号化、access\_token の更新、許可がなくなったとき |
| `test/google.ts` | Google の代わりに応答を返す道具。本物の Google には接続しない |
| `test/contract.ts` | openapi.yaml と JSON 例を読んで照合する道具 |
| `test/setup.ts`、`test/db.ts` | テスト用の D1 にマイグレーションを当て、見本の行を入れる道具 |
| `migrations/` | D1 の表（番号順に当てる）。main に入ったファイルは直さず、新しい番号で足す |
| `wrangler.jsonc` | Worker の名前、互換日付、変数、D1 の束ね |

## ログインを続ける仕組み

端末が持つのは accessToken（15分）と refreshToken（90日）の2つだけで、BFF はどちらもハッシュにして D1 に置きます。更新のたびにセッションの「世代」が1つ進み、前の世代の refreshToken は使い終わりになります。動きの決まりは [api-contract.md の A2](../mobile/docs/api-contract.md#a2-post-apiv1authrefresh) にあります。

```mermaid
erDiagram
  google_accounts ||--o{ sessions : "端末ごとに1つ（N2）"
  sessions ||--o{ access_tokens : "15分"
  sessions ||--o{ refresh_tokens : "90日"
  google_accounts {
    text user_id PK "Google の sub"
    text refresh_token_ciphertext "暗号化した値（N4）"
    text refresh_token_iv
    text access_token_ciphertext "暗号化した値、約1時間"
    text access_token_iv
    int access_token_expires_at
    int encryption_key_version "どの鍵で暗号化したか"
    int reauth_required_at "Google に断られた時刻"
  }
  sessions {
    text id PK
    text user_id FK
    text platform
    int generation "今使える世代"
    int expires_at
  }
  access_tokens {
    text token_hash PK "SHA-256"
    text session_id FK
    int expires_at
  }
  refresh_tokens {
    text token_hash PK "SHA-256"
    text session_id FK
    int generation
    int expires_at
    int superseded_at "使い終わった時刻"
  }
```

| 決まり | 理由 |
| --- | --- |
| トークンはハッシュだけを置く | D1 の中身だけが漏れても、セッションを乗っ取られない |
| 使い終わった refreshToken の行も、期限まで残す | 60秒を過ぎてもう一度届いたことに気づくため（N3） |
| 入れ替えは D1 の batch（1つのトランザクション）でまとめて行う | 同時に届いても世代が1つしか進まず、途中で止まった状態が残らない |
| セッションの行を消すと、そのトークンの行も消える | サインアウトの後に使えるトークンが残らない |
| 期限切れの行は、更新とサインインのついでに消す | 定期実行の仕組みを足さずに、行がたまるのを防ぐ |
| 最後の端末のセッションが消えたら、google\_accounts の行も同じトランザクションで消す | 使う人のいない Google の鍵を残さない |

## Google のトークンの扱い

端末は Google のトークンを持ちません。BFF が refresh\_token と access\_token を暗号化して D1 に置き、T1〜T6 のときに取り出します。A1 の分岐は [api-contract.md の A1](../mobile/docs/api-contract.md#a1-post-apiv1authgoogle) にあります。

```mermaid
stateDiagram-v2
  state "行がない" as none
  state "使える" as active
  state "断られた印がある" as reauth
  [*] --> none
  none --> active: A1 で refresh_token を受け取る
  active --> active: access_token を取り直す
  active --> reauth: Google が断った（ほかの端末あり）
  reauth --> active: どれか1台が許可し直す
  active --> none: 最後の端末がいなくなる
  reauth --> none: 最後の端末がいなくなる
```

| 決まり | 理由 |
| --- | --- |
| AES-256-GCM で暗号化し、利用者とトークンの種類も認証の対象に入れる | D1 の中で暗号文を別の利用者の行に移しても、復号できない |
| access\_token も暗号化して置き、期限の60秒前まで使い回す | T1〜T6 のたびに Google へ取りに行かずに済む |
| Google が invalid\_grant を返したときだけ「断られた」とみる | 一時的な失敗（5xx、時間切れ、429）や鍵の設定まちがいで、利用者をサインアウトさせない |
| 「断られた」と分かったら印を付け、A2 はその印で REAUTH\_REQUIRED を返す | A2 のたびに Google へ問い合わせると、15分ごとの更新が遅くなり、Google が止まるとサインインも続けられない |
| ログには Google の error の種類だけを出す | コード、トークン、秘密の値をログに残さない |

## 使い方

Node は 26（`.node-version`）を使います。

```bash
cd bff
npm ci
npm run typecheck   # wrangler types で Env の型を作ってから tsc
npm test            # Vitest（Workers の実行環境で動く）
npm run dev         # ローカルの D1 に migrations/ を当ててから、http://localhost:8787 で起動
npm run gen:types   # api/openapi.yaml を変えたら型を作り直す
```

```bash
curl -i http://localhost:8787/api/v1/snapshot -H 'X-App-Version: 1.0.0+1'
# → 401 UNAUTHENTICATED と X-Request-Id（サインインには、下の「本人が用意する値」と本物の serverAuthCode が要る）
```

`worker-configuration.d.ts` は `wrangler types` が作るファイルで、Git には入れません。`npm run typecheck` と `npm test` が毎回作り直します。

## 変数と秘密の値

| 名前 | 種類 | どこに置くか | 使い始める作業 |
| --- | --- | --- | --- |
| `MIN_APP_VERSION` | 変数 | `wrangler.jsonc` の vars（今は 1.0.0） | I6（426 の判定） |
| `DB` | D1 の束ね | `wrangler.jsonc`。database\_id は H2 で本人が作ってから書き換える | B1（セッション） |
| `GOOGLE_OAUTH_CLIENT_ID` | 秘密 | 手元は `.dev.vars`、本番は `wrangler secret put` | B2（A1） |
| `GOOGLE_OAUTH_CLIENT_SECRET` | 秘密 | 手元は `.dev.vars`、本番は `wrangler secret put` | B2（A1） |
| `GOOGLE_TOKEN_ENCRYPTION_KEY_V1` | 秘密 | 手元は `.dev.vars`、本番は `wrangler secret put` | B2（N4） |

秘密の値はリポジトリにもチャットにも書きません。手元では [.dev.vars.example](.dev.vars.example) を `.dev.vars` にコピーして値を入れ（`.dev.vars` は Git に入りません）、本番は本人が `wrangler secret put <名前>` で入れます。

テストは見本の値を使うので、どれも要りません。`npm test` で「Missing required secrets」という警告が出ますが、そのままで問題ありません。

### 本人が用意する値

本物の Google で確かめるときと、初めてデプロイするときに要ります。今はまだ要りません。

| 名前 | どこで作るか | 気をつけること |
| --- | --- | --- |
| `GOOGLE_OAUTH_CLIENT_ID` | Google Cloud（Web版と同じプロジェクト、R6）の「クライアント」で、種類が「ウェブ アプリケーション」のものを BFF 用に新しく作る（H1） | Web版のクライアントは使わない。同じ値をアプリの `requestOfflineAccess` にも渡す |
| `GOOGLE_OAUTH_CLIENT_SECRET` | 上のクライアントを作ったときに出る | 作ったときにしか表示されない |
| `GOOGLE_TOKEN_ENCRYPTION_KEY_V1` | 手元で `openssl rand -base64 32` を実行する | 手元用と本番用を別にする。なくすと保存したトークンを読めなくなり、全員がサインインし直しになる |

同意画面の公開状態が「テスト」の間は、Google の refresh\_token が7日で切れます。試している間は、7日ごとに REAUTH\_REQUIRED になってサインインし直すのが正しい動きです。

### 暗号化の鍵を入れ替えるとき

1. 新しい鍵を `GOOGLE_TOKEN_ENCRYPTION_KEY_V2` として入れる（V1 は残す）
2. `wrangler.jsonc` の secrets と `src/google/encryption.ts` の `keys` に V2 を足し、`CURRENT_KEY_VERSION` を 2 にする
3. 使われた行から順に、access\_token を取り直すときに V2 で暗号化し直される
4. `SELECT COUNT(*) FROM google_accounts WHERE encryption_key_version = 1` が 0 になったら、V1 を消す

## CI

[.github/workflows/bff.yml](../.github/workflows/bff.yml)（I7）が、PR と main への push のたびに動きます。中身のジョブが走るのは `bff/`、`api/`、bff.yml 自身が変わったときだけで、それ以外は飛ばして緑になります。デプロイはしません（R5）。

```mermaid
flowchart LR
  ev["PR / main への push"] --> ch{"変更の確認<br/>bff/・api/・bff.yml"}
  ch -->|"変わった"| con["契約の構文チェック<br/>Redocly CLI"]
  ch -->|"変わった"| bff["生成した型 → 型チェック → テスト"]
  ch -->|"変わっていない"| skip["飛ばす"]
  con & bff & skip --> res["BFF CI 結果<br/>（H3 で必須チェックにする）"]
  classDef job stroke:#3b82f6,stroke-width:3px
  classDef req stroke:#d97706,stroke-width:3px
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

- T1〜T6 の中身（Google Tasks API の呼び出し）: B3〜B5
- 本物の Google でのサインインの確認: H1 の Web クライアントができてから
- デプロイ、Cloudflare のアカウントと D1 の作成: H2 と実装フェーズ
