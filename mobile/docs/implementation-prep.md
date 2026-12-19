# 今日のタスク モバイル版 実装準備フェーズの工程

> Claude Doc「今日のタスク モバイル版 実装準備フェーズの工程」から 2026-12-18 に移した版です。これからはこのファイルを正にして、変更は Pull Request で行います。

実装準備は、作業を9つ（I0〜I8）に分け、ラベルを足すI0のほかは、1つの作業を1つの仕様Issueと1つのDraft PRで進めます。土台は mobile/docs/ の4文書（spec・design・api-contract・process）です。このフェーズではまだ機能を作らず、空の骨組み・契約の初版・CIをそろえて「実装を始められる状態」にします。

## 作業の流れ

API契約（I1）とGradleの骨組み（I2）を並行して始め、CI（I5・I7）とテンプレートの一本化（I8）はWeb版のDraft PR #162のマージを待ってから作ります。

```mermaid
flowchart LR
  pr162["Web版 #162<br/>マージ"]
  I0["I0 ラベルを足す<br/>mobile・bff"]
  I1["I1 API契約の初版<br/>openapi.yaml・fixtures"]
  I2["I2 Gradleの骨組み<br/>2ビルド・14モジュール"]
  I3["I3 ktlint・detekt"]
  I4["I4 テストの枠<br/>Roborazzi"]
  I5["I5 モバイルのCI"]
  I6["I6 BFFの骨組み<br/>Cloudflare Workers"]
  I7["I7 BFF・契約のCI"]
  I8["I8 Issueテンプレートを<br/>spec.ymlに一本化"]
  H1["H1 Google Cloud<br/>OAuthクライアント"]
  H2["H2 Cloudflare<br/>アカウント・D1"]
  H3["H3 必須チェックの設定"]
  done(["実装フェーズへ"])
  I0 --> I1 & I2
  I2 --> I3 & I4
  I1 --> I4
  I1 --> I6
  I3 & I4 --> I5
  I6 --> I7
  pr162 --> I5 & I7 & I8
  I5 & I7 --> H3
  H1 & H2 & H3 & I8 --> done
  classDef claude fill:#dbe8fb,stroke:#3b6db3,color:#1b1b1b
  classDef you fill:#f9dca4,stroke:#b07a10,color:#1b1b1b
  classDef ext fill:#e6e6e6,stroke:#888888,color:#1b1b1b
  class I0,I1,I2,I3,I4,I5,I6,I7,I8 claude
  class H1,H2,H3 you
  class pr162 ext
```

青はClaudeがDraft PRまで作る作業、黄色はアーガマさんがする準備、灰色はWeb版の作業です。矢印は「左が終わったら右を始める」を表します。

## 作業一覧

どの作業もまだ機能を作らず、ビルドとテストが空のまま通るところまでを完了とします。番号は始める順番です。

