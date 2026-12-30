# 今日のタスク モバイル版 引き継ぎ

2026-12-30 から、企画・仕様・モックは claude.ai、実装・テスト・PR の確認は Claude Code、マージはアーガマさんが受け持ちます（開始日は 2026-12-28 にアーガマさんが決定。はじめの予定は 2027-01-10 で、ほかの文書の日付は #227 で直します）。この文書は、これまでの会話を見なくても続きを始められるように、今の状態、残りの作業、未決の点をまとめたものです。分担の正は [docs/WORKFLOW.md](../../docs/WORKFLOW.md) の 9. です。

2026-12-28 の main（`fdd9375`）を読んで書きました。途中で止まっている実装はありません。決まりの中身はここに写さず、元の文書へのリンクだけを置きます。

> **この文書の直し方:** 作業が1つ終わったら、その PR で「残りの作業」の状態を直します。未決の点が決まったら、答えは仕様や設計の文書に書き、ここからは行を消します。

## 最初にすること

```mermaid
flowchart TD
  q1["アーガマさん<br/>次の画面を決める（未決 1）"] --> mock["claude.ai<br/>モックを作り、1問ずつ聞く"]
  mock --> spec["claude.ai<br/>画面の文書と仕様Issue の案"]
  spec --> ok["アーガマさん<br/>内容を確定する"]
  ok --> impl["Claude Code<br/>実装、テスト、Draft PR"]
  q2["アーガマさん<br/>@claude に許すコマンドを決める（未決 2）"] --> impl
  impl --> merge["アーガマさん<br/>マージ"]
  merge -->|"次の画面へ"| mock
  classDef chat stroke:#7c3aed,stroke-width:3px
  classDef code stroke:#16a34a,stroke-width:3px
  classDef you stroke:#d97706,stroke-width:3px
  class mock,spec chat
  class impl code
  class q1,q2,ok,merge you
```

紫の枠は claude.ai、緑の枠は Claude Code、オレンジの枠はアーガマさんです。

