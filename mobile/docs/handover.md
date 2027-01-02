# 今日のタスク モバイル版 引き継ぎ

2026-12-30 から、企画・仕様・モックは claude.ai、実装・テスト・PR の確認は Claude Code、マージはアーガマさんが受け持ちます（開始日は 2026-12-28 にアーガマさんが決定。はじめの予定は 2027-01-10）。この文書は、これまでの会話を見なくても続きを始められるように、今の状態、残りの作業、未決の点をまとめたものです。分担の正は [docs/WORKFLOW.md](../../docs/WORKFLOW.md) の 9. です。

2026-12-28 に書き、2026-12-31 に詳細と追加の仕様に合わせて直し、2027-01-01 に U1 のマージと U2 の実装に合わせて直しました。途中で止まっている実装はありません。決まりの中身はここに写さず、元の文書へのリンクだけを置きます。

> **この文書の直し方:** 作業が1つ終わったら、その PR で「残りの作業」の状態を直します。未決の点が決まったら、答えは仕様や設計の文書に書き、ここからは行を消します。

## 最初にすること

```mermaid
flowchart TD
  mock["claude.ai<br/>モックを作り、1問ずつ聞く"] --> spec["claude.ai<br/>画面の文書と仕様Issue"]
  spec --> ok["アーガマさん<br/>内容を確定する"]
  ok -->|"詳細と追加は、いまここ"| impl["Claude Code<br/>実装、テスト、Draft PR"]
  impl --> merge["アーガマさん<br/>マージ"]
  merge -->|"次の画面へ"| mock
  classDef chat stroke:#7c3aed,stroke-width:3px
  classDef code stroke:#16a34a,stroke-width:3px
  classDef you stroke:#d97706,stroke-width:3px
  class mock,spec chat
  class impl code
  class ok,merge you
```

紫の枠は claude.ai、緑の枠は Claude Code、オレンジの枠はアーガマさんです。

