# 今日のタスク モバイル版 BFF API契約

> Claude Doc「今日のタスク モバイル版 BFF API契約」から 2026-12-17 に移した版です。これからはこのファイルを正にして、変更は Pull Request で行います。

> **2026-12-18 から、API契約の正は [api/openapi.yaml](../../api/openapi.yaml)（OpenAPI 3.1）です（D13）。** 項目の形・必須かどうか・エラーコードがこの文書と食い違ったら openapi.yaml に合わせます。この文書は決めた内容とその理由の記録として残し、契約を変えるときは openapi.yaml、[api/fixtures/](../../api/fixtures/) の JSON 例、この文書の該当する節を同じ Pull Request で直します。

モバイル版（Android、KMP共有）は新しく作る /api/v1 のBFF API（認証3本とタスク6本）だけを使い、Web版とChrome拡張が使う /api/tasks は今のまま残す案です。BFFはリストと未整列のタスクを返し、期限別・リスト別の並べ分けは共有モデルで行います（Q11）。決めるべき点D1〜D13は2026-12-17にすべて決まり、最後の「決定事項」の節にまとめています。

## 前提

この契約は、Q1〜Q23（2026-12-15に決定）と全体設計の文書（2026-12-16改訂）に合わせています。読んだのは GitHub argama147/daily-todo-management の main、コミット 6d4876c（PR #158 のマージ、2026-07-22）の src/app/api/tasks/route.ts、src/app/api/tasks/lists/route.ts、auth.ts、src/proxy.ts、src/lib/tasks.ts、API\_NOTES.md と、TaskList.tsx の fetch 呼び出しです。Google Tasks API は公式リファレンスで項目と制限を確かめました。

| 決定 | APIへの効き方 |
| --- | --- |
| 期限は日付だけ（Q1） | due は "YYYY-MM-DD" の文字列。時刻は送らず、返さない |
| 端末のタイムゾーン、並べ分けは共有モデル（Q2・Q11） | 一覧はリストと未整列のタスクを返す。BFFはタイムゾーンを受け取らず、端末が「今日」を決める |
| 削除は数秒の取り消し、その間はAPIを呼ばない（Q8） | 猶予が過ぎてから DELETE を呼ぶ。取り消し用のAPIは作らない |
| リスト移動は tasks.move（Q9）、長押しで手動順の並べ替え（Q21） | 移動と並べ替えを1本の move にまとめる |
| リスト別は手動順（Q13） | タスクに position と parentId を返す |
| 項目ごとにすぐ保存（Q19） | PATCH は変える項目だけを受け、更新後のタスクを返す |
| 設定は端末ごと、後でBFFで同期（Q5） | 初版に設定のAPIはない。後で /api/v1/settings を足す |
| 最初の版はキャッシュ表示（Q7） | 一覧は1回の応答で丸ごと返し、そのまま端末に保存できる形にする |
| Googleのトークンは BFF だけが持つ | 端末にはアプリ用のセッションだけを返す |

この契約の形に効くアプリ用セッションの形（D2）と100件を超えるタスクの扱い（D4）は決まりました。トークンの保管先は D1 です（R4、N4）。端末内のキャッシュは DataStore に JSON で保存します（N6）。まだ決まっていないOAuthの審査は、この契約の形を変えません。

## 今のWeb版のAPI

今のBFFはNext.jsのRoute Handlerの5本で、認証はNextAuthの暗号化Cookieです。モバイル版にそのまま使うと、分類がJST固定であること、リスト移動でタスクIDが変わること、エラーの種類を見分けられないことが問題になります。

| メソッドとパス | 要求 | 応答 | モバイルで困る点 |
| --- | --- | --- | --- |
| GET /api/tasks | なし | 9区分に分類済みのJSON（todayTasks、expiredTasks など） | 分類がJST固定。1リスト100件で打ち切り。Googleを 1＋2N 回呼ぶ |
| GET /api/tasks/lists | なし | { lists: \[{ id, title }\] } | なし |
| POST /api/tasks | { listId, title, notes?, due? } | { success, taskId } | 作ったタスクの中身を返さない |
| PATCH /api/tasks | { taskId, listId, status?, due?, title?, notes?, newListId? } | { success } | newListId は「新リストに作成して元を削除」でIDが変わる。期限は due: "" で消す |
| DELETE /api/tasks | ボディに { taskId, listId } | { success } | ボディ付きのDELETEは中継で落とされることがある |

エラーは { error: "Unauthorized" } や { error: "Failed to update task" } のような英語の文字列だけで、401と500以外の区別がありません。Chrome拡張には src/proxy.ts で /api/tasks にCORSを付け、本番のCookieを SameSite=None にしています。

## エンドポイント一覧