| だれが | 先に読む文書 | 最初の作業 |
| --- | --- | --- |
| claude.ai | この文書 → [process.md の「画面を作る順番」](process.md#画面を作る順番) → [spec.md の「カードの詳細ダイアログ」](spec.md#カードの詳細ダイアログ決定) → [tasks-screen.md](tasks-screen.md)（見本になる画面の文書） | 詳細と追加のモックを作り、決めることを1問ずつ聞く（未決 1 の答えが「詳細と追加」のとき） |
| Claude Code | [mobile/CLAUDE.md](../CLAUDE.md) → この文書 → [android/README.md](../android/README.md) | 仕様Issue が確定するまでは、画面の実装を始めない。その間に、未決 2 の答えが来たら `claude.yml` を直す PR を作る。未決 3 は画面とは別の作業で、答えを待たずに画面へ進んでよい |
| アーガマさん | 下の「決めてほしいこと」と「アーガマさんの操作」 | 未決 1・2 に答える |

claude.ai からリポジトリに書き込めないときは、できた文章を Claude Code に渡し、文書の PR と仕様Issue にします。会話の中だけに残すと、次の人が読めません。

## 今の状態

```mermaid
flowchart LR
  subgraph app["mobile/android"]
    tasks["一覧画面"]
    rest["詳細・追加、設定、<br/>操作履歴、通知、サインイン"]
  end
  subgraph shared["mobile/shared"]
    logic["並べ分け、通信、<br/>一覧・設定・履歴の保存"]
  end
  sample["SampleBffApi<br/>架空のタスク"]
  bff["bff/<br/>/api/v1 の9本"]
  google["Google Tasks API"]
  tasks --> logic
  rest -.-> logic
  logic --> sample
  logic -.->|"サインインの作業でつなぐ"| bff
  bff -.->|"H1 の後に確かめる"| google
  classDef done stroke:#16a34a,stroke-width:3px
  classDef temp stroke:#3b82f6,stroke-width:3px
  classDef later stroke:#888888,stroke-width:2px,stroke-dasharray:5 5
  class tasks,logic,bff done
  class sample temp
  class rest,google later
```

緑の枠はできているもの、青い枠はサインインができるまでの仮のもの、灰色の点線の枠はまだのものです。

| 部分 | 状態 | PR | 説明 |
| --- | --- | --- | --- |
| API 契約 | 初版ができた | #166 | [api/README.md](../../api/README.md) |
| 共通ビルド（M1〜M6） | できた | #182・#190・#192・#196・#198・#200・#207 | [shared/README.md](../shared/README.md) |
| BFF（B1〜B5） | 9本の中身ができた。デプロイと、本物の Google での確認はまだ | #168・#185・#189・#194・#203・#209 | [bff/README.md](../../bff/README.md) |
| アプリの骨組みとテストの枠 | できた | #211・#214・#216 | [android/README.md](../android/README.md) |
| CI | モバイルも BFF も main で緑（2026-12-26 の `fdd9375`） | #179・#186・#218・#220 | [android/README.md の「CI」](../android/README.md#ci) |
| 一覧画面（T1〜T3） | できた。架空のタスクで動く。実機ではまだ確かめていない | #224・#225・#226 | [tasks-screen.md](tasks-screen.md) |
| ほかの画面と通知 | 空のモジュールだけ | — | 下の「残りの作業」 |

モバイル版の実装の PR と、開いている Issue はありません。開いている PR は、分担の文書を直す #227、Web版の #175、Dependabot の5本です。

## 残りの作業

画面は上から順に進めるのがおすすめです。どれも [process.md の「画面を作る順番」](process.md#画面を作る順番)に沿い、仕様Issue はモックと判断がそろってから作ります。

```mermaid
flowchart LR
  a["1 詳細と追加"] --> b["2 設定"] --> d["4 通知"]
  a --> c["3 操作履歴"]
  h1["H1 Google Cloud"] --> e["5 サインイン"]
  a --> e
  e --> f["6 本物の Google で確認"]
  lim["未決 4<br/>呼び出し回数の上限"] --> h2["H2 Cloudflare"] --> g["7 BFF の初デプロイ"]
  f --> g
  b & c & d & g --> t["8 テスト"] --> r["9 リリース"]
  pub["未決 5<br/>公開の時期"] --> r
  classDef work stroke:#3b82f6,stroke-width:3px
  classDef you stroke:#d97706,stroke-width:3px
  classDef later stroke:#888888,stroke-width:2px,stroke-dasharray:5 5
  class a,b,c,d,e work
  class h1,h2,lim,pub you
  class f,g,t,r later
```

青い枠は画面と通知の作業、オレンジの枠はアーガマさんの操作と判断、灰色の点線の枠はその後の作業です。

| 順 | 作業 | 作るもの | 先に要るもの | 状態 |
| --- | --- | --- | --- | --- |
| 1 | 詳細と追加（`:feature:taskdetail`） | カードをタップして開く詳細、項目ごとの保存、削除と5秒の取り消し、＋からの追加、ほかのアプリの「共有」からの追加 | 未決 1 | モックから |
| 2 | 設定（`:feature:settings`） | 区分の表示、フィルターセット、通知の時刻、ヘルプと規約 | 1 | まだ |
| 3 | 操作履歴（`:feature:history`） | 最新20件の一覧と取り消し | 1（追加や削除も履歴に並ぶため） | まだ |
| 4 | 通知（`:core:notification`） | 6つの通知チャンネル、毎日1回の通知、許可の求め方、タップで開くタブ | 2（時刻とフィルターセットを選べるように） | まだ |
| 5 | サインイン（`:feature:signin`、`:core:auth`） | Google の認可、トークンの保管、本物の `BffApi` への差し替え、サインアウトとアカウント欄 | H1 の手順1〜5 | まだ |
| 6 | 本物の Google で確認 | [bff/README.md の「まだしないこと」](../../bff/README.md#まだしないこと)にある確認 | 5 | まだ |
| 7 | BFF の初デプロイ | Cloudflare に置き、アプリのつなぎ先を替える | H2、未決 4 | まだ |
| 8・9 | テスト、リリース | 実機での確認、Google Play の内部テスト | 1〜7 | まだ |

H1 の操作が先に終わったら、5 を 2〜4 より前にしてもかまいません。

### 担当

| 作業 | claude.ai | Claude Code | アーガマさん |
| --- | --- | --- | --- |
| 1〜5 の画面と通知 | モック、判断のとりまとめ、画面の文書と仕様Issue の案 | 実装、テスト、スクリーンショット、Draft PR、PR の確認 | 判断、仕様の確定、マージ |
| 6 本物の Google で確認 | — | 確かめる手順を作り、違っていたら直す | 端末でログインして試す |
| 7 初デプロイ | — | 設定ファイルの PR、手順 | Cloudflare の操作、秘密の値、デプロイ |
| 8・9 テスト、リリース | 確認項目、ストアの文章の案 | 不具合の修正 | 実機での確認、署名鍵、Play Console、公開 |

### 作業ごとに気をつけること

| 作業 | 気をつけること |
| --- | --- |
| 1 詳細と追加 | 仮の `SampleBffApi` は、追加・削除・リストの取得がまだ動かない（呼ぶと失敗する）。最初にここを足す |
| 1 詳細と追加 | 画面が2つになるので、`MainActivity` を Navigation 3 の切り替えにする |
| 1 詳細と追加 | カードにタップを足すと、長押しの並べ替えとぶつかるおそれがある。`ListPageTest` で両方を確かめる |
| 1 詳細と追加 | 共有からの追加には、リストだけを取る TaskListRepository を新しく作る（[design.md の「一覧の保存と更新の決まり」](design.md#一覧の保存と更新の決まり)） |
| 2 設定 | 決まっていない点が4つある（下の「モックと一緒に決めること」） |
| 4 通知 | WorkManager は version catalog にまだない。使う作業で足す |
| 5 サインイン | アプリの版 0.1.0 が BFF の `MIN_APP_VERSION` 1.0.0 より古く、そのままつなぐと 426 で止まる。`MIN_APP_VERSION` を 0.1.0 に下げるのがおすすめ（まだ公開した版がなく、1.0.0 を公開する版に残せる） |
| 5 サインイン | サインインの直前に `clear`、直後に `switchUser` を呼び、どちらかが失敗したら一覧へ進まない（[design.md の「設定の保存の決まり」](design.md#設定の保存の決まり)）。つなぎ終えたら `SampleBffApi` を消す |
| 5 サインイン | Tink は version catalog にまだない。使う作業で足す |

## 決めてほしいこと

上から1問ずつ聞きます。1 と 2 は、次の作業を始める前に要ります。

| # | 決めること | 推奨 | 理由 | いつまでに |
| --- | --- | --- | --- | --- |
| 1 | 次に作る画面 | 詳細と追加 | 一覧のカードをタップした先がまだなく、これができると毎日の操作がひととおりそろう | モックを始める前 |
| 2 | GitHub 上の `@claude` に、Android アプリのビルドとテスト（`mobile/android` の Gradle）を許すか | 許す | 今許しているのは Web版、BFF、共通ビルドだけなので、画面を作ってもビルドとテストで確かめられない。手元の Claude Code だけで作るなら、要らない | 画面の実装を始める前 |
| 3 | 外の人の PR を閉じる `restrict-contributions.yml` が動かない件 | GitHub の設定で PR を作れる人を共同作業者だけにし、ワークフローから PR の処理を消す | GitHub が 2026-12-02 に、公開リポジトリの `pull_request_target` を初期設定で止めた。元に戻すと、今の条件では Dependabot の PR も閉じてしまう。外からの PR は今まで1件もない | 急ぎではない |
| 4 | BFF の一覧が、リスト23個くらいを超えると毎回失敗する見込みの件 | 自分のリストが20個より少なければ、このまま内部テストを始め、一般公開の前に決める | 上限と広げ方は [bff/README.md の「上限」](../../bff/README.md#上限2026-12-23-に公式の文書で確認)にある | H2 の前 |
| 5 | 一般公開の時期 | 内部テストが終わってから決める | 100人を超えて使ってもらうには Google の審査が要る。その前に [design.md の「未決事項」](design.md#未決事項と次のステップ)の2つを済ませる | リリースの前 |

### モックと一緒に決めること

| 画面 | 決めること | 今わかっていること |
| --- | --- | --- |
| 設定 | 通知のオン・オフの場所 | spec.md はアプリの設定画面にもスイッチを置く案、design.md は端末の通知設定だけで切り替える形で、食い違っている |
| 設定 | 「Google の許可を取り消す」の動き | 設定画面に置くと決まっている（D3）が、BFF に取り消しの API はない。Google アカウントの画面を開く形なら API は要らない |
| 設定 | ユーザー名の表示の切り替え（W22）と、QR での設定の受け取り（W26）を外すか | 外す案のまま決まっていない |
| 設定 | 設定を端末のバックアップに含めるか | 今は一覧も設定も含めない（`AndroidManifest.xml` に「設定の保存を作るときに見直す」とある） |
| 通知 | はじめからオンにする区分 | 期限切れと本日だけをオンにする案。通知の重要度は、チャンネルを作った後はアプリから変えられない |

### Web版と相談して決めること

Web版を Cloudflare に移す前に決めます。どちらもモバイル版の画面の作業は止めません。

| 決めること | 今わかっていること |
| --- | --- |
| `/api/v1` が Cookie のログインも受ける時期と形 | 初版は Bearer だけ。Web版を移すときに Cookie も受ける（D10） |
| Chrome拡張を BFF で受けるか、拡張のほうを直すか | 今は Web版の `/api/tasks` を使っている |

## アーガマさんの操作

| 番号 | 操作 | 状態（2026-12-28） | 手順 |
| --- | --- | --- | --- |
| H1 | Google Cloud に BFF 用と Android 用のクライアントを作る | 終わったかは未確認 | [implementation-prep.md の「H1 の手順」](implementation-prep.md#h1-の手順) |
| H2 | Cloudflare の Workers と D1 | まだ | [implementation-prep.md の「アーガマさんがする準備」](implementation-prep.md#アーガマさんがする準備) |
| H3 | main の必須チェックに「モバイル CI 結果」と「BFF CI 結果」を足す | まだ（ルールセットに必須チェックがないことを確認） | [implementation-prep.md の「H3 の手順」](implementation-prep.md#h3-の手順) |
| — | 外の人が PR を作れないようにする（未決 3 の答え） | 2026-12-29 に、GitHub の設定で止めると決定。設定はまだ（2026-12-30 に確認） | Settings → General → Features の Pull requests を「Collaborators only」にする（[docs/WORKFLOW.md](../../docs/WORKFLOW.md) の 1.） |
| — | 確認用に作ったブランチ `tmp/mobile-shared-ci-check` を消す | まだ残っている | GitHub のブランチ一覧から削除する。Claude の権限では消せない |

## はまりやすい点

| 場面 | 起きること | どうするか |
| --- | --- | --- |
| Issue や PR のコメントに `@claude` と書く | その場で Claude Code が動き出す。仕様Issue の本文に書くと、作った瞬間に動く | 仕様が確定してから書く |
| `@claude` に画面を頼む | `mobile/android` の Gradle は許可がない。1回の実行は30分まで | 未決 2 を先に決める。`@v1` に上げてから実装を頼んだ記録はまだないので、最初は小さい作業で試す |
| `@claude` に BFF を頼む | Node 22 で動く。BFF の CI は Node 26 | 最後は BFF CI の結果で確かめる |
| クラウドの Claude Code でビルドする | Google Maven（dl.google.com）につながらない環境では、アプリも共通ビルドもビルドできない | PR の CI で確かめる。PR の前に試すときは、ブランチだけで動く一時的なワークフローを足し、PR を出す前に消す |
| 基準画像を作り直す | 今の画像は GitHub Actions（Linux）で作った。ほかの OS で同じになるかは確かめていない | 差が出たら Linux で作り直す。CI の差分画像のコメントも見る |
| 画面のテストを書く | スクリーンショットは JUnit 4、ViewModel は JUnit 5。`@Test` を取り違えると動かない | [android/README.md の「テスト」](../android/README.md#テスト) |
| H3 を設定した後の古い PR | #172〜#175 には「モバイル CI 結果」がまだ付いていないので、マージできなくなる | main を取り込むと付く |
| Draft PR を出す | 同時に開けるのは、Web版と合わせて3本まで | 出す前に数える |
| Draft PR を出した後 | Copilot が自動でレビューする（2026-12-27 から） | 指摘を1件ずつ確かめ、直すか、直さない理由を PR に書く（[docs/WORKFLOW.md](../../docs/WORKFLOW.md) の 9.） |
| 本物の Google で試す | 同意画面が「テスト」の間は、7日でサインインし直しになる | 不具合ではない |
| モックの見た目を確かめる | 一覧画面のモックは claude.ai のページで、Claude Code からは開けないことがある | リポジトリの基準画像（`feature/tasks/src/test/screenshots/`）が、できあがりの見た目 |