| 番号 | 作業 | 作るもの | 始められる条件 | 完了条件 | ラベル |
| --- | --- | --- | --- | --- | --- |
| I0 | ラベルを足す（P5） | GitHub のラベル mobile と bff。ファイルは変えないので Issue・PR なし | 本人のよい | 2つのラベルがある | — |
| I1 | API契約の初版（D13） | `api/openapi.yaml`（OpenAPI 3.1。A1〜A3、T1〜T6、エラーの形、X-App-Version と 426）、`api/fixtures/`（要求と応答の JSON 例）、`api/fixtures/categorize/`（日付・タイムゾーン・タスク→区分の表）。api-contract.md に「openapi.yaml が正」と書く | I0 | 構文チェックが通る。api-contract.md の全エンドポイントとエラーコードに例がある。区分の表に日付の境とタイムゾーンをまたぐ例がある | spec, mobile, bff |
| I2 | Gradle の骨組み | `mobile/gradle/libs.versions.toml`、`mobile/build-logic/`（convention plugin 5つ）、Gradle Wrapper、shared ビルド（model・network・data）、android ビルド（11モジュール）。app は Hilt とライト・ダークのテーマだけの空画面 | I0（I1 と並行） | 両ビルドで `./gradlew build` が通る。デバッグ版が起動して空画面が出る。Google Maven の版を確かめて catalog に書いた。依存の向きが design.md の図どおり | spec, mobile |
| I3 | ktlint と detekt（P8） | build-logic への組み込みと設定ファイル。ベースラインは作らない | I2 | 両ビルドで ktlint と detekt が通る | spec, mobile |
| I4 | テストの枠（P9） | shared の commonTest（kotlin.test、Turbine、Ktor MockEngine）の見本1本、android の JUnit 5 と core:testing、Roborazzi の枠（designsystem の見本1枚）、commonTest から `api/fixtures/` を読む仕組み | I1、I2 | jvmTest、testDebugUnitTest、Roborazzi の照合が通る | spec, mobile |
| I5 | モバイルの CI（P7） | `.github/workflows/` にモバイル用を1つ。mobile/\*\* と api/\*\* の変更と main への push で、shared のテスト、android のビルド・テスト・Lint、ktlint、detekt、Roborazzi の照合を回し、差分画像を PR に出す | I3、I4、#162 のマージ | PR で緑になる。わざと落とした変更で赤になる。Web版だけの変更では動かない | spec, mobile |
| I6 | BFF の骨組み（P11） | `bff/`（TypeScript、Cloudflare Workers）。wrangler の設定、openapi.yaml から生成した型、テストの仕組み、fixtures との照合テストの枠。/api/v1 の各ルートは未実装の印（501）を返すだけ | I1、R3・R4 の答え | 型チェックとテストが通る。ローカルで起動できる。デプロイはしない | spec, bff |
| I7 | BFF と契約の CI | `.github/workflows/` に BFF 用を1つ。bff/\*\* と api/\*\* の変更で、型チェック、テスト、openapi.yaml の構文チェック、生成した型が最新かの確認 | I6、#162 のマージ、R5 の答え | PR で緑になる。わざと落とした変更で赤になる | spec, bff |
| I8 | Issue テンプレートの一本化（P4） | 仕様Issueのテンプレートを spec.yml だけにし、git.md とスキルの書き方をそろえる。Web版にも影響 | #162 のマージ | テンプレートが spec.yml だけ。git.md とスキルが spec.yml を指す | spec |

I5・I7・I8 は共有の `.github/` と `.claude/rules/` を触るので、#162 のマージまで待ちます。その間に I1〜I4 と I6 を進めます。#162 は 2026-12-18 にマージされたので、この条件はもう満たしています。

## アーガマさんがする準備

外部サービスの設定は本人のアカウントでしかできないので、3つを実装準備の終わりまでにお願いします。秘密の値（クライアントシークレットなど）はリポジトリにもチャットにも書かず、本人が wrangler の secret に入れます。

| 番号 | どこで | すること | いつまでに | 必要な前提 |
| --- | --- | --- | --- | --- |
| H1 | Google Cloud | OAuth 同意画面（テスト中のまま、テストユーザーに自分を追加）、Tasks API の有効化、BFF 用の Web クライアント、Android クライアント（パッケージ名と、開発に使う端末のデバッグ鍵の SHA-1） | 実装フェーズの認証（A1、feature/signin）を始める前 | R2（パッケージ名）と R6（プロジェクト）の答え、I2 のデバッグ版 |
| H2 | Cloudflare | アカウント、Workers の有効化、データベースの作成（R4 の答えによる）、手元の wrangler へのログイン | 実装フェーズで BFF を初めてデプロイする前 | R4 の答え |
| H3 | GitHub | main のブランチ保護で、I5 と I7 の CI を必須チェックにする（I7 は「BFF CI 結果」のジョブ） | I5・I7 のマージ後 | I5・I7 |

Google Play Console の登録と署名鍵は、テスト〜リリースのフェーズで扱います（P10）。

## フェーズの完了条件

次の4つがそろい、アーガマさんがよいと言ったら実装フェーズに進みます。

- [ ] I1〜I8 の Draft PR がすべてマージされ、main で CI が緑
- [ ] I0 のラベルがあり、実装フェーズの仕様Issueを spec.yml と mobile・bff のラベルで作れる
- [ ] H3 の必須チェックが設定されている（H1・H2 は実装フェーズで使う直前まででよい）
- [ ] 実装フェーズで最初に作る仕様Issueの候補（画面1つ、または API 1〜2本の大きさ）が並んでいる

このフェーズで扱わないもの: 機能の実装、署名とストア、Web版の web/ への移動と Cloudflare への移行、端末のキャッシュの保存方式（DataStore か Room か。実装フェーズで決める）。

## 決めること

6つあり、上から1問ずつ聞きます。R1 で工程の形が決まり、R2〜R6 はそれぞれ始めたい作業の前に決まっていれば足ります。

