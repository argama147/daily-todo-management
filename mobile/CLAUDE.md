# モバイル版（mobile/）の作業ルール

`mobile/` の下で作業するときは、このファイルに従う。リポジトリ直下の CLAUDE.md と AGENTS.md にある Next.js・React・Tailwind の注意は Web版向けで、モバイル版には当てはめない。共有のルール（`.claude/rules/git.md`、`.claude/rules/pr-templates.md`）はモバイル版でも守る。

## まず読む文書

決まった内容は `mobile/docs/` が正。Claude Doc は経緯の記録で、もう更新しない。

| 文書 | 中身 |
| --- | --- |
| [docs/handover.md](docs/handover.md) | **続きを始めるときに最初に読む。** 今の状態、残りの作業と順番、未決の点、はまりやすい点 |
| [docs/spec.md](docs/spec.md) | Web版との仕様差分。Q1〜Q23 の決定 |
| [docs/design.md](docs/design.md) | 全体設計。KMP の shared ビルドと Android の android ビルド、モジュール構成 |
| [docs/api-contract.md](docs/api-contract.md) | BFF の API 契約（/api/v1）。D1〜D13 の決定 |
| [docs/process.md](docs/process.md) | 作業工程（7フェーズ、画面を作る順番、Issue・ブランチ・PR の運用、CI、テスト方針）。P1〜P13 の決定 |
| [../api/README.md](../api/README.md) | API 契約の正（`api/openapi.yaml`）と、要求・応答の JSON 例、区分の共通テストケース |
| [docs/implementation-prep.md](docs/implementation-prep.md) | 実装準備フェーズの工程（作業 I0〜I8、先に始める B1〜B5・M1〜M6、本人の準備 H1〜H3、順番と完了条件）。R1〜R6 の決定 |
| [docs/tasks-screen.md](docs/tasks-screen.md) | 一覧画面の範囲、作業の分け方（T1〜T4）、画面の状態と表示の決まり。L1〜L7 の決定 |
| [docs/taskdetail-screen.md](docs/taskdetail-screen.md) | 詳細と追加の画面の範囲、作業の分け方（U1〜U4）、保存・追加・共有の決まり。S1〜S8 の決定 |
| [shared/README.md](shared/README.md) | 共通ビルドの中の作りとビルドの仕方 |
| [android/README.md](android/README.md) | Android アプリの中の作りとビルドの仕方 |

文書と食い違う実装をしない。仕様や契約を変える必要が出たら、PR の中で決めずに作業を止め、仕様Issueと文書に戻して本人に聞く。

## 決まっていること（要点）

