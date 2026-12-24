# 今日のタスク モバイル版 実装準備フェーズの工程

> Claude Doc「今日のタスク モバイル版 実装準備フェーズの工程」から 2026-12-18 に移した版です。これからはこのファイルを正にして、変更は Pull Request で行います。

実装準備は、作業を9つ（I0〜I8）に分け、ラベルを足すI0のほかは、1つの作業を1つの仕様Issueと1つのDraft PRで進めます。土台は mobile/docs/ の4文書（spec・design・api-contract・process）です。このフェーズでは空の骨組み・契約の初版・CIをそろえて「実装を始められる状態」にします。ただし、ドメインを待たずに進められる BFF と共通ビルドの中身は、2026-12-22 の決定で先に始めました。

## 作業の流れ

BFF の側（I1・I6・I7）、テンプレートの一本化（I8）、共通ビルドの骨組みと CI（I2-shared・I5-shared）、並べ分け（M2）、BFF との通信（M3）、一覧の保存と更新（M4）、残っていた計算（M5）、設定と操作履歴の保存（M6）、BFF の中身（B1〜B5）は終わりました。ドメインとパッケージ名が 2026-12-24 までに決まり、Android アプリの骨組み（I2-android）、書式と静的解析（I3）、テストの枠（I4）もできました。次は I5 です。BFF は、H1 の Web クライアントができたら本物の Google で確かめます。

```mermaid
flowchart LR
  I0["I0 ラベル<br/>済み"]
  I1["I1 API契約の初版<br/>済み"]
  I6["I6 BFFの骨組み<br/>済み"]
  I7["I7 BFF・契約のCI<br/>済み"]
  I8["I8 テンプレート一本化<br/>済み"]
  I2s["I2-shared（M1）<br/>共通ビルドの骨組み<br/>済み"]
  I5s["I5-shared<br/>共通ビルドのCI<br/>済み"]
  M2["M2 並べ分け<br/>済み"]
  M3["M3 BFFとの通信<br/>済み"]
  M4["M4 一覧の保存と更新<br/>済み"]
  M5["M5 期限順・フィルター・<br/>通知・取り消しの計算<br/>済み"]
  M6["M6 設定と操作履歴の保存<br/>済み"]
  B["B1〜B5<br/>BFFの中身<br/>済み"]
  dom["ドメインと<br/>パッケージ名（R2）<br/>決定"]
  I2a["I2-android<br/>アプリの骨組み<br/>済み"]
  I3["I3 ktlint・detekt<br/>済み"]
  I4["I4 テストの枠<br/>Roborazzi<br/>済み"]
  I5["I5 モバイルのCI<br/>Androidの分を足す"]
  H1w["H1 BFF用の<br/>Webクライアント"]
  chk["本物のGoogleで確認"]
  H["H1の残り・H2・H3"]
  done(["画面の実装へ"])
  I0 --> I1 & I2s
  I1 --> I6 --> I7
  I6 --> B --> chk
  H1w --> chk
  I2s --> I5s --> M2 --> M3 --> M4 --> M5 --> M6
  I2s --> I2a
  dom --> I2a
  I2a --> I3 & I4 --> I5 --> done
  I5s --> I5
  M6 & chk & H & I7 & I8 --> done
  classDef fin stroke:#16a34a,stroke-width:2px
  classDef claude stroke:#3b82f6,stroke-width:3px
  classDef you stroke:#d97706,stroke-width:3px
  classDef wait stroke:#888888,stroke-width:2px,stroke-dasharray:5 5
  class I0,I1,I6,I7,I8,I2s,I5s,M2,M3,M4,M5,M6,B,dom,I2a,I3,I4 fin
  class I5 claude
  class H1w,H you
  class chk wait
```

緑の枠は終わった作業と決まったこと、青い枠はClaudeが今進められる作業、オレンジの枠はアーガマさんがする準備、灰色の点線の枠は前の作業や準備を待つ作業です。矢印は「左が終わったら右を始める」を表します。