| 番号 | 決めること | 案 | 推奨 | 推奨の理由 | 効く作業 | 状態 |
| --- | --- | --- | --- | --- | --- | --- |
| R1 | 作業の分け方・順番・完了条件 | この文書のとおり（I0〜I8、H1〜H3） / 分け方を変える | この文書のとおり | 1つの仕様Issueを1つの Draft PR で済む大きさにそろえてあり、#162 を待つ作業とそれ以外を分けてある | すべて | 決定（2026-12-17、このとおり） |
| R2 | アプリのパッケージ名（applicationId） | `io.github.argama147.todo` / `io.github.argama147.dailytodo` / 持っているドメインを使う | `io.github.argama147.todo` | design.md の shared の group（`io.github.argama147.todo.shared`）とそろう。Google Play で公開した後は変えられず、OAuth の Android クライアントにも登録する | I2、H1 | 保留（2026-12-17、自分のドメインを使う。I2に入る前にドメインとパッケージ名を決める） |
| R3 | BFF のフレームワーク | Hono / 素の Workers（fetch ハンドラー） / itty-router | Hono | 認証や CORS のミドルウェアがそろい、Workers のテストでも使いやすい。契約は openapi.yaml が正（D13）なので、Hono の OpenAPI 生成機能は使わない | I6 | 決定（2026-12-17、Hono） |
| R4 | Google の refresh\_token とアプリ用セッションの保管先（設定の同期も同じ場所） | D1（SQL） / KV / Durable Objects | D1 | refreshToken は使うたびに替わる（D2）ので、古いものをすぐ無効にしたい。KV は他の拠点に反映されるまで60秒以上かかることがあり、ずれの間に古い refreshToken が通るおそれがある（[How KV works](https://developers.cloudflare.com/kv/concepts/how-kv-works/)）。設定の同期（Q5）も表にしやすい | I6、H2 | 決定（2026-12-17、D1） |
| R5 | BFF と契約の CI を作るか（P7 は「CI はモバイルだけ」） | 作る（I7） / 作らずローカルで確かめる | 作る | BFF はモバイル版のために作るので、P7 が外した Web版の lint・build とは別物。契約と BFF のずれを PR のたびに見つけられる。デプロイは入れない | I7、H3 | 決定（2026-12-18、作る。デプロイは入れない） |
| R6 | Google Cloud のプロジェクト | Web版と同じプロジェクトに BFF 用の Web クライアントと Android クライアントを足す / 新しいプロジェクトを作る | Web版と同じプロジェクト、クライアントは新しく足す | 同意画面とテストユーザーを1つにまとめられ、Web版を Cloudflare へ移すときもそのまま使える。Web版の NextAuth のクライアントには触らない | H1 | 決定（2026-12-18、Web版と同じプロジェクト、クライアントは新しく足す） |

答えが来たら「状態」を決定に書き換え、日付を残します。

R2 は自分のドメインから作る名前にするため保留中です。ドメインの選び方と費用は Claude Doc「今日のタスク モバイル版 自分のドメインを使うための手引き」にあり、I2 に入る前にドメインとパッケージ名を決めます。

## 着手時に Claude が確かめて決めること

版や小さな道具は、その作業を始める日に公開元で最新の安定版を確かめて決め、Draft PR の本文に書きます。レビューで変えたければそこで直します。

| 作業 | 決めるもの | 今の案 |
| --- | --- | --- |
| I2 | Gradle、AGP、Kotlin、KSP、Hilt、Compose BOM、JDK の版 | design.md の版（Kotlin 2.4.21 など、2026-12-11 確認）を出発点に、Google Maven の版を確定する。Kotlin 2.5 へは Hilt・KSP の対応を確かめてから |
| I3 | ktlint の入れ方、detekt の版 | Gradle プラグインで build-logic から全モジュールに当てる |
| I4 | Roborazzi の実行方法、画像の置き場所 | JVM 上（Robolectric）で動かし、基準画像はリポジトリに入れる |
| I1 | OpenAPI の構文チェックの道具 | Redocly CLI か Spectral |
| I6 | TypeScript の型生成、テストの道具、Node の版 | openapi-typescript、Vitest と Workers 用の実行環境 |
| I5・I7 | GitHub Actions の部品 | 公式の setup-java、Gradle の setup、setup-node。版は作る日に確かめる |