モバイル版が使うのは次の9本です。タスクのIDはパスに入れ、ボディ付きのDELETEはやめます。パスの頭は /api/v1 です（D1）。

| # | メソッドとパス | 用途 | BFFが呼ぶGoogle API |
| --- | --- | --- | --- |
| A1 | POST /api/v1/auth/google | serverAuthCode を渡してサインインし、アプリ用セッションを受け取る | OAuthのコード交換 |
| A2 | POST /api/v1/auth/refresh | アプリ用セッションの更新 | なし（許可が取り消されたかは、T1〜T6 などで Google に断られたときの印で見る） |
| A3 | POST /api/v1/auth/signout | サインアウト | なし（D3） |
| T1 | GET /api/v1/snapshot | リスト一覧、未完了の全タスク、指定時刻以降に完了したタスクを一度に取る | tasklists.list、リストごとに tasks.list |
| T2 | GET /api/v1/lists | リスト一覧だけを取る | tasklists.list |
| T3 | POST /api/v1/lists/{listId}/tasks | タスクの追加 | tasks.insert |
| T4 | PATCH /api/v1/lists/{listId}/tasks/{taskId} | タイトル・メモ・期限の変更、完了と取消 | tasks.patch |
| T5 | POST /api/v1/lists/{listId}/tasks/{taskId}/move | 別のリストへの移動と、手動順の並べ替え | tasks.move |
| T6 | DELETE /api/v1/lists/{listId}/tasks/{taskId} | 削除 | tasks.delete |

通知（毎日1回）とタブの件数は T1 の結果から端末で計算するので、専用のAPIは作りません。Undo も逆の操作を T4・T5 で送るだけで、専用のAPIはありません。

## 共通の決まりとデータの型

どのエンドポイントも JSON（UTF-8、キーは camelCase）で、A1・A2 以外は Authorization: Bearer で認証します。初版は Cookie を使わず、Web版を /api/v1 に移すときに Cookie も受けます（D10）。

| 項目 | 決まり |
| --- | --- |
| 期限 | "YYYY-MM-DD"。Kotlin では kotlinx-datetime の LocalDate。BFF は Google の due の先頭10文字を返し、送るときは T00:00:00.000Z を付けて Google に渡す |
| 時刻 | completedAt・updatedAt などは RFC 3339 の UTC（末尾 Z）。Kotlin では Instant |
| タイムゾーン | BFF は受け取らない。「今日」は端末のタイムゾーンで端末が決め、必要なときは時刻（completedMin）で渡す |
| 値がないとき | 応答では項目を省かず null を返す。PATCH では「キーがない＝変えない」「null＝消す」 |
| 知らない項目 | 端末は無視する（Json の ignoreUnknownKeys）。項目の追加は同じバージョンのまま行い、名前の変更・削除・意味の変更は /api/v2 にする |
| リクエストID | BFF はすべての応答に X-Request-Id を付ける。エラーにも同じ値を入れる |
| アプリの版 | 端末は X-App-Version（例: 1.0.0+1）を毎回送る。古すぎる版には 426 UPGRADE\_REQUIRED を返す（D11） |

### TaskList

```json
{ "id": "MTIzNDU2Nzg5", "title": "畑", "updatedAt": "2026-12-15T03:12:00Z" }
```

| 項目 | 型 | 中身 |
| --- | --- | --- |
| id | string | Google のタスクリストID |
| title | string | リスト名。空なら "" のまま返し、「(無題のリスト)」の表示は端末の文字列リソースで出す |
| updatedAt | Instant | 最後に変わった時刻 |

### Task

```json
{
  "id": "dGFzay0x",
  "listId": "MTIzNDU2Nzg5",
  "title": "玉ねぎの苗を植える",
  "notes": "マルチを先に張る",
  "status": "needsAction",
  "due": "2026-12-17",
  "completedAt": null,
  "parentId": null,
  "position": "00000000000000000003",
  "updatedAt": "2026-12-15T03:12:00Z",
  "etag": "\"LTE2MjU0\"",
  "webViewLink": null
}
```

| 項目 | 型 | 中身 |
| --- | --- | --- |
| id | string | Google のタスクID。移動しても変わらない（T5） |
| listId | string | 入っているリストのID |
| title | string | 1024文字まで。空なら "" のまま返し、「(タイトルなし)」は端末で出す |
| notes | string または null | 8192文字まで |
| status | "needsAction" または "completed" | 完了かどうか |
| due | LocalDate または null | 期限の日付。null は期限なし |
| completedAt | Instant または null | 完了した時刻。「今日完了」はこれを端末のタイムゾーンの日付にして決める |
| parentId | string または null | 親タスクのID。サブタスクを親の下に出すのに使う |
| position | string | 同じ親の中での並び順。文字列として辞書順に比べる。リスト別の手動順に使う |
| updatedAt | Instant | 最後に変わった時刻 |
| etag | string | 版を表す値。初版は返すだけで使わない（D7） |
| webViewLink | string または null | Google Tasks の画面を開くURL。「Google Tasksで開く」は初版の外なので、項目だけ用意する |