### 2026-12-22 に変えた順番

ドメインの登録を待つ間も進められるように、元の順番から3つ変えました（上の2つは 2026-12-22、CI は 2026-12-23 に決定）。

| 変えた点 | 元の順番 | 今の順番 | 理由 |
| --- | --- | --- | --- |
| I2 を2つに分ける | shared と android を1つの作業で作る | 共通ビルド（I2-shared）を先に作り、アプリの骨組み（I2-android）はドメインとパッケージ名が決まってから | 公開後に変えられない名前（applicationId）を使うのは Android アプリだけ |
| 中身の実装を先に始める | 実装準備をすべて終えてから実装フェーズに入る | BFF の中身（B1〜B5）と共通ビルドの中身（M1〜M4）を並行で進める | BFF の準備（I1・I6・I7）は終わっていて、ドメインにも左右されない |
| I5 のうち共通ビルドの分を先に作る | I3・I4 の後に、共通ビルドとアプリの CI をまとめて作る | 共通ビルドの CI（I5-shared）を M2 の前に作り、アプリの分は I5 で同じワークフローに足す | 元の順番だと、M2〜M4 の PR でテストが自動で動かない |

どれも1つの作業を1つの仕様Issueと1つのDraft PRで進めます。

| 番号 | 作業 | 作るもの | 完了条件 | ラベル |
| --- | --- | --- | --- | --- |
| B1 | セッションの土台 | D1 の表、Bearer の確認、A2（更新）、A3（サインアウト） | 15分・90日の期限と、refreshToken の入れ替わりがテストで通る | spec, bff |
| B2 | Google サインイン | A1。コードの交換、利用者の確認、Google のトークンの保管と更新 | 成功と3種類のエラーが契約の例と一致する | spec, bff |
| B3 | 一覧の取得 | T1（snapshot）、T2（lists） | 100件を超えるリスト、1,000件の打ち切り、一部失敗の502がテストで通る | spec, bff |
| B4 | 追加・変更 | T3、T4 | 契約の例と一致する | spec, bff |
| B5 | 移動・削除 | T5、T6 | 契約の例と一致する。サブタスクの親が並べ替えで外れない | spec, bff |
| M1 | 共通ビルドの骨組み | I2-shared と同じ | I2-shared と同じ | spec, mobile |
| M2 | 並べ分け | TaskCategorizer、リスト別の手動順、件数 | 区分の共通テストケースが通る | spec, mobile |
| M3 | BFF との通信 | DTO、BffApi、エラーの変換 | 共通の JSON 例を読んで書き戻すと同じになる | spec, mobile |
| M4 | Repository（TaskRepository） | 楽観的更新と戻し、削除の保留、キャッシュの先出し | Turbine のテストで動きが通る | spec, mobile |
| M5-1 | 期限順・フィルターセット・通知の計算 | リストごとの期限順、フィルターセットの型と適用、区分ごとの通知の中身 | 決まりがテストで通る | spec, mobile |
| M5-2 | 操作履歴と取り消しの計算 | 履歴の型（最新20件）、取り消せるかと逆操作の計算 | 決まりがテストで通る | spec, mobile |
| M6 | 設定と操作履歴の Repository | 設定の保存、操作を履歴に残すこと、履歴からの取り消し | テストで動きが通る | spec, mobile |

M5 は、design.md で `:model` に置くと決めたのに M1〜M4 に入っていなかった計算です。2026-12-23 に足しました。M6 は、M5 で型がそろった設定と操作履歴を、端末に保存する作業です。

## 作業一覧

I0〜I8 はまだ機能を作らず、ビルドとテストが空のまま通るところまでを完了とします。