| だれが | 先に読む文書 | 最初の作業 |
| --- | --- | --- |
| claude.ai | この文書 → [process.md の「画面を作る順番」](process.md#画面を作る順番) → [spec.md の「カードの詳細ダイアログ」](spec.md#カードの詳細ダイアログ決定) → [tasks-screen.md](tasks-screen.md)（見本になる画面の文書） | 次の画面（設定）のモックを作り、決めることを1問ずつ聞く。詳細と追加の実装は待たなくてよい |
| Claude Code | [mobile/CLAUDE.md](../CLAUDE.md) → この文書 → [android/README.md](../android/README.md) | [taskdetail-screen.md](taskdetail-screen.md) の U3（#237）の PR を確かめ、マージされたら U4（#238）に進む。T4（#234）、U1（#235）、U2（#236）は済み。ほかの未決の答えは待たなくてよい |
| アーガマさん | 下の「決めてほしいこと」と「アーガマさんの操作」 | 仕様Issue の内容を確かめ、Claude Code に頼む（下の「実装の頼み方」） |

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
  bff -.->|"一覧の読み方だけ確認済み"| google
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
| BFF（B1〜B5） | 9本の中身ができた。本物の Google では、一覧の読み方だけ手元で確かめた（2027-01-01）。サインインと書き込みの確認、デプロイはまだ | #168・#185・#189・#194・#203・#209 | [bff/README.md](../../bff/README.md) |
| アプリの骨組みとテストの枠 | できた | #211・#214・#216 | [android/README.md](../android/README.md) |
| CI | モバイルも BFF も main で緑（2026-12-26 の `fdd9375`） | #179・#186・#218・#220 | [android/README.md の「CI」](../android/README.md#ci) |
| 一覧画面（T1〜T3） | できた。架空のタスクで動く。実機ではまだ確かめていない。T4（完了の通知）は #242 でマージ | #224・#225・#226・#242 | [tasks-screen.md](tasks-screen.md) |
| 詳細と追加（U1〜U4） | 仕様が決まった。U1（詳細を開いて直す）は #243 でマージ。U2（リストの移動と削除）は #245 でマージ。U3（追加）は実装して PR のマージ待ち。U4 はまだ。U1 は、詳細を開く・自動の保存・キーボード・期限・完了の5つを実機で確かめて、問題なかった（2027-01-01） | #243・#245 | [taskdetail-screen.md](taskdetail-screen.md) |
| ほかの画面と通知 | 空のモジュールだけ | — | 下の「残りの作業」 |

開いている仕様Issue は #237・#238 です（#234 は #242、#235 は #243、#236 は #245 で閉じました）。

## 残りの作業

画面は上から順に進めるのがおすすめです。どれも [process.md の「画面を作る順番」](process.md#画面を作る順番)に沿い、仕様Issue はモックと判断がそろってから作ります。

```mermaid
flowchart LR
  a["1 詳細と追加"] --> b["2 設定"] --> d["4 通知"]
  a --> c["3 操作履歴"]
  h1["H1 Google Cloud"] --> e["5 サインイン"]
  a --> e
  e --> f["6 本物の Google で確認"]
  h2["H2 Cloudflare"] --> g["7 BFF の初デプロイ"]
  f --> g
  b & c & d & g --> t["8 テスト"] --> r["9 リリース"]
  pub["未決 5<br/>公開の時期"] --> r
  classDef work stroke:#3b82f6,stroke-width:3px
  classDef you stroke:#d97706,stroke-width:3px
  classDef later stroke:#888888,stroke-width:2px,stroke-dasharray:5 5
  class a,b,c,d,e work
  class h1,h2,pub you
  class f,g,t,r later
```

青い枠は画面と通知の作業、オレンジの枠はアーガマさんの操作と判断、灰色の点線の枠はその後の作業です。

| 順 | 作業 | 作るもの | 先に要るもの | 状態 |
| --- | --- | --- | --- | --- |
| 0 | 完了の通知の言葉（`:feature:tasks`、T4 #234） | 完了にした直後と、完了を取り消した直後の Snackbar に、タスク名と行き先を出す | なし | #242 でマージ |
| 1 | 詳細と追加（`:feature:taskdetail`、U1〜U4 #235・#236・#237・#238） | カードをタップして開く詳細、項目ごとの保存、削除と5秒の取り消し、＋からの追加、ほかのアプリの「共有」からの追加 | 0 | U1 は #243、U2 は #245 でマージ（U2 は6つを実機で確かめて、問題なかった。2027-01-02）。U3 は実装して PR のマージ待ち。U4 は仕様Issue まで |
| 2 | 設定（`:feature:settings`） | 区分の表示、フィルターセット、通知の時刻、ヘルプと規約 | 1 | まだ |
| 3 | 操作履歴（`:feature:history`） | 最新20件の一覧と取り消し | 1（追加や削除も履歴に並ぶため） | まだ |
| 4 | 通知（`:core:notification`） | 6つの通知チャンネル、毎日1回の通知、許可の求め方、タップで開くタブ | 2（時刻とフィルターセットを選べるように） | まだ |
| 5 | サインイン（`:feature:signin`、`:core:auth`） | Google の認可、トークンの保管、本物の `BffApi` への差し替え、サインアウトとアカウント欄 | なし（H1 の操作1〜5は済み、2027-01-01） | まだ |
| 6 | 本物の Google で確認 | [bff/README.md の「まだしないこと」](../../bff/README.md#まだしないこと)にある確認 | 5 | 一覧の読み方だけ済み（2027-01-01）。残りはまだ |
| 7 | BFF の初デプロイ | Cloudflare に置き、アプリのつなぎ先を替える | H2 | まだ |
| 8・9 | テスト、リリース | 実機での確認、Google Play の内部テスト | 1〜7 | まだ |

H1 の操作が先に終わったら、5 を 2〜4 より前にしてもかまいません。

### BFF の一覧の読み方

アーガマさんのリストは今21個あり、直す前の形では、Cloudflare の無料枠で23個くらいを超えると一覧が毎回失敗する見込みでした。まとめて読む形に直し、100個でも収まるようにしました（[bff/README.md の「一覧の取り方」](../../bff/README.md#一覧の取り方t1t2)）。

| 項目 | 2026-12-31 の決定 |
| --- | --- |
| 直し方 | Google への問い合わせをまとめて読む形に直す。無料枠のまま |
| 今の状態 | #240 で直し、#241 でマージ済み。偽の Google のテストで、問い合わせがリスト21個で43回から2回、100個で201回から5回に減った。本物の Google では、2027-01-01 にリスト21個で確かめた。6回とも成功し、1回は約1秒、中身は1つずつ読んだ結果と同じ（[結果](../../bff/README.md#本物の-google-で確かめた結果2027-01-01)） |
| だめだったとき | 有料枠にするかを、あらためてアーガマさんに相談する。有料にすることは決まっていない。Workers の CPU 時間（無料枠は1要求10ミリ秒）は、初デプロイの後に見る |

### 担当

| 作業 | claude.ai | Claude Code | アーガマさん |
| --- | --- | --- | --- |
| 1〜5 の画面と通知 | モック、判断のとりまとめ、画面の文書と仕様Issue の案 | 実装、テスト、スクリーンショット、Draft PR、PR の確認 | 判断、仕様の確定、マージ |
| 6 本物の Google で確認 | — | 確かめる手順を作り、違っていたら直す | 端末でログインして試す |
| 7 初デプロイ | — | 設定ファイルの PR、手順 | Cloudflare の操作、秘密の値、デプロイ |
| 8・9 テスト、リリース | 確認項目、ストアの文章の案 | 不具合の修正 | 実機での確認、署名鍵、Play Console、公開 |

### 実装の頼み方

仕様Issue の内容がよければ、その Issue にコメントを書くと Claude Code が動き出します。1つの Issue が終わってマージされてから、次を頼みます。

```text
@claude この仕様Issue を実装してください。先に mobile/CLAUDE.md と mobile/docs/handover.md、この Issue からリンクしている文書を読んでください。範囲はこの Issue だけです。文書にない判断が要るときは、作らずにこの Issue で聞いてください。
```

- T4（#234）で試したところ、約7分で、Android のビルド、テスト、基準画像の作り直しまで通りました。GitHub 上の Claude Code は Android の作業をできます
- U1（#235）は、約14分と、確認で見つかった直しの依頼2回で、Android のビルドとテストまで通りました。60分で終わらないほど大きい作業は、まだありません。終わらなければ、同じ PR で続きを頼むか、小さく分けて頼みます（手元の Claude Code では進めない。2027-01-02 オーナーが決定）
- U2（#236）は、約17分と、確認で見つかった直しの依頼2回で、Android のビルドとテストまで通りました。6つの動きを実機で確かめて、問題なかった（2027-01-02）
- 確認で見つかった取りこぼしは、次の Issue の依頼にまとめて書くと、まとめて直せます。U2（#236）も U3（#237）もそうして頼みました

### 作業ごとに気をつけること

| 作業 | 気をつけること |
| --- | --- |
| 1 詳細と追加 | [taskdetail-screen.md の「作るときに気をつけること」](taskdetail-screen.md#作るときに気をつけること)に作業ごとにある |
| 2 設定 | 決まっていない点が4つある（下の「モックと一緒に決めること」） |
| 4 通知 | WorkManager は version catalog にまだない。使う作業で足す |
| 5 サインイン | アプリの版 0.1.0 が BFF の `MIN_APP_VERSION` 1.0.0 より古く、そのままつなぐと 426 で止まる。`MIN_APP_VERSION` を 0.1.0 に下げるのがおすすめ（まだ公開した版がなく、1.0.0 を公開する版に残せる） |
| 5 サインイン | サインインの直前に `clear`、直後に `switchUser` を呼び、どちらかが失敗したら一覧へ進まない（[design.md の「設定の保存の決まり」](design.md#設定の保存の決まり)）。つなぎ終えたら `SampleBffApi` を消す |
| 5 サインイン | Tink は version catalog にまだない。使う作業で足す |

## 決めてほしいこと

上から1問ずつ聞きます。画面の実装は、どの答えも待たずに進められます。

| # | 決めること | 推奨 | 理由 | いつまでに |
| --- | --- | --- | --- | --- |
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

| 番号 | 操作 | 状態（かっこは確かめた日） | 手順 |
| --- | --- | --- | --- |
| H1 | Google Cloud に BFF 用と Android 用のクライアントを作る | 操作1〜5は済み（2027-01-01） | [implementation-prep.md の「H1 の手順」](implementation-prep.md#h1-の手順) |
| H2 | Cloudflare の Workers と D1 | まだ（2026-12-28） | [implementation-prep.md の「アーガマさんがする準備」](implementation-prep.md#アーガマさんがする準備) |
| H3 | main の必須チェックに「モバイル CI 結果」「BFF CI 結果」「Lint / Type check / Build」を足す | 済み（2026-12-31） | [implementation-prep.md の「H3 の手順」](implementation-prep.md#h3-の手順) |
| — | 外の人が PR を作れないようにする（2026-12-29 に決定） | 済み（2026-12-31） | Settings → General → Features の Pull requests を「Collaborators only」にする（[docs/WORKFLOW.md](../../docs/WORKFLOW.md) の 1.） |
| — | 確認用に作ったブランチ `tmp/mobile-shared-ci-check` を消す | まだ残っている（2026-12-31） | GitHub のブランチ一覧から削除する。Claude の権限では消せない |

## はまりやすい点

| 場面 | 起きること | どうするか |
| --- | --- | --- |
| Issue や PR のコメントに `@claude` と書く | その場で Claude Code が動き出す。仕様Issue の本文に書くと、作った瞬間に動く | 仕様が確定してから書く |
| `@claude` に画面を頼む | `mobile/android` のビルドとテストは動かせる（2026-12-29 に決定）。1回の実行は60分まで | `@v1` に上げてから、T4（約7分）と U1（約14分と直し2回）を頼み、どちらもビルドとテストまで通った。60分で終わらない大きさの作業は、分けて頼む |
| `@claude` に BFF を頼む | Node 22 で動く。BFF の CI は Node 26 | 最後は BFF CI の結果で確かめる |
| クラウドの Claude Code でビルドする | Google Maven（dl.google.com）につながらない環境では、アプリも共通ビルドもビルドできない | PR の CI で確かめる。PR の前に試すときは、ブランチだけで動く一時的なワークフローを足し、PR を出す前に消す |
| 基準画像を作り直す | 今の画像は GitHub Actions（Linux）で作った。ほかの OS で同じになるかは確かめていない | 差が出たら Linux で作り直す。CI の差分画像のコメントも見る |
| 画面のテストを書く | スクリーンショットは JUnit 4、ViewModel は JUnit 5。`@Test` を取り違えると動かない | [android/README.md の「テスト」](../android/README.md#テスト) |
| H3 の設定より前に作った PR | 「モバイル CI 結果」か「BFF CI 結果」が付いていない PR はマージできない。2026-12-31 の時点では #173・#174・#175 | main を取り込むと付く |
| Draft PR を出す | 同時に開けるのは、Web版と合わせて3本まで | 出す前に数える |
| Draft PR を出した後 | Copilot が自動でレビューする（2026-12-27 から） | 指摘を1件ずつ確かめ、直すか、直さない理由を PR に書く（[docs/WORKFLOW.md](../../docs/WORKFLOW.md) の 9.） |
| 本物の Google で試す | 同意画面が「テスト」の間は、7日でサインインし直しになる | 不具合ではない |
| モックの見た目を確かめる | 画面のモックは claude.ai のページで、Claude Code からは開けないことがある | リポジトリの基準画像（`feature/tasks/src/test/screenshots/`）が、できあがりの見た目。まだない画面は、文書の表と図のとおりに作り、PR のスクリーンショットで確かめる |