| 分野 | 決定 |
| --- | --- |
| 置き場所 | 同じリポジトリの `mobile/`。BFF は `bff/`、契約は `api/`（P1） |
| 構成 | `mobile/shared`（KMP: model・network・data）と `mobile/android`（11モジュール）の2つの Gradle ビルド。依存は android → shared の一方向だけ |
| アプリの名前 | applicationId と android 側のパッケージは `com.argama147.todaytodo`（R2）。shared 側は `com.argama147.todo.shared` |
| 技術 | Kotlin、Compose（Material 3）、Hilt は Android 側だけ、Ktor、kotlinx-datetime、DataStore ＋ Tink、WorkManager。minSdk 28、スマホ縦のみ |
| BFF | 最初から Cloudflare に作り、モバイルが先に使う（P11）。モバイルは `/api/v1` だけを使う。Web版の `/api/tasks` は変えない（D1） |
| API 契約 | `api/openapi.yaml`（OpenAPI 3.1）が正。TypeScript の型は生成、Kotlin の DTO は手書きして `api/fixtures/` の共通 JSON 例で照合する（D13） |
| 認証 | 不透明な accessToken（15分）と、使うたびに替わる refreshToken（90日）。Google のトークンは端末に置かない（D2） |
| 日付とタイムゾーン | 期限は日付だけ。区分は端末のタイムゾーンで並べ分け、BFF にタイムゾーンは送らない（Q1、Q2、D9） |
| 書式と静的解析 | ktlint と detekt（P8）。決まりは `mobile/.editorconfig` と `mobile/config/detekt/detekt.yml` |
| テスト | shared は kotlin.test、Repository は Turbine と Ktor の MockEngine、ViewModel は JUnit 5 と `core:testing` のフェイク、画面は Roborazzi（P9）。書き方は [android/README.md](android/README.md#テスト) |

## Issue・ブランチ・PR

- 作業は「仕様Issue → 実装PR」の順。画面は、その前にモックを作る（[docs/process.md の「画面を作る順番」](docs/process.md#画面を作る順番)）。仕様Issueは本人がよいと言ってから作る。ラベルは spec と mobile、BFF の作業なら bff（P5）。
- ブランチ名は `feature/mobile-<内容>`、`fix/mobile-<内容>`、`docs/mobile-<内容>`。@claude から動いた場合は `claude/issue-<番号>-…` のまま。
- main に直接 push しない。
- Claude が作る PR はすべて Draft。テンプレートは `.github/PULL_REQUEST_TEMPLATE/impl.md`、本文に `Closes #<仕様Issue>`（仕様Issueは実装PRのマージで閉じる、P3）、Assignees に argama147。
- PR 本文の一番上に判定（🟢・🟡 確認中・🟡 要確認・🟡 スマホで試す・🔴 の5行から1行）と「判断してほしいこと」（最大3つ、Q・推奨・確認するもの）を書く。決まりは `docs/WORKFLOW.md` の 3-4。
- 画面が変わる PR にはスクリーンショットを付ける。
- PR 本文に対象が「モバイル版のみ」か、Web版にも影響するかを書く。共有のファイル（リポジトリ直下の CLAUDE.md、`.claude/rules/`、`.github/`）を変えるときは「Web版にも影響」と書く。
- Draft の間に CI、Copilot の指摘への答え、レビューの直し、本人への質問、画面や動きを変えた PR ならスマホで試すまでを済ませる（文書・CI だけの PR はスマホで試さない）。全部済んだら Claude Duet が Ready for review にして知らせる。Claude Code は Ready に切り替えない。マージは本人がする（P6 を 2027-01-02 に本人が変更。`docs/WORKFLOW.md` の 3-6）。マージの形はマージコミット。

## CI とテスト

- CI は `.github/workflows/mobile.yml`。PR と main への push で、関係するファイルが変わったときに `mobile/shared` と `mobile/android` の `./gradlew build` が動く。スクリーンショットが基準画像と違うと、差分画像が PR のコメントに出る。Web版の CI はこのルールの対象外（P7）。
- CI が落ちたら直す。テストを飛ばす、無効にする、閾値を下げるといった方法で通さない。
- 画面を作るか変える PR には、その画面のスクリーンショットテスト（ライトとダーク）を付ける。基準画像が変わったら、変わった画像を PR 本文に載せる。
- 並べ分けと Repository に新しい分岐を足したら、テストも足す。カバレッジの数値目標は置かない。
- 署名鍵とストアへのアップロードは扱わない。リリースは Google Play の内部テストから（P10）で、本人が行う。

## 書き方

- Kotlin のテストの関数名は英数字と `_` で書き、日本語の説明はコメントに書く。名前がクラスファイル名になるので、文字コードが UTF-8 でない環境（クラウドのコンテナなど）で日本語名はコンパイルに失敗する。
- push の前に `./gradlew ktlintFormat` で書式を直し、`./gradlew ktlintCheck detekt` を通す（`mobile/shared` と `mobile/android` のそれぞれで）。
- ktlint と detekt に合わないときは、コードのほうを直す。どうしても合わない1か所だけ `@Suppress` を理由のコメント付きで使い、ベースラインは作らない。規則そのものを変えるときは設定ファイルに理由を書き、PR 本文で伝える。
- 文書、Issue、PR 本文、コミットメッセージは日本語。コミットは `feat:`、`fix:`、`chore:`、`docs:` で始める。
- 文書は表と Mermaid の図を使って、見て分かる形にする。
- Mermaid の `classDef` には塗り色（`fill`）と文字色（`color`）を書かず、枠の色（`stroke`）と点線だけで見分ける。塗り色を付けると、画面によって文字が白くなって読めない（2026-12-23 に本人が確認）。
- 秘密の値（トークン、鍵、クライアントシークレット）をコードや文書に書かない。