| 番号 | 作業 | 作るもの | 始められる条件 | 完了条件 | ラベル |
| --- | --- | --- | --- | --- | --- |
| I0 | ラベルを足す（P5） | GitHub のラベル mobile と bff。ファイルは変えないので Issue・PR なし | 本人のよい | 2つのラベルがある | — |
| I1 | API契約の初版（D13） | `api/openapi.yaml`（OpenAPI 3.1。A1〜A3、T1〜T6、エラーの形、X-App-Version と 426）、`api/fixtures/`（要求と応答の JSON 例）、`api/fixtures/categorize/`（日付・タイムゾーン・タスク→区分の表）。api-contract.md に「openapi.yaml が正」と書く | I0 | 構文チェックが通る。api-contract.md の全エンドポイントとエラーコードに例がある。区分の表に日付の境とタイムゾーンをまたぐ例がある | spec, mobile, bff |
| I2-shared（M1） | Gradle の骨組みのうち共通ビルド | `mobile/gradle/libs.versions.toml`、`mobile/build-logic/`（convention plugin `todo.kmp.library`）、Gradle Wrapper、shared ビルド（model・network・data） | I0 | `mobile/shared` で `./gradlew build` が通る。依存の向きが design.md の図どおり | spec, mobile |
| I2-android | Gradle の骨組みのうち Android アプリ | convention plugin の残り4つ、android ビルド（11モジュール）。app は Hilt とライト・ダークのテーマだけの空画面 | I2-shared、R2 の答え（ドメインとパッケージ名） | `mobile/android` で `./gradlew build` が通る。デバッグ版が起動して空画面が出る。Google Maven の版を確かめて catalog に書いた。依存の向きが design.md の図どおり | spec, mobile |
| I3 | ktlint と detekt（P8） | build-logic への組み込みと設定ファイル。ベースラインは作らない | I2-android | 両ビルドで ktlint と detekt が通る | spec, mobile |
| I4 | テストの枠（P9） | shared の commonTest（kotlin.test、Turbine、Ktor MockEngine）の見本1本、android の JUnit 5 と core:testing、Roborazzi の枠（designsystem の見本1枚）、commonTest から `api/fixtures/` を読む仕組み | I1、I2-android | jvmTest、testDebugUnitTest、Roborazzi の照合が通る | spec, mobile |
| I5-shared | モバイルの CI のうち共通ビルド | `.github/workflows/mobile.yml`。共通ビルドと api/ の変更で `mobile/shared` の `./gradlew build` を動かし、「モバイル CI 結果」にまとめる | I2-shared | PR で緑になる。わざと落とした変更で赤になる。関係のない変更では中身を飛ばす | spec, mobile |
| I5 | モバイルの CI の残り（P7） | `mobile.yml` に足す。android のビルド・テスト・Lint、ktlint、detekt、Roborazzi の照合を回し、差分画像を PR に出す。「モバイル CI 結果」の名前は変えない | I3、I4、I5-shared | PR で緑になる。わざと落とした変更で赤になる。Web版だけの変更では中身を飛ばす | spec, mobile |
| I6 | BFF の骨組み（P11） | `bff/`（TypeScript、Cloudflare Workers）。wrangler の設定、openapi.yaml から生成した型、テストの仕組み、fixtures との照合テストの枠。/api/v1 の各ルートは未実装の印（501）を返すだけ | I1、R3・R4 の答え | 型チェックとテストが通る。ローカルで起動できる。デプロイはしない | spec, bff |
| I7 | BFF と契約の CI | `.github/workflows/` に BFF 用を1つ。bff/\*\* と api/\*\* の変更で、型チェック、テスト、openapi.yaml の構文チェック、生成した型が最新かの確認 | I6、#162 のマージ、R5 の答え | PR で緑になる。わざと落とした変更で赤になる | spec, bff |
| I8 | Issue テンプレートの一本化（P4） | 仕様Issueのテンプレートを spec.yml だけにし、git.md とスキルの書き方をそろえる。Web版にも影響 | #162 のマージ | テンプレートが spec.yml だけ。git.md とスキルが spec.yml を指す | spec |