Google の deleted・hidden・links・assignmentInfo は返しません。削除済みは BFF が除き、割り当てタスク（Docs や Chat から割り当てられたもの）は取得しません（D12）。

### User

```json
{ "id": "108234567890123456789", "email": "user@example.com", "name": "アーガマ", "pictureUrl": null }
```

id は Google の sub（利用者ごとに変わらない番号）です。設定画面のアカウント欄に出します。

## 認証

端末はGoogleの認可コード（serverAuthCode）をBFFに渡し、代わりにアプリ用の accessToken と refreshToken を受け取ります。Google の access\_token と refresh\_token は端末に返しません。

1. アプリが Play services の AuthorizationClient で、4つのスコープ（openid、email、profile、tasks）と requestOfflineAccess（BFF の Web クライアントID）を指定して serverAuthCode を受け取る
2. A1 に serverAuthCode を送る。BFF は Google と交換し、id\_token で利用者（sub）を確かめ、tasks スコープが許可されたかを確かめ、Google の refresh\_token を暗号化して D1 に保管する（R4、N4）
3. BFF はアプリ用の accessToken（短命）と refreshToken（長命）を返す
4. 端末は 401 UNAUTHENTICATED を受けたら A2 で更新し、元の要求を1回だけやり直す（Ktor の Auth プラグインの refreshTokens に当たる）
5. A2 が SESSION\_EXPIRED、またはどこかで REAUTH\_REQUIRED が返ったら、サインイン画面に戻す

```mermaid
sequenceDiagram
  participant App as Androidアプリ
  participant Play as Play services
  participant BFF as BFF（/api/v1）
  participant G as Google
  App->>Play: AuthorizationClient（tasks スコープ、requestOfflineAccess）
  Play-->>App: serverAuthCode
  App->>BFF: A1 POST /auth/google
  BFF->>G: 認可コードを交換
  G-->>BFF: access_token、refresh_token、id_token
  BFF-->>App: accessToken（15分）、refreshToken（90日）
  App->>BFF: T1〜T6（Bearer accessToken）
  BFF-->>App: 401 UNAUTHENTICATED
  App->>BFF: A2 POST /auth/refresh
  BFF-->>App: 新しい accessToken と refreshToken
  App->>BFF: 元の要求を1回だけやり直す
```

セッションは、短命の不透明な accessToken（寿命15分）と、使うたびに新しくなる refreshToken（寿命90日）です（D2）。端末ごとに1つ作り、同じアカウントで複数の端末にサインインできます（N2）。

### A1 POST /api/v1/auth/google

```json
{ "serverAuthCode": "4/0AQSTgQ...", "platform": "android" }
```

200 の応答:

```json
{
  "accessToken": "at_...",
  "accessTokenExpiresAt": "2026-12-16T13:00:00Z",
  "refreshToken": "rt_...",
  "user": { "id": "108234567890123456789", "email": "user@example.com", "name": "アーガマ", "pictureUrl": null }
}
```

| エラー | いつ |
| --- | --- |
| 400 INVALID\_ARGUMENT | serverAuthCode がない |
| 401 AUTH\_CODE\_INVALID | Google との交換に失敗した（コードの期限切れ、使用済み） |
| 401 REAUTH\_REQUIRED | Google が refresh\_token を返さず、BFF にも使えるものがない（B2 で追加） |
| 403 SCOPE\_MISSING | 利用者が tasks の許可を外した |

Google が refresh\_token を返すのは、最初に許可したときと、許可画面を出し直したときだけです。同じアカウントでもう一度サインインしたときは、ふつう返りません。そこで、返らなかったときは次のように分けます。

```mermaid
flowchart TD
  a["A1 serverAuthCode が届く"] --> x{"Google と交換"}
  x -->|"断られた"| e1["401 AUTH_CODE_INVALID"]
  x -->|"できた"| sc{"tasks の許可があるか"}
  sc -->|"ない"| e2["403 SCOPE_MISSING"]
  sc -->|"ある"| rt{"refresh_token が<br/>返ってきたか"}
  rt -->|"返った"| save["暗号化して保存"] --> ok["200 セッションを返す"]
  rt -->|"返らない"| old{"保存したものが<br/>今も使えるか"}
  old -->|"使える<br/>（ほかの端末が残っている）"| ok
  old -->|"ない・失効している"| e3["401 REAUTH_REQUIRED"]
  e3 --> again["アプリが許可画面を出し直す"] -.->|"新しい serverAuthCode"| a
  classDef good stroke:#2e8b57,stroke-width:3px
  classDef bad stroke:#c0392b,stroke-width:3px
  classDef app stroke:#d97706,stroke-width:3px,stroke-dasharray:5 5
  class ok good
  class e1,e2,e3 bad
  class again app
```

