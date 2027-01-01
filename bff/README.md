# bff/ — モバイル版の BFF（/api/v1）

モバイル版（Android、KMP）が使う BFF です。Cloudflare Workers の上で Hono（R3）を動かし、Google の refresh\_token とアプリ用セッションは D1（R4）に置きます。**契約の正は [api/openapi.yaml](../api/openapi.yaml)** で（D13）、決めた経緯は [mobile/docs/api-contract.md](../mobile/docs/api-contract.md) にあります。

デプロイはまだしません（R5）。/api/v1 の9本は中身がそろいました。T1 の一覧の読み方は、2027-01-01 に手元で本物の Google を読んで確かめました（[結果](#本物の-google-で確かめた結果2027-01-01)）。A1 と T2〜T6 は、本物の Google ではまだ確かめていません（アプリのサインイン画面ができてから）。

| ルート | 状態 |
| --- | --- |
| Bearer の確認、A2 更新、A3 サインアウト | できた（B1） |
| A1 Google サインイン、Google のトークンの保管と更新 | できた（B2） |
| T1・T2 一覧 | できた（B3） |
| T3・T4 追加・変更 | できた（B4） |
| T5・T6 移動・削除 | できた（B5） |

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
  handler -->|"T1〜T6"| google["Google Tasks API"]
```

エラーはどれも契約の ErrorResponse の形（code、message、field、retryable、requestId）で返します。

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
| `src/google/accounts.ts` | Google のトークンの保存と更新。`getGoogleAccessToken` が access\_token を渡す |
| `src/google/tasks-client.ts` | Google Tasks API の呼び出し。401 の取り直し、時間切れ、エラーの変換。T1〜T6 はここを通す。T1 のまとめた呼び出しは `getMany` |
| `src/google/batch.ts` | Google の batch（multipart/mixed）の要求の組み立てと、応答の読み取り（Content-ID で送った順に戻す） |
| `src/google/http.ts` | Google の応答の読み取りと、回数制限のエラー |
| `src/tasks/handlers.ts` | T1〜T6 の中身 |
| `src/tasks/snapshot.ts` | リストとタスクの集め方。50件ずつのまとめ方、続きのページ、1,000件の打ち切り、一部の失敗 |
| `src/tasks/task-input.ts` | T3〜T5 のボディの確認と、Google に送る形への変換 |
| `src/tasks/google-model.ts` | Google のリスト・タスクから契約の形への変換 |
| `src/request-body.ts` | JSON のボディの読み取りと、契約にない項目の 400 |
| `src/clock.ts` | 今の時刻の型。テストで時刻を進めるために、外から渡す |
| `src/errors.ts` | 契約どおりのエラーの応答を作る。`ApiError` を投げると、その形で返る |
| `src/middleware/request-id.ts` | X-Request-Id（BFF が要求ごとに作る。端末から来た値は使わない） |
| `src/middleware/app-version.ts` | X-App-Version の確認と 426（D11） |
| `src/middleware/bearer-auth.ts` | Authorization: Bearer の確認（D10） |
| `src/generated/openapi.d.ts` | openapi.yaml から生成した型。手で直さない |
| `test/fixtures.test.ts` | api/fixtures/ の JSON 例が openapi.yaml に合うか |
| `test/app.test.ts` | BFF の応答を JSON 例と比べる |
| `test/session.test.ts` | 15分・90日の期限、refreshToken の入れ替わり、60秒の猶予、サインアウト、最後の端末の後片付け |
| `test/google-signin.test.ts` | A1 の分岐、暗号化、access\_token の更新、許可がなくなったとき |
| `test/task-lists.test.ts` | T1・T2 のページ送り、打ち切り、一部の失敗、Google のエラーの変換 |
| `test/task-batch.test.ts` | batch の組み立てと読み取り、外への呼び出しの回数、続きのページ、一部の失敗、応答の欠け、ログ |
| `test/task-changes.test.ts` | T3・T4 で Google に送る中身、入力の確認、やり直さないこと、Google のエラーの変換 |
| `test/task-moves.test.ts` | T5・T6 で Google に送る中身、親の引き継ぎ、取り消し、やり直さないこと、Google のエラーの変換 |
| `test/google.ts`、`test/google-tasks.ts` | Google（トークンと Tasks API）の代わりに応答を返す道具。本物の Google には接続しない |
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

## 一覧の取り方（T1・T2）

T1 は、リスト一覧を取ってから、リストごとに「未完了」と「完了」を別々に取ります。この取得は Google の batch（`https://tasks.googleapis.com/batch`）にまとめて送ります。並べ分けはアプリがするので、BFF は集めて形を直すだけです。

```mermaid
flowchart TD
  t1["T1 snapshot"] --> lists["リスト一覧を全ページ取る"]
  lists --> jobs["リストごとの取得を並べる<br/>未完了 showCompleted=false<br/>完了（completedMin があるときだけ）"]
  jobs --> batch["50件ずつ batch にまとめ、1つずつ順に送る"]
  batch --> page{"続きのページがある？"}
  page -->|"ある・1,000件未満"| jobs
  page -->|"ある・1,000件に届いた"| cut["打ち切り<br/>truncated を true"]
  page -->|"ない"| merge["まとめて返す"]
  cut --> merge
  batch -->|"中の応答が1つでも失敗・欠けた"| fail["残りのまとまりを送らず 502（D6）"]
```

| リストの数（どれも100件以下） | 1つずつ取ると | まとめたとき |
| --- | --- | --- |
| 21個 | 43回 | 2回 |
| 50個 | 101回（無料枠の上限を超える） | 3回 |
| 100個 | 201回（無料枠の上限を超える） | 5回 |

access\_token を取り直すと1〜2回増えます。Google の側には、中の要求が1つずつ届くので、Tasks API の1日の回数は、1つずつ取るときと同じ数だけ数えられるとみておく（文書にはない）。

| 決まり | 理由 |
| --- | --- |
| 1回の batch に入れるのは50件まで。2つ以上あるときは1つずつ順に送る | Tasks API の文書に上限はない。Gmail の文書が勧める50にそろえ、回数制限に当たりにくくする |
| 応答は Content-ID で送った順に戻す。足りない・読めないものは、空のリストとみなさず 502 | Google は応答の順番を約束していない。タスクが消えたように見せない |
| 1リスト1,000件（D4）は、未完了と完了を合わせて数え、未完了を先に残す | 契約の「1リスト1,000件」のとおり。やることのほうが、終わったことより大事 |
| 1つでも失敗したら全体を 502 にし、残りのまとまりを送らない | D6。Google の回数を無駄に使わない |
| 回数制限・許可の取り消し・許可なしは、1つのリストだけでも 502 にせず、429・401・403 で返す | アプリの動きが違う（待つ、サインインし直す、許可を求め直す） |
| 401 なら access\_token を1回だけ取り直し、batch 全体を送り直す | 期限の計算がずれたときに直る。読むだけなので、2回送っても変わらない |
| 時間切れは、全体の25秒だけ（batch には1件用の10秒をかけない） | 何件分も待つので、10秒では足りないおそれがある。アプリの時間切れ（30秒）より先に、契約の形で答える |
| 中の失敗が何件あっても、ログは1行にまとめる。トークンとタスクの中身は出さない | 最大50行になるのを防ぐ |
| 取っている間に完了・移動して2回現れたタスクは、新しいほうだけを返す | 同じ ID のタスクが2つあると、アプリの一覧が壊れる |
| `fetchedAt` は、取り始めた時刻 | 取っている間の変更が入っているとは限らない |

### 上限（2026-12-31 に公式の文書で確認）

| 上限 | 値 | T1 での使い方 |
| --- | --- | --- |
| Workers から外への呼び出し（1つの要求につき） | 無料 50回、有料 10,000回 | 1 ＋ 切り上げ（取得の数 ÷ 50）。取得の数は、リスト数 × 2 ＋ 100件を超えたぶんのページ数。トークンの取り直しで1〜2回増える |
| Workers の CPU 時間（待ち時間は数えない） | 無料 10ミリ秒、有料は既定で30秒 | 手元の目安で、リスト21個・約1,000件のとき最初の1回が約6ミリ秒、リスト100個・1,000件で約10ミリ秒。Workers での実測はデプロイ後 |
| Google Tasks API | 1日 50,000回（batch の数え方は文書にない。Gmail・Calendar は中の要求を1つずつ数える） | リスト10個なら1回の更新で21回。1日に約2,300回の更新ぶん |

無料枠でも、リスト100個で5回、リスト100個すべてに未完了が1,000件ずつあっても23回で収まります。**次に当たりそうな上限は CPU 時間です**。近づいたかどうかは、エラーのログの `calls` と、Cloudflare の画面の CPU 時間で分かります。無料枠のまま進めることは 2026-12-31 に決まりました。CPU 時間は、H2 のデプロイの後に見ます。

出典: [Workers の上限](https://developers.cloudflare.com/workers/platform/limits/)、[API ごとの batch が残っていること](https://developers.googleblog.com/en/discontinuing-support-for-json-rpc-and-global-http-batch-endpoints/)、[Gmail の batch](https://developers.google.com/workspace/gmail/api/guides/batch)、[Workers の料金](https://developers.cloudflare.com/workers/platform/pricing/)、[Tasks API の上限](https://developers.google.com/workspace/tasks/limits)、[tasks.list](https://developers.google.com/workspace/tasks/reference/rest/v1/tasks/list)

### 本物の Google で確かめた結果（2027-01-01）

アーガマさんが手元の PC で、#241 の T1 のコードを本物の Google につないで確かめました。読むだけの許可（`tasks.readonly`）を使い、Workers ではなく Node で動かしています。リストは21個で、1回読んだ後に、12秒おきに続けて5回読みました。

| 確かめたこと | 結果 |
| --- | --- |
| 応答 | 6回とも 200。回数制限（429）には当たらなかった |
| かかった時間 | 1.0〜1.1秒 |
| 外への呼び出し | 毎回2回（中の読み取りは43回） |
| 中身 | 1つずつ読んだ結果と同じ |

まだ確かめていないこと:

| 項目 | いつ確かめるか |
| --- | --- |
| Cloudflare 上の CPU 時間（無料枠は10ミリ秒） | H2 のデプロイの後 |
| デプロイした BFF を通した動き | H2 のデプロイの後 |
| Google の1日の回数が、まとめたときにいくつと数えられるか | Google Cloud の使用回数の画面で見る。今は、中の要求を1つずつ数えるとみておく |

## 追加と変更（T3・T4）

入力を確かめてから Google を1回だけ呼び、返ってきたタスクを契約の形にして丸ごと返します。

```mermaid
flowchart TD
  body["T3・T4 のボディ"] --> check{"契約に合うか"}
  check -->|"合わない"| e400["400 INVALID_ARGUMENT<br/>Google は呼ばない"]
  check -->|"合う"| call["tasks.insert / tasks.patch"]
  call -->|"200"| ok["201 / 200 変わった後のタスク"]
  call -->|"401（1回目）"| renew["access_token を取り直す"] --> call
  call -->|"404"| e404["404 NOT_FOUND"]
  call -->|"400・422"| e400g["400 INVALID_ARGUMENT"]
  call -->|"5xx・時間切れ"| e502["502 UPSTREAM_ERROR<br/>やり直さない"]
```

回数制限（429）、許可の取り消し（401）、許可なし（403）は T1・T2 と同じです。

| T4 で届いた値 | Google に送る値 |
| --- | --- |
| キーがない | 送らない（変わらない） |
| `title: "…"` | そのまま。前後の空白も BFF では削らない |
| `notes: null` か `""` | `notes: null`（消える） |
| `due: "2026-12-24"` | `due: "2026-12-24T00:00:00.000Z"` |
| `due: null` | `due: null`（消える） |
| `status: "completed"` | `status` だけ。完了の時刻は Google が付ける |
| `status: "needsAction"` | `status` と `completed: null` |

T3 では、null と空のメモは送りません。

| 決まり | 理由 |
| --- | --- |
| 5xx と時間切れでは、BFF はやり直さない | Google の側では済んでいるかもしれず、追加をやり直すと2件になる（D8）。アプリは 502 を受けると一覧を取り直すので、済んでいれば画面に出る |
| 401 なら access\_token を取り直して、もう一度だけ送る | 401 は Google が中身を見る前に断った応答なので、2件にはならない |
| Google の 400・422 は INVALID\_ARGUMENT（field は null） | BFF の確認を通った値を Google が受け付けなかったとき。BFF の不具合（500）とは分ける |
| Google が削除済みのタスクを返したら 404 | 消えたタスクを、変えられたように見せない |
| 長さは文字（コードポイント）で数える | 契約の maxLength と同じ数え方。絵文字も1文字 |

出典: [tasks.insert](https://developers.google.com/workspace/tasks/reference/rest/v1/tasks/insert)、[tasks.patch](https://developers.google.com/tasks/reference/rest/v1/tasks/patch)、[部分的な変更で null を送ると項目が消えること](https://developers.google.com/tasks/performance)（2026-12-23 に確認）

## 移動と削除（T5・T6）

T5 は、別のリストへの移動と手動順の並べ替えを1本で受けます。Google の tasks.move は、親を渡さないとタスクを一番上の階層へ移します。そこで、先に tasks.get で今の親を見てから動かします。

```mermaid
flowchart TD
  body["T5 のボディ"] --> get["tasks.get<br/>今の親と状態を見る"]
  get -->|"ない・削除済み"| e404["404 NOT_FOUND"]
  get -->|"完了して非表示で、<br/>previousId がある"| e400["400 MOVE_NOT_ALLOWED"]
  get -->|"動かせる"| same{"移す先は別のリスト？"}
  same -->|"いいえ"| reorder["今の親を付けて tasks.move<br/>サブタスクは親から外れない"]
  same -->|"はい"| other["destinationTasklist を付けて tasks.move<br/>一番上の階層に入る"]
  reorder & other -->|"200"| ok["200 移動した後のタスク"]
  reorder & other -->|"404"| e404
  reorder & other -->|"400・422"| e400
  del["T6"] --> call["tasks.delete"]
  call -->|"できた"| e204["204"]
  call -->|"もうない（404・410）"| e204
```

回数制限、許可の取り消し・許可なし、5xx と時間切れは T3・T4 と同じです。

| T5 で届いた値 | Google に送る値 |
| --- | --- |
| `destinationListId` がない、または今のリストと同じ | `parent` に今の親（親がなければ送らない） |
| `destinationListId` が別のリスト | `destinationTasklist`。`parent` は送らない |
| `previousId: "…"` | `previous` |
| `previousId` がない、null、空の文字列 | 送らない（先頭に入る） |

| 決まり | 理由 |
| --- | --- |
| 別のリストへ移すときも、先に tasks.get を呼ぶ | 消えたタスクと消えたリストをログで見分けられ、非表示のタスクの制限も Google に送る前に分かる。増えるのは1回だけ |
| 完了して非表示のサブタスクの並べ替えは MOVE\_NOT\_ALLOWED | Google では親を持てない。親を付けずに送ると、頼まれていないのに親から外れる |
| 操作履歴の取り消しは、元のリストの ID と直前のタスクの ID を付けた T5 | 専用の API を作らない。サブタスクは、元の親の下ではなく一番上の階層に戻る（[design.md](../mobile/docs/design.md) の決まり） |
| 5xx と時間切れでは、移動も削除もやり直さない | T3・T4 とそろえる。アプリが一覧を取り直して、実際の結果に合わせる |
| 移動の POST に、長さ0のボディを付ける | Content-Length がない POST を Google は 411 で断る（2026-12-23 に見本のトークンで確認） |
| 削除で Google が 400・422 を返したら 500 | 契約の T6 に 400 がない |

出典: [tasks.move](https://developers.google.com/workspace/tasks/reference/rest/v1/tasks/move)、[tasks.delete](https://developers.google.com/workspace/tasks/reference/rest/v1/tasks/delete)、[tasks.get](https://developers.google.com/workspace/tasks/reference/rest/v1/tasks/get)（2026-12-23 に確認）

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
| `MIN_APP_VERSION` | 変数 | `wrangler.jsonc` の vars（今は 1.0.0）。アプリは今 0.1.0 なので、つなぐと 426 で止まる。サインイン画面の作業でそろえる | I6（426 の判定） |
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

[.github/workflows/bff.yml](../.github/workflows/bff.yml)（I7）が、PR と main への push のたびに動きます。中身のジョブが走るのは `bff/`、`api/`、bff.yml 自身が変わったときだけで、それ以外は飛ばして緑になります。続けて push すると、PR では前の実行を取り消し、main では取り消さずにマージごとに最後まで動かします。デプロイはしません（R5）。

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

- 本物の Google でのサインイン・追加・変更・移動・削除の確認: アプリのサインイン画面ができてから。一覧の読み方は 2027-01-01 に確かめた。移動で ID が変わらないか、サブタスクのある親を移動・削除したときの動き、直前のタスクが消えていたときに返るのが 404 か 400 かも見る。`completedMin` を渡した呼び出しに未完了も混ざるかも見る（どちらでも結果は同じ。混ざるなら、リストごとの2回を1回に減らせる）。変更で null を送った項目が消えるか、消えたリスト・タスクで返るのが 404 か 400 か、親を完了にしたときのサブタスクの動きも見る。アプリの側では、`setPrompt(Prompt.CONSENT)` で許可画面が出直すか（Google の説明が2か所で食い違っている）
- デプロイ、Cloudflare のアカウントと D1 の作成: H2 と実装フェーズ。アドレスは `today-todo-api.argama147.com`（2026-12-23 に決定、まだつないでいない）