I5・I7・I8 は共有の `.github/` と `.claude/rules/` を触るので、#162 のマージまで待ちます。その間に I1〜I4 と I6 を進めます。#162 は 2026-12-18 にマージされたので、この条件はもう満たしています。

## アーガマさんがする準備

外部サービスの設定は本人のアカウントでしかできないので、3つを実装準備の終わりまでにお願いします。秘密の値（クライアントシークレットなど）はリポジトリにもチャットにも書かず、本人が wrangler の secret に入れます。

| 番号 | どこで | すること | いつまでに | 必要な前提 |
| --- | --- | --- | --- | --- |
| H1 | Google Cloud | OAuth 同意画面（テスト中のまま、テストユーザーに自分を追加）、Tasks API の有効化、BFF 用の Web クライアント、Android クライアント（パッケージ名と、開発に使う端末のデバッグ鍵の SHA-1） | 実装フェーズの認証（A1、feature/signin）を始める前 | R2（パッケージ名）と R6（プロジェクト）の答え、I2-android のデバッグ版。BFF 用の Web クライアントだけはどちらも要らず、B5 が終わるころに作る |
| H2 | Cloudflare | アカウント、Workers の有効化、データベースの作成（R4 の答えによる）、手元の wrangler へのログイン | 実装フェーズで BFF を初めてデプロイする前 | R4 の答え |
| H3 | GitHub | main のブランチ保護で、モバイルと BFF の CI を必須チェックにする（「モバイル CI 結果」と「BFF CI 結果」の2つのジョブ） | I5-shared・I7 のマージ後。I5 で中身が増えても設定し直さなくてよい | I5-shared・I7 |

Google Play Console の登録と署名鍵は、テスト〜リリースのフェーズで扱います（P10）。

## フェーズの完了条件

次の4つがそろい、アーガマさんがよいと言ったら実装フェーズに進みます。

- [ ] I1〜I8 の Draft PR がすべてマージされ、main で CI が緑
- [ ] I0 のラベルがあり、実装フェーズの仕様Issueを spec.yml と mobile・bff のラベルで作れる
- [ ] H3 の必須チェックが設定されている（H1・H2 は実装フェーズで使う直前まででよい）
- [ ] 実装フェーズで最初に作る仕様Issueの候補（画面1つ、または API 1〜2本の大きさ）が並んでいる

このフェーズで扱わないもの: 機能の実装、署名とストア、Web版の web/ への移動と Cloudflare への移行。端末のキャッシュの保存方式は、2026-12-23 に DataStore（一覧を JSON で丸ごと）に決まりました（N6）。

## 決めること

6つあり、上から1問ずつ聞きます。R1 で工程の形が決まり、R2〜R6 はそれぞれ始めたい作業の前に決まっていれば足ります。