緑の枠はサインインできた、赤い枠は契約のエラー、オレンジの点線の枠はアプリがすることです。

| 場面 | 利用者に見えること |
| --- | --- |
| 初めてのサインイン | 許可画面が1回出る |
| 2台目のサインイン | ふつうは許可画面が出ない（1台目の許可を使う） |
| 最後の端末でサインアウトした後のサインイン | 許可画面がもう一度出る。保存した refresh\_token を消してあるため |
| Google 側で許可を取り消した後のサインイン | 許可画面が出る（Google にとっては最初の許可と同じ） |

許可画面を出し直すには、アプリが AuthorizationRequest に `requestOfflineAccess(serverClientId)` と `setPrompt(Prompt.CONSENT)` を付けます。最初から付けると毎回許可画面が出るので、A1 が REAUTH\_REQUIRED を返したときだけ付けます。手元に前のセッションが残っているときは、サインインし直す前に A3 を呼びます。残したままだと、その端末が2台に数えられます。

### A2 POST /api/v1/auth/refresh

```json
{ "refreshToken": "rt_..." }
```

200 の応答は A1 から user を除いた形（accessToken、accessTokenExpiresAt、refreshToken）です。refreshToken は毎回新しくなり（寿命90日）、渡した古いものは使い終わりになります。

電波が切れて応答を受け取れないと、端末には古い refreshToken しか残りません。そこで、使い終わったものがもう一度届いたときは、60秒以内かどうかで分けます（N3）。

```mermaid
flowchart TD
  r["refreshToken が届く"] --> known{"BFF にあるか"}
  known -->|"ない"| e1["401 SESSION_EXPIRED"]
  known -->|"ある"| used{"使い終わっているか"}
  used -->|"まだ使っていない"| ttl{"90日以内か"}
  used -->|"60秒以内に使った"| ttl
  used -->|"60秒より前に使った"| cut["この端末のセッションを切る"] --> e2["401 SESSION_EXPIRED"]
  ttl -->|"はい"| ok["200 新しい組を返す"]
  ttl -->|"いいえ"| e1
  classDef good stroke:#2e8b57,stroke-width:3px
  classDef bad stroke:#c0392b,stroke-width:3px
  classDef cutoff stroke:#c0392b,stroke-width:3px,stroke-dasharray:5 5
  class ok good
  class e1,e2 bad
  class cut cutoff
```

緑の枠は続けて使える、赤い枠はサインインし直し、赤い点線の枠はセッションを切る動きです。

| 場面 | BFF の動き |
| --- | --- |
| 60秒以内にもう一度届いた | また新しい組を返す。前に返した組とは別の値（BFF はハッシュしか持たないので、同じ値は返せない）。60秒は最初に使ったときから数え、使い直しても延びない |
| 同じ refreshToken が同時に2回届いた | どちらにも、使える組を返す。アプリは最後に保存したほうを使えばよい |
| 2組できた後、片方で更新した | もう片方も使い終わりになり、60秒を過ぎて届くとセッションを切る |
| 更新した後の、前の accessToken | 自分の期限（15分）までは使える。送信中の要求を落とさないため |

| エラー | いつ |
| --- | --- |
| 400 INVALID\_ARGUMENT | refreshToken がない、契約にない項目がある |
| 401 SESSION\_EXPIRED | refreshToken が無効（知らない値、期限切れ、使い終わって60秒を過ぎた、サインアウト済み） |
| 401 REAUTH\_REQUIRED | Google に許可を断られたことが、BFF に分かっている |

A2 のたびに Google へ問い合わせることはしません。Google に refresh\_token を断られたら（B3 からの T1〜T6 と、A1）、BFF が利用者の行に印を付け、A2 はその印を見ます。REAUTH\_REQUIRED を返したら、その端末のセッションは消します。どれか1台が許可し直せば印は消え、まだサインイン中のほかの端末はそのまま使えます。

### A3 POST /api/v1/auth/signout

Bearer つきの空のボディで、204 を返します。BFF はこのセッションを消します。同じアカウントでサインインしているほかの端末は、そのまま使えます（N2）。Google の許可は取り消しません（D3）。許可の取り消しは設定画面に別の操作として置きます。

BFF が預かっている Google の refresh\_token は、その利用者の最後の端末がいなくなったらすぐ消します（2026-12-23 に決定）。

