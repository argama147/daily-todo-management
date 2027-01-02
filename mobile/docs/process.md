# 今日のタスク モバイル版 作業工程の進め方

> Claude Doc「今日のタスク モバイル版 作業工程の進め方」から 2026-12-17 に移した版です。これからはこのファイルを正にして、変更は Pull Request で行います。

## 要点

モバイル版は、リポジトリに今ある「仕様Issue → 実装PR」の進め方をそのまま土台にし、足りない部分だけをこの文書で足します。

- **土台にするもの:** 仕様Issueと実装PRのテンプレート、ブランチ名の付け方、Issue・PRはオーナーだけが作れる制限。
- **足すもの:** フェーズと完了条件、Android と KMP のビルド・テストの CI、テスト方針、文書の置き場所、Draft PR の扱い、判断待ちの扱い、役割分担。
- **今の位置:** 7つのフェーズのうち5つ目の「実装」です。最初の[一覧画面](tasks-screen.md)は 2026-12-26 に終わりました。残りの作業と順番は [handover.md](handover.md) にあります。

P1〜P13 は本人が決めました（最後の「決定事項」の節）。

## リポジトリに今ある進め方

argama147/daily-todo-management の main（6d4876c、2026-07-22 の PR #158 マージ）を読んだだけで確かめました。進め方の決まりは `.claude/rules/git.md` とテンプレートにあり、Web版向けに書かれていますが、流れそのものはモバイル版にも使えます。

| 場所 | 中身 | モバイル版での扱い |
| --- | --- | --- |
| `.claude/rules/git.md` | 仕様Issue → 実装PR の順。実装PRに `Closes #xxx`、Assignees に argama147 | そのまま使う |
| `.github/ISSUE_TEMPLATE/` | spec.yml（\[仕様\]、ラベル spec）、仕様の追加-変更.md、bug\_report.md | spec.yml に一本化し（P4）、ラベル mobile と bff を足す（P5） |
| `.github/PULL_REQUEST_TEMPLATE/impl.md` | 関連仕様Issue・実装内容・変更ファイル・テスト手順・スクリーンショット・備考 | そのまま使う |
| `.claude/skills/create-spec-issue.md` | 内容を聞き取り、見せて同意を得てから仕様Issueを作る | そのまま使う |
| ブランチ名（直近のマージ 121 件） | feature/…、fix/…、docs/…、claude/issue-番号-日時 | 同じ形に mobile を入れる（後述） |
| コミット | fix: / feat: / refactor: の接頭辞が多い。日本語の要約 | 同じ形で書く |
| `.github/workflows/claude.yml` | Issue やコメントに @claude と書くと Claude Code が動く（argama147 だけ） | 使える |
| `.github/workflows/restrict-contributions.yml` | オーナー以外が作った Issue・PR を自動で閉じる | 影響なし |
| ビルド・テストの CI | なし（package.json は dev / build / start / lint だけ） | モバイル用だけ新しく足す（P7） |
| テストコード | なし。画面の確認は ui-verifier エージェント（Next.js 用） | 方針を新しく決める |
| CLAUDE.md / AGENTS.md | Next.js 向けの注意と、リポジトリ外の `../common/.claude/rules/` の取り込み（未読） | mobile/CLAUDE.md を足す（P2） |
| SPEC.md・DESIGN.md・API\_NOTES.md | Web版の仕様・設計・API の知見 | Web版のまま。API\_NOTES の Google Tasks の知見はモバイルでも読む |

既存の決まりには食い違いが2つあります。P3（マージで閉じる）と P4（spec.yml に一本化）で直し方が決まり、#162 と #177 でどちらも直しました。

- git.md は「仕様Issueを作成・クローズしてから実装に着手」と書き、impl.md は実装PRに `Closes #` を書く決まりです。Issue を閉じる時期が二通りに読めます。
- git.md とスキルは `spec.md` テンプレートを指していますが、実際にあるのは spec.yml と「仕様の追加-変更.md」の2つです。→ 実装準備 I8（#176）で spec.yml に一本化し、git.md・pr-templates.md・スキルを spec.yml にそろえました。

## フェーズと完了条件