| 番号 | 決めること | 案 | 推奨 | 推奨の理由 | 効く作業 | 状態 |
| --- | --- | --- | --- | --- | --- | --- |
| R1 | 作業の分け方・順番・完了条件 | この文書のとおり（I0〜I8、H1〜H3） / 分け方を変える | この文書のとおり | 1つの仕様Issueを1つの Draft PR で済む大きさにそろえてあり、#162 を待つ作業とそれ以外を分けてある | すべて | 決定（2026-12-17、このとおり） |
| R2 | アプリのパッケージ名（applicationId） | `io.github.argama147.todo` / `io.github.argama147.dailytodo` / 持っているドメインを使う | `io.github.argama147.todo` | 推奨を出した時点の shared の group（今は `com.argama147.todo.shared`）とそろう。Google Play で公開した後は変えられず、OAuth の Android クライアントにも登録する | I2、H1 | 決定（2026-12-24、`com.argama147.todaytodo`。自分のドメイン argama147.com から作った名前） |
| R3 | BFF のフレームワーク | Hono / 素の Workers（fetch ハンドラー） / itty-router | Hono | 認証や CORS のミドルウェアがそろい、Workers のテストでも使いやすい。契約は openapi.yaml が正（D13）なので、Hono の OpenAPI 生成機能は使わない | I6 | 決定（2026-12-17、Hono） |
| R4 | Google の refresh\_token とアプリ用セッションの保管先（設定の同期も同じ場所） | D1（SQL） / KV / Durable Objects | D1 | refreshToken は使うたびに替わる（D2）ので、古いものをすぐ無効にしたい。KV は他の拠点に反映されるまで60秒以上かかることがあり、ずれの間に古い refreshToken が通るおそれがある（[How KV works](https://developers.cloudflare.com/kv/concepts/how-kv-works/)）。設定の同期（Q5）も表にしやすい | I6、H2 | 決定（2026-12-17、D1） |
| R5 | BFF と契約の CI を作るか（P7 は「CI はモバイルだけ」） | 作る（I7） / 作らずローカルで確かめる | 作る | BFF はモバイル版のために作るので、P7 が外した Web版の lint・build とは別物。契約と BFF のずれを PR のたびに見つけられる。デプロイは入れない | I7、H3 | 決定（2026-12-18、作る。デプロイは入れない） |
| R6 | Google Cloud のプロジェクト | Web版と同じプロジェクトに BFF 用の Web クライアントと Android クライアントを足す / 新しいプロジェクトを作る | Web版と同じプロジェクト、クライアントは新しく足す | 同意画面とテストユーザーを1つにまとめられ、Web版を Cloudflare へ移すときもそのまま使える。Web版の NextAuth のクライアントには触らない | H1 | 決定（2026-12-18、Web版と同じプロジェクト、クライアントは新しく足す） |

答えが来たら「状態」を決定に書き換え、日付を残します。

R2 は、自分のドメイン argama147.com（2026-12-23 に登録）から作る名前に決まりました。名前は3つあり、公開後に変えられないのは applicationId だけです。

| 名前 | 値 | 使う場所 | 後から変えられるか |
| --- | --- | --- | --- |
| applicationId | `com.argama147.todaytodo` | Google Play、端末、OAuth の Android クライアント（H1） | Google Play で公開した後は変えられない |
| Android アプリのパッケージ | `com.argama147.todaytodo` と、その下の `core.…`・`feature.…` | `mobile/android` のコード | 変えられる |
| 共通ビルドの group とパッケージ | `com.argama147.todo.shared` | `mobile/shared` のコード | 変えられる。利用者には見えない |

## 着手時に Claude が確かめて決めること

版や小さな道具は、その作業を始める日に公開元で最新の安定版を確かめて決め、Draft PR の本文に書きます。レビューで変えたければそこで直します。

| 作業 | 決めるもの | 今の案 |
| --- | --- | --- |
| I2-shared | Gradle、AGP、Kotlin、JDK と共通ビルドのライブラリの版 | 決めた（2026-12-23）。design.md の「version catalog」 |
| I2-android | KSP、Hilt、Compose BOM などの版 | 決めた（2026-12-24）。design.md の「version catalog」 |
| I3 | ktlint の入れ方、detekt の版 | 決めた（2026-12-24）。build-logic の `todo.kotlin.lint` で全モジュールに当てる。版は design.md の「version catalog」 |
| I4 | Roborazzi の実行方法、画像の置き場所 | 決めた（2026-12-24）。JVM 上（Robolectric）で動かし、基準画像は各モジュールの `src/test/screenshots/` に入れる。版は design.md の「version catalog」 |
| I1 | OpenAPI の構文チェックの道具 | Redocly CLI か Spectral |
| I6 | TypeScript の型生成、テストの道具、Node の版 | openapi-typescript、Vitest と Workers 用の実行環境 |
| I5-shared・I7 | GitHub Actions の部品 | 決めた。公式の setup-java（Gradle のキャッシュも任せる）、Gradle の wrapper-validation、setup-node。版は各ワークフローに書いた |