| 端末がいなくなる理由 | ほかの端末が残っている | 最後の端末だった |
| --- | --- | --- |
| サインアウト（A3） | 残す | 消す |
| 使い終わった refreshToken が60秒を過ぎて届いた（N3） | 残す | 消す |
| 90日使わなかった | 残す | 消す（だれかのサインインか更新のついでに片付ける） |
| Google に許可を断られた | 使えなくなった値だけを消し、印を残す | 消す |

アプリを消しただけの端末は BFF から見えないので、最後に使ってから90日たつまでは「残っている端末」に数えます。

Google 側で許可が取り消された、または Google の refresh\_token が失効したときは、どのAPIも 401 REAUTH\_REQUIRED を返します。

## タスクのAPI

一覧は T1 の1回で取り、操作は T3〜T6 が更新後のタスクを返すので、端末は再取得を待たずにキャッシュを書き換えられます。

### T1 GET /api/v1/snapshot

クエリは completedMin（任意、RFC 3339 の時刻）だけです。この時刻以降に完了したタスクも返し、省くと完了タスクは返しません。期限別の「今日完了」だけなら、端末のタイムゾーンの今日0時を渡します。リスト別では直近7日分の完了を出すので、7日前の0時を渡します（D5）。

```
GET /api/v1/snapshot?completedMin=2026-12-15T15:00:00Z
```

```json
{
  "lists": [ { "id": "MTIzNDU2Nzg5", "title": "畑", "updatedAt": "2026-12-15T03:12:00Z" } ],
  "tasks": [ { "id": "dGFzay0x", "listId": "MTIzNDU2Nzg5", "title": "玉ねぎの苗を植える", "notes": null, "status": "needsAction", "due": "2026-12-17", "completedAt": null, "parentId": null, "position": "00000000000000000003", "updatedAt": "2026-12-15T03:12:00Z", "etag": "\"LTE2MjU0\"", "webViewLink": null } ],
  "completedMin": "2026-12-15T15:00:00Z",
  "fetchedAt": "2026-12-16T12:00:00Z",
  "truncated": false
}
```

- tasks はリストをまたいだ1つの配列で、順番に意味はありません。期限別・リスト別の並べ分け、タブの件数、通知の区分は共有モデルの TaskCategorizer で決めます
- 未完了は全件、完了は completedAt が completedMin 以降のものだけです。Google Tasks のアプリで完了したタスクは非表示扱いになるので、BFF は showHidden も付けて取ります
- Google への呼び出しは Web 版と同じく、tasklists.list を1回と、リストごとに未完了用と完了用の tasks.list を各ページです。完了用には Google の completedMin を渡して件数を絞ります。完了用の1回で未完了も取れるかは確かめていないので、2セットのままにします
- Google の tasks.list は1ページ最大100件です。BFF が nextPageToken を最後まで追って全件を返し、上限の1リスト1,000件を超えたら打ち切って truncated を true にします（D4）
- 一部のリストの取得に失敗したら、全体を 502 UPSTREAM\_ERROR にします（D6）。端末はキャッシュを表示したままにします
- 応答はそのまま端末に保存し、次の起動で先に出します（Q7）。初版では ETag と 304 の差分取得は使いません

### T2 GET /api/v1/lists

{ "lists": \[TaskList\] } を返します。共有から追加するときなど、一覧を取り直さずにリストを選ばせたい場面で使います。

### T3 POST /api/v1/lists/{listId}/tasks

```json
{ "title": "玉ねぎの苗を植える", "notes": null, "due": "2026-12-17" }
```

201 で { "task": Task } を返します。作ったタスクを丸ごと返すので、楽観的更新の仮のIDをすぐ本物に差し替えられます。

- title は必須で、空白だけは不可。1024文字まで。notes は8192文字まで。due は日付か null
- 期限の初期値（表示中の区分に合わせる、Q6）は端末が決めて due に入れます
- 初版は parentId と並びの位置を受けません。Google の既定どおりリストの先頭に入ります
- 通信が切れて再送すると2件できることがあります。初版はオフライン中の後送りがないので自動で再送しません。重複は防がず、オフライン中の後送りを入れるときに Idempotency-Key を足します（D8）

### T4 PATCH /api/v1/lists/{listId}/tasks/{taskId}

変える項目だけを送り、200 で { "task": Task } を返します。詳細ダイアログでは1項目ずつ送り（Q19）、Undo の逆操作では複数項目をまとめて送れます。

```json
{ "due": null }
```

| 項目 | 送れる値 | 意味 |
| --- | --- | --- |
| title | 文字列 | 空にはできない |
| notes | 文字列か null | null でメモを消す |
| due | "YYYY-MM-DD" か null | null で期限なし。Web 版の due: "" に当たる |
| status | "completed" か "needsAction" | 完了では Google が completedAt を付け、取消では BFF が completed を消す |