```mermaid
flowchart LR
  p1["1. 仕様<br/>完了"] --> p2["2. 設計<br/>完了"] --> p3["3. API契約<br/>完了"] --> p4["4. 実装準備<br/>完了"] --> p5["5. 実装<br/>今ここ"] --> p6["6. テスト"] --> p7["7. リリース"]
  classDef done stroke:#4a8a46,stroke-width:2px
  classDef now stroke:#3b82f6,stroke-width:4px
  class p1,p2,p3,p4 done
  class p5 now
```

今は7つのうち5つ目、実装のフェーズです。

画面は仮のデータで先に作り、本物の BFF とは、H1・H2 の準備ができてからつなぎます。BFF の実装はモバイル版の実装と同じフェーズで並行して進めます。

## 画面を作る順番

画面は、仕様Issue の前にモックを作り、見ながら決めます（2026-12-17 に本人が希望し、[一覧画面](tasks-screen.md)から使っています）。

```mermaid
flowchart LR
  list["決めることを<br/>全部洗い出す"] --> mock["モックを作る"]
  mock --> ask["1問ずつ決める"]
  ask -->|"直す"| mock
  ask --> doc["画面の文書を書く"]
  doc --> issue["仕様Issue"]
  issue --> pr["Draft PR"]
```

| 段階 | すること | 見本（一覧画面） |
| --- | --- | --- |
| 洗い出す | spec.md と design.md で決まっている点と、まだの点を分ける。作業の途中で聞き足さなくて済むように、始める前に全部並べる | 判断5問（L1〜L5） |
| モック | Claude Design で、主な状態（ふつう、空、読み込み中、失敗、ライトとダーク）を並べる。選ぶ点は案を並べて見せる | [モック](https://claude.ai/artifact/WDcXbbwq7AS1nV56L3uHpR) |
| 1問ずつ決める | 1回に1問、推奨と理由とモックへのリンクを付けて聞き、答えを待ってから次へ進む | [決めたこと](tasks-screen.md#決めたこと) |
| 画面の文書 | 範囲、分け方、決めたこと、画面の状態、表示の決まりを `mobile/docs/<画面>-screen.md` に書く。最初の Draft PR に入れる | [tasks-screen.md](tasks-screen.md) |
| 仕様Issue と Draft PR | 1つを画面1つか、それより小さく切る。大きければ分ける | #221〜#223、#224〜#226 |

まだ動かないボタンは、画面に出しません。

## 文書の置き場所

決める途中の文書は Claude Doc に置き、決まったものはリポジトリに移して、そこから先はリポジトリ側を正にします（P2: 今すぐ移す）。Claude Doc はコメントと書き換えがしやすく、リポジトリは実装と同じ PR で更新できるからです。

| 文書 | 今（仕様〜API契約） | リポジトリに移した後 |
| --- | --- | --- |
| 仕様差分（Q1〜Q23） | Claude Doc | [mobile/docs/spec.md](spec.md) に写した |
| 全体設計（モジュール構成） | Claude Doc | [mobile/docs/design.md](design.md) に写した |
| BFF API契約 | Claude Doc | [mobile/docs/api-contract.md](api-contract.md) に写した。実装準備で api/openapi.yaml（OpenAPI 3.1、D13）を書き起こし、それを正にする |
| 作業工程の進め方（この文書） | Claude Doc | [mobile/docs/process.md](process.md) に写した |
| Claude Code 向けの規則 | なし | `mobile/CLAUDE.md`（Kotlin・Compose・Hilt・テストの規則） |
| Web版の文書（SPEC.md など） | リポジトリ直下 | 触らない |

移した後の Claude Doc は経緯の記録として残し、更新はリポジトリ側だけにします。`mobile/` という場所は P1（同じリポジトリ）で決まりました。

## Issue・ブランチ・Draft PR の運用

1つの仕様Issueを1つの Draft PR で済む大きさに切り、Claude が Draft PR を作って確認を済ませ、Ready for review にします。最終チェック・マージ・公開は本人がします。

1. **仕様Issue:** 既存の spec テンプレートで作り、ラベルに spec と mobile（BFF の作業なら bff）を付ける。大きさは画面1つ、または API 1〜2本が目安。Claude は内容を見せて本人がよいと言ってから作る（既存のスキルと同じ）。
2. **ブランチ:** `feature/mobile-<内容>`、`fix/mobile-<内容>`、`docs/mobile-<内容>`。@claude から動いた場合は今までどおり `claude/issue-<番号>-…`。
3. **Draft PR:** Claude が作る PR はすべて Draft。impl.md テンプレート、`Closes #<仕様Issue>`、Assignees に argama147。画面が変わるときはスクリーンショットを付ける。
4. **CI:** Draft のまま CI を通し、落ちたら Claude が直す。テストを飛ばしたり無効にしたりして通すことはしない。
5. **レビューとマージ:** Draft の間に、CI、Copilot の指摘への答え、レビューの直し、本人への質問、画面や動きを変えた PR ならスマホで試す（文書・CI だけの PR は試さない。[android/README.md](../android/README.md#pr-のブランチをスマホで試す)）までを済ませる。全部済んだら Claude Duet が Ready for review にして知らせ、本人が最終チェックしてマージする（P6、2027-01-02 に変更）。マージの形は今までどおりマージコミット。
6. **仕様が変わるとき:** 実装中に仕様の変更が要ると分かったら、PR で決めずに仕様Issueと仕様の文書に戻す。

Web版のメンテナンスはモバイル版と別に進めるので、mobile ラベルのない Issue はモバイル版の作業に含めません。BFF は最初から Cloudflare に作るので（P11）、その Issue には bff を付けて区別します。

## CI とテスト方針

リポジトリにはビルドやテストの CI がないので、モバイル版用の GitHub Actions を実装準備フェーズで新しく作り、マージの条件にします。

### CI

`.github/workflows/mobile.yml` に作りました（共通ビルドは 2026-12-23、アプリの分は 2026-12-24）。使い方は [android/README.md](../android/README.md#ci) にあります。

- **動く時:** PR と main への push。ワークフローは毎回動かし、関係する変更がないときは中身を飛ばす（必須チェックが待ちのまま止まらないようにするため）。
- **続けて push した時:** PR では前の実行を取り消し、新しいものだけ動かす。main では取り消さず、マージごとに最後まで動かす。BFF の CI も同じ。
- **shared（KMP）:** Android と jvm のビルド、共通コードの単体テスト。
- **android:** デバッグ版とリリース版のビルド、単体テスト、Android Lint。
- **書式と静的解析:** 両方のビルドで ktlint と detekt（P8）。
- **スクリーンショットテスト:** Roborazzi で基準画像と比べ、違ったら差分画像を PR のコメントに出す（P9）。
- **準備:** JDK と Gradle のキャッシュは公式の setup アクションを使う。
- **署名とストアへのアップロード:** CI には入れない。署名鍵は本人が持ち、リリースフェーズで決める。

Web版の lint と build の CI は、Web版のメンテナンスで別に扱います（P7）。

### テスト方針

| 対象 | 何を確かめるか | 道具（案） |
| --- | --- | --- |
| shared の並べ分け | 期限別・リスト別の区分、端末のタイムゾーン、日付の境。通知の区分も同じ関数なのでここで確かめる | kotlin.test |
| shared の Repository | 楽観的更新と戻し、削除の数秒保留、キャッシュの先出し | kotlin.test、Turbine、Ktor の MockEngine |
| android の ViewModel | UiState の移り変わり | JUnit5、Turbine |
| android の画面 | 主要画面の見た目と操作 | Roborazzi、Compose UI テスト |
| 通知 | 6つのチャンネルと、毎日の実行 | WorkManager のテスト用部品 |
| BFF | API契約どおりの応答とエラー | OpenAPI 3.1 と共通の JSON 例で照らし合わせる（D13） |
| 実機 | 通知、共有から追加、Google ログイン | PR の「テスト手順」を本人が確かめる |

カバレッジの数値目標は置きません。並べ分けと Repository はバグが表に出やすいので、新しい分岐にはテストを付ける決まりにします。

## 判断待ちの扱いと役割分担

決めることは文書の末尾に番号つきで推奨と一緒に並べ、本人の答えが来るまで、その答えで変わる作業は始めません。

### 判断待ちの扱い

- **聞き方:** 仕様は Q、API契約は D、この文書は P の番号で並べ、それぞれに推奨を付ける。Claude が値を勝手に決めて書くことはしない。
- **答えの反映:** 答えが来たら Claude が「決定」に書き換え、日付を残す。音声で答えた内容は聞き違いがありうるので、反映した後に本人が文書で確かめる。
- **待っている間:** 答えに左右されない作業だけを進める。左右される作業は手を付けない。
- **実装中に出た判断:** Draft PR の「備考」と Claude Duet のタスクで聞く。仕様が変わる判断なら仕様Issueに戻す。
- **次のフェーズへ:** 各フェーズの完了条件を満たし、本人がよいと言ったら次へ進む。

### 役割分担

| 誰が | すること |
| --- | --- |
| アーガマ | 決める（Q・D・P の答え）、Draft の間にスマホで試す、Ready の PR の最終チェックとマージ、Google Cloud と Google Play Console の設定、署名鍵の管理、公開 |
| Claude Duet（このチャンネル） | 文書の作成と更新、決めることのとりまとめ、仕様Issue の下書き、タスクでの進み具合の管理、リポジトリを読んでの確認、PR の確認。2026-12-30 からは claude.ai に移し（2026-12-28 本人が「12月30日から」と決定）、PR の確認は Claude Code に移す（[docs/WORKFLOW.md](../../docs/WORKFLOW.md) の 9.） |
| Claude Code（Issue・PR に @claude） | 実装とテスト、Draft PR の作成（2026-12-19 本人が決定）。依頼文は Duet が書いてチャットで見せ、本人の「貼って」のあと本人のアカウントで投稿する。本人の端末の Claude Code では進めない（2027-01-01 オーナーが決定）。2026-12-30 からは、Copilot の指摘を 1 件ずつ確かめ、直すか、直さない理由を PR に書く。同じ規則（mobile/CLAUDE.md）で動く |
| Copilot | Draft PR を出したときに自動で 1 回レビューする（深さは Lite、2026-12-28 本人が決定）。承認はマージの条件にしない |
| GitHub Actions | CI の実行、@claude の受付、オーナー以外の Issue を閉じる |

GitHub への書き込み連携は今付けました（P12）。ブランチと Draft PR は Claude が作ります。Ready for review への切り替えは、確認が全部済んだら Claude Duet がし、マージは本人がします（P6、2027-01-02 に変更）。

## 決定事項

P1〜P13は2026-12-17に本人がチャットで決めました。この文書の本文はこの決定に合わせてあります。

| 番号 | 決めたこと | 決定 |
| --- | --- | --- |
| P1 | モバイル版のコードを置くリポジトリ | 同じリポジトリの `mobile/` |
| P2 | 決まった文書をリポジトリに移す時期と場所 | 今すぐ移す。`mobile/docs/` と `mobile/CLAUDE.md` を Draft PR で作る |
| P3 | 仕様Issueを閉じる時期 | 実装PR のマージで閉じる（`Closes #`）。共有の git.md は Web版の Draft PR #162 が直している |
| P4 | 仕様Issueのテンプレート | spec.yml に一本化し、git.md とスキルの書き方をそろえる。#162 のマージ後に別の作業で行う |
| P5 | ラベル | mobile と bff を足す |
| P6 | Draft PR を Ready for review にする人 | ~~本人。Claude は CI が通ったら知らせるだけ。マージも本人~~ → 確認が全部済んだら Claude Duet。マージは本人（2027-01-02 本人が変更。「レディーになってるものだけを私が、確認して、最後マージする」） |
| P7 | CI の範囲 | モバイル用だけ。Web版の lint・build は Web版のメンテナンスで別に扱う |
| P8 | 書式と静的解析の道具 | ktlint と detekt |
| P9 | スクリーンショットテスト | 実装準備で Roborazzi の枠を作り、主要画面は実装フェーズで足す |
| P10 | 配布の方法 | Google Play の内部テストから始め、その後に公開 |
| P11 | BFF を作る場所と順番 | 最初から Cloudflare に作り、モバイル版が先に使う。Web版の Vercel からの移行は後 |
| P12 | Claude の GitHub 書き込み連携 | 今付ける。ブランチと Draft PR は Claude が作る |
| P13 | フェーズ分けと完了条件 | 7フェーズ（仕様→設計→API契約→実装準備→実装→テスト→リリース）と各完了条件のまま |