- リストの移動は T5 で行い、T4 には newListId を置きません
- 空のボディは 400 INVALID\_ARGUMENT です
- 別の端末や Web で同じタスクが変わっていても、初版は後から送ったほうで上書きします（D7）

### T5 POST /api/v1/lists/{listId}/tasks/{taskId}/move

```json
{ "destinationListId": "OTg3NjU0MzIx", "previousId": null }
```

200 で移動後の { "task": Task }（新しい listId と position）を返します。どの項目も省略できます。

- destinationListId: 別のリストへ移す。省くと同じリストの中での並べ替え
- previousId: このタスクの直後に置く。null か省略で先頭。リスト別の手動順の並べ替え（Q21）に使う
- parentId: 初版では受けません。Google の tasks.move は parent を省くと一番上の階層へ移すので、同じリストの中での並べ替えでは BFF が今の親を引き継いで呼びます
- Google の制限（完了して非表示のタスクは先頭にしか置けない、割り当てタスクは親になれないなど）に当たったら 400 MOVE\_NOT\_ALLOWED です
- Undo は、移動前の listId と直前のタスクのIDを履歴に残しておき、同じ T5 で戻します
- 公式リファレンス上は移動でタスクIDは変わりません。実際に変わらないことは、実装の最初に試して確かめます

### T6 DELETE /api/v1/lists/{listId}/tasks/{taskId}

ボディなしで、204 を返します。

- 端末は Snackbar の取り消しの猶予が過ぎてから呼びます（Q8）。猶予中に取り消したら何も送りません
- 既に消えているタスクも 204 を返します。アプリが終わって WorkManager で送り直しても安全です
- 削除したタスクを戻すAPIはありません。履歴の上でも、今までどおり削除は Undo できません

## エラーの形

エラーはどれも同じ形の JSON で返し、端末は code だけを見て共有モデルの AppError（sealed）に変えます。message はログ用で、画面の文言は code から端末の文字列リソースで作ります。

```json
{
  "error": {
    "code": "INVALID_ARGUMENT",
    "message": "title must not be blank",
    "field": "title",
    "retryable": false,
    "requestId": "01JFXK3Q8V2N7T"
  }
}
```

| code | HTTP | いつ | アプリの動き |
| --- | --- | --- | --- |
| UNAUTHENTICATED | 401 | accessToken の期限切れ・不正 | A2 で更新して1回だけやり直す |
| SESSION\_EXPIRED | 401 | refreshToken が無効 | サインイン画面へ |
| REAUTH\_REQUIRED | 401 | Google 側で許可が取り消された、Google の refresh\_token が失効した。A1 では、使える refresh\_token がない | サインイン画面へ（許可画面を出し直す） |
| AUTH\_CODE\_INVALID | 401 | A1 のコード交換に失敗 | もう一度サインインを試す |
| SCOPE\_MISSING | 403 | tasks の許可がない | 許可を求め直す |
| INVALID\_ARGUMENT | 400 | 項目の不足、長すぎる、形が違う（field に項目名） | 楽観的更新を戻し、入力のエラーを出す |
| MOVE\_NOT\_ALLOWED | 400 | Google の移動の制限に当たった | 戻して Snackbar |
| NOT\_FOUND | 404 | タスクやリストがない（別の端末で消えた） | 一覧を取り直す |
| CONFLICT | 412 | etag が合わない（初版は返さない。etag の照合を入れるときに使う、D7） | 一覧を取り直す |
| UPGRADE\_REQUIRED | 426 | アプリが古い（D11） | 更新を促す |
| RATE\_LIMITED | 429 | BFF か Google の回数制限。Retry-After ヘッダーを付ける | 待ってからやり直す |
| INTERNAL | 500 | BFF の不具合 | 戻して Snackbar |
| UPSTREAM\_ERROR | 502 | Google が失敗した、時間切れ | キャッシュのまま Snackbar（再試行つき） |
| UNAVAILABLE | 503 | BFF の停止中 | 同上 |

retryable は RATE\_LIMITED、UPSTREAM\_ERROR、UNAVAILABLE で true です。応答が届かない通信の失敗は、端末側で AppError.Network として扱います。

## Web版との違いと互換

/api/tasks は形も認証も今のまま残すので、Web 版と Chrome 拡張はこの契約の影響を受けません。モバイル版だけが /api/v1 を使います。

| 項目 | Web 版（/api/tasks） | モバイル版（/api/v1） |
| --- | --- | --- |
| 認証 | NextAuth の暗号化 Cookie | Bearer のアプリ用セッション |
| 一覧 | 9区分に分類済み、JST 固定 | リストと未整列のタスク、端末で分類 |
| 完了タスク | 今日（JST）完了した分だけ | completedMin 以降に完了した分 |
| 100件を超えるリスト | 100件で打ち切り | 全ページを取る |
| 追加の応答 | { success, taskId } | { task } |
| リスト移動 | PATCH の newListId（作成と削除、IDが変わる） | T5（tasks.move、IDはそのまま） |
| 並べ替え | なし | T5 の previousId |
| 期限を消す | due: "" | due: null |
| 削除 | ボディにID、{ success } | パスにID、204 |
| エラー | { error: "英語の文字列" } | { error: { code, message, field, retryable, requestId } } |

- Web 版のリスト移動を tasks.move に替えるのは Web 側の変更です（Q9）。newListId という形はそのままで、BFF の中身だけ替えられます
- Web 版の GET /api/tasks に tz（IANA 名、省略時は Asia/Tokyo）を足します（D9）
- 区分の境界（一週間＝3〜7日後、一ヶ月＝8〜30日後）は TypeScript（Web 用の分類）と Kotlin（TaskCategorizer）の2か所にあります。次の節の共通テストケースで両方を確かめます
- いずれ Web も /api/v1 に寄せるなら、/api/v1 が Cookie のセッションも受けるようにします（D10）
- Web 版の「静的出力（SSRなし）」への移行や Cloudflare 移行とは切り離して進められます

## API契約の定義方法

案Aに決めました（D13）。OpenAPI 3.1 のファイルを1つ置いて正とし、TypeScript の型はそこから生成し、Kotlin の DTO は手書きして、共通の JSON 例で両方を照合します。エンドポイントが9本と少なく、Kotlin の手書きは数十行で済むためです。

| 案 | 中身 | 得るもの | 引き受けるもの |
| --- | --- | --- | --- |
| A（採用） | OpenAPI を正にし、TypeScript の型を生成。Kotlin の DTO は手書きで、共通の JSON 例で照合 | BFF の実装方法が未決でも先に置ける。Kotlin は生成器の癖に縛られず、@Serializable と kotlinx-datetime をそのまま使える | Kotlin を書き忘れるとずれる。照合テストで拾う |
| B | OpenAPI から Kotlin のクライアントも生成（openapi-generator など） | 手書きがない | KMP 向けの出力、null と日付の型、Ktor の版に生成器の都合が出る。生成したコードの確認が要る |
| C | BFF のコード（例: Hono と Zod）から OpenAPI を出力し、それを正にする | BFF の入力チェックと契約が必ず一致する | 契約が BFF の実装を待つ。BFF のフレームワークが決まるまで動けない |
| D | Kotlin の @Serializable を正にする | Android 側から見て分かりやすい | BFF（TypeScript）に向けた型が作りにくく、Web と BFF の側で使いにくい |

案Aの置き方（モバイル版は同じリポジトリに置くので（P1）、リポジトリ直下の api/ に置きます）:

- api/openapi.yaml: この文書の内容を OpenAPI 3.1 に書き起こしたもの。**これが契約の正**（2026-12-18 に作成）
- api/fixtures/: snapshot、各操作、各エラーの要求と応答の JSON 例。BFF のテストは「応答が OpenAPI に合う」を、Kotlin の commonTest は「例を読んで書き戻すと同じになる」を確かめる
- api/fixtures/categorize/: 「今日の日付、タイムゾーン、タスク → 区分」の表。Web 用の分類（TypeScript）と TaskCategorizer（Kotlin）の両方で回す
- 変更の決まり: 項目の追加は互換あり、名前の変更・削除・意味の変更は /api/v2。PR で openapi.yaml の差分をレビューする
- CI: openapi.yaml の構文チェックを回す。道具は Redocly CLI（recommended のルール、設定は api/redocly.yaml）。CI への組み込みは実装準備の I7

ファイルの形と使い方は [api/README.md](../../api/README.md) にあります。

## 決定事項

D1〜D13はすべて2026-12-17に本人がチャットで決めました。この契約の本文はこの決定に合わせてあります。

| # | 決めたこと | 決定 |
| --- | --- | --- |
| D1 | モバイル用のパス | /api/v1 を新しく作る。/api/tasks は Web版と Chrome拡張のためにそのまま残す |
| D2 | アプリ用セッションの形と寿命 | 短命の不透明な accessToken（15分）と、使うたびに新しくなる refreshToken（90日） |
| D3 | サインアウトの範囲 | BFF のセッションだけ消す。Google の許可の取り消しは設定画面に別の操作として置く |
| D4 | 100件を超えるリスト | BFF が全ページを追ってまとめて返す。上限は1リスト1,000件で、超えたら truncated を true にする |
| D5 | リスト別で今日より前の完了 | 直近7日分を出す。端末が completedMin で渡すので、後で変えても BFF は変わらない |
| D6 | 一部のリストの取得が失敗したとき | 全体を 502 UPSTREAM\_ERROR にする。アプリはキャッシュを出したまま再試行する |
| D7 | 同じタスクの同時編集 | 後から送ったほうで上書きする。etag は応答に載せておく |
| D8 | 追加の二重作成 | 初版は防がない。オフライン中の後送りを入れるときに Idempotency-Key を足す |
| D9 | Web版の分類のタイムゾーン | GET /api/tasks に tz（IANA 名、省略時は Asia/Tokyo）を足す。モバイルは BFF にタイムゾーンを送らず、端末のタイムゾーンで並べ分ける（本人確認済み） |
| D10 | /api/v1 で Cookie も受けるか | 初版は Bearer だけ。Web版を /api/v1 に移すときに Cookie も受ける |
| D11 | 古いアプリを止める仕組み | X-App-Version と 426 UPGRADE\_REQUIRED を初版から入れる |
| D12 | 割り当てタスク | 返さない（Web版と同じ） |
| D13 | API契約の定義方法 | OpenAPI 3.1 を正にする。TypeScript の型は生成し、Kotlin の DTO は手書きして共通の JSON 例で照合する |

### セッションの決定（N2〜N4 と、鍵を消す時期）

BFF のログインの土台を作る前に、2026-12-23 に本人がチャットで決めました。番号は、1月3日までの作業順の案で付けたものです。最後の行は、Google サインイン（B2）を作る前に決めました。

| # | 決めたこと | 決定 | 理由 |
| --- | --- | --- | --- |
| N2 | 同じアカウントで複数の端末にサインインできるか | できる。サインアウトはその端末だけ | 2台持ちや買い替えのときに困らない |
| N3 | 使い終わった refreshToken がもう一度届いたら | 60秒以内なら通す。過ぎていたら、その端末のセッションだけ切る | 通信が切れただけならサインインし直さずに済む。60秒を過ぎたものは、盗まれた可能性があるとみて止める |
| N4 | Google の refresh\_token の守り方 | 暗号化して D1 に置き、鍵は Workers の秘密の値に置く | D1 の中身だけが漏れても、Google のタスクは読まれない |
| — | 最後の端末でサインアウトしたら、保存した Google の refresh\_token をどうするか | すぐ消す。Google アカウント側の許可は取り消さない | サインアウトした人の鍵がサーバーに残らない。次のサインインでは許可画面がもう一度出る |

D1 の表と実装は [bff/README.md](../../bff/README.md) にあります。

[全体設計](design.md) の未決事項「API契約の定義方法」と「100件を超えるタスク」も、この決定に合わせて決定に直しました。

## 出典

- 今のWeb版のコード: argama147/daily-todo-management のコミット 6d4876c（src/app/api/tasks/route.ts、src/app/api/tasks/lists/route.ts、src/lib/tasks.ts、auth.ts、src/proxy.ts、API\_NOTES.md、SPEC.md）。読んだだけで、リポジトリには書き込んでいません。
- [Google Tasks API の Task リソース](https://developers.google.com/tasks/reference/rest/v1/tasks)（項目、文字数の上限、due は日付だけ）
- [tasks.list](https://developers.google.com/workspace/tasks/reference/rest/v1/tasks/list)（maxResults は最大100、pageToken、completedMin、showHidden、showAssigned）
- [tasks.move](https://developers.google.com/workspace/tasks/reference/rest/v1/tasks/move)（parent を省くと最上位へ、previous、destinationTasklist、非表示の完了タスクの制限）
- Google のサインイン（2026-12-23 に確認）: [AuthorizationRequest.Builder](https://developers.google.com/android/reference/com/google/android/gms/auth/api/identity/AuthorizationRequest.Builder)（refresh\_token は最初のコードで返り、その後は許可し直しが要る。`forceCodeForRefreshToken` は非推奨で、代わりが `Prompt.CONSENT`）、[Web サーバー向けの OAuth 2.0](https://developers.google.com/identity/protocols/oauth2/web-server)（交換と更新、invalid\_grant）、[OpenID Connect](https://developers.google.com/identity/openid-connect/openid-connect)（id\_token の確かめ方）、[refresh\_token が使えなくなる理由](https://developers.google.com/identity/protocols/oauth2)（6か月使わない、公開状態が「テスト」なら7日など）
- [今日のタスク モバイル版 全体設計（モジュール構成案）](design.md)
- [今日のタスク Web版とモバイル版の仕様差分](spec.md)（Q1〜Q23の決定）
