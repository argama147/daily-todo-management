# 作業の進め方（今日のタスク Web版）

このリポジトリで作業するときの流れと決まりごとをまとめた文書です。
新しい作業は、この文書の流れに沿って始めます。

> 状態: 確定（2026-12-17、オーナーが決めてほしい点 1〜8 を決定）。変えるときは PR で直す。

## 1. 前提

- 対象: 今日のタスク Web版（Next.js App Router ＋ NextAuth v5 ＋ Google Tasks API）。
- 本番: Vercel。`main` にマージされると本番に自動デプロイされる。PR ごとに Vercel のプレビュー環境ができる。
- オーナー: argama147。Issue と PR を作るのはオーナーだけ。外からの Issue は `restrict-contributions.yml` が自動で閉じ、外からの PR は GitHub の設定で作れないようにする（Settings → General → Features の Pull requests を「Collaborators only」。2026-12-29 オーナーが決定）。Dependabot の PR は今までどおり届く。
- 関連文書: 仕様は [SPEC.md](../SPEC.md)、設計は [DESIGN.md](../DESIGN.md)、Google API の注意点は [API_NOTES.md](../API_NOTES.md)、環境構築は [README.md](../README.md) と [SETUP.md](../SETUP.md)。
- Git の細かいルールは [.claude/rules/git.md](../.claude/rules/git.md)、テンプレートは [.claude/rules/pr-templates.md](../.claude/rules/pr-templates.md)。この文書はそれを含む全体の流れを書いたもの。

## 2. 役割

| 役割 | 担当 | やること |
|---|---|---|
| オーナー | アーガマ | 何をやるかの判断、仕様の確定、Draft の間の判断とプレビュー・スマホでの確認、Ready の PR の最終チェックとマージ、本番の確認（3-6。2027-01-02 オーナーが決定） |
| Claude（Claude Duet・Claude Code） | Claude | 調査、仕様Issue の下書き、実装、Draft PR の作成、CI の確認、報告。確認が全部済んだ PR を Ready for review にする（Claude Duet、3-6）。どの Claude が受け持つかは 9. |
| Claude Code Action | Issue / コメントの `@claude` | オーナーが `@claude` と書いたときだけ動く（`claude.yml`）。この仕組みは残す（決めてほしい点 8、2026-12-17 決定）。許すコマンドは、CI と同じビルド・テスト（Web 版の npm、bff/ の npm、mobile/shared と mobile/android の Gradle）と、確認用に読むだけの git・gh。マージ・クローズ・編集と、アプリの署名・公開はさせない（2026-12-24 アーガマが「両方足す」、2026-12-29 に mobile/android を「許す」と決定） |

**Claude がしないこと**: `main` への直接 push、PR のマージ、確認が済んでいない PR の Ready for review への切り替え（Claude Code は切り替えない）、本番デプロイの操作、Vercel や Google Cloud の設定変更、リポジトリ外への公開や連絡。

## 3. 作業の流れ

```mermaid
flowchart TD
    A["作業の種類を決める（3-1）"] --> B{"機能追加・仕様変更？"}
    B -- はい --> C["仕様Issue を作る（3-2）"]
    C --> D["オーナーが内容を確定する"]
    D --> E
    B -- いいえ --> E["最新の main からブランチを切る（3-3）"]
    E --> F["Draft PR を作る（3-4）"]
    F --> G{"CI が成功？（3-5）"}
    G -- いいえ --> H["Claude が同じ PR で直して push"]
    H --> G
    G -- はい --> I{"UI・認証・API を変えた？（3-6）"}
    I -- はい --> J["Draft のまま、オーナーがプレビュー（Web）か<br>スマホ（モバイル）で確かめる（3-6）"]
    I -- いいえ --> R
    J -- 直してほしい点あり --> H
    J -- 問題なし --> R["Claude Duet が Ready for review にして知らせる（3-6）"]
    R --> K["オーナーが最終チェック"]
    K -- 直してほしい点あり --> H
    K -- 問題なし --> L["マージ（マージコミット）<br>仕様Issue は Closes で自動で閉じる"]
    L --> M["本番に自動デプロイ"]
    M --> N["本番で動作を確かめる（3-7）"]

    classDef claude fill:#dbeafe,stroke:#2563eb,color:#1e3a8a
    classDef owner fill:#ffedd5,stroke:#ea580c,color:#7c2d12
    classDef auto fill:#e5e7eb,stroke:#6b7280,color:#111827
    class A,C,E,F,H,R claude
    class D,J,K,L,N owner
    class G,M auto
```

色の意味: 青は Claude、橙はオーナー、灰は自動で動くもの（CI と Vercel）。

### 3-1. 作業の種類

| 種類 | 例 | 仕様Issue | ブランチの頭 |
|---|---|---|---|
| 機能追加・仕様変更 | 列の追加、画面の動きの変更 | 必要 | `feature/` |
| 不具合の修正 | 表示ずれ、API エラー | 不要（PR本文に原因と直し方を書く） | `fix/` |
| 依存・CI・設定 | Next.js 更新、ワークフロー | 不要 | `chore/` |
| 文書だけ | README、この文書 | 不要 | `docs/` |

> 仕様Issue が要るのは機能追加・仕様変更だけ（決めてほしい点 1、2026-12-17 決定）。それ以外は PR 本文に Issue がない理由を書く。今の実態（#140〜#158 の多くは Issue なしの修正 PR）に合わせた。

### 3-2. 仕様Issue（機能追加・仕様変更のとき）

1. テンプレート「仕様」（`.github/ISSUE_TEMPLATE/spec.yml`）で Issue を作る。ラベル `spec`。
2. 「変更しない範囲」まで書いて、オーナーが内容を確定する。
3. 内容が確定したら実装に入る。Issue は開いたままにする。
4. 実装 PR の本文に `Closes #番号` を書く。PR のマージで Issue が自動で閉じる（決めてほしい点 2、2026-12-17 決定）。

### 3-3. ブランチとコミット

- ブランチは必ず最新の `main` から切る。1つの作業に1ブランチ。
- 名前は `種類/内容を英語で短く`（例: `fix/task-add-modal-filter-set-leak`）。
- 前の PR の変更が必要なときだけ、その PR のブランチの上に積む（例: #161 は #160 の上）。積んだときは PR 本文に「#xxx のあとにマージ」と書く。
- コミットメッセージは日本語。頭に `feat:` `fix:` `chore:` `docs:` を付ける。
- Claude のコミットには `Co-Authored-By` 行を付ける。

### 3-4. Draft PR

- Claude が作る PR は必ず Draft。Assignees に `argama147` を入れる。
- 本文は実装 PR テンプレート（`.github/PULL_REQUEST_TEMPLATE/impl.md`）の見出しに沿う: 判定 / 判断してほしいこと / 関連仕様Issue / 実装内容 / 変更ファイル / テスト手順 / スクリーンショット / 備考。
- **PR の判定:** PR 本文の一番上に「判定」（🟢 マージしてよい / 🟡 確認中（聞くことがない確認の途中） / 🟡 要確認（オーナーへの質問があるとき） / 🟡 スマホで試す（モバイル版の画面や動きを変えた PR だけ） / 🔴 マージ不可）を 1 つだけ書き、そのすぐ下に「判断してほしいこと」を最大 3 つまで（それぞれ Q・推奨・確認するもの（リンク）の 3 行、なければ「なし」）書く。文言はテンプレートのままにし、判定の上には何も置かない。答えをもらったら、答えを本文に記録する（2026-12-23 オーナーが決定）。判断してほしいことは Draft の間にチャットで聞いて反映する。判定を 🟢 にするのは、確認が全部済んで Ready にするときだけ（🟢 は「Ready になっている」と同じ意味。2027-01-02 オーナーが決定）。
- 仕様Issue がない PR は「関連仕様Issue」に「なし（理由）」と書く。
- UI を変えたときはスクリーンショットを付ける。
- PR 本文は日本語。

### 3-5. CI（PR がマージできる条件）

`ci.yml`（#160 で追加予定）の「Lint / Type check / Build」がすべて成功していること。

| チェック | コマンド |
|---|---|
| Lint | `npm run lint` |
| 型チェック | `npx tsc --noEmit` |
| ビルド | `npm run build` |

- Claude はこの3つをローカルでも通してから push する。
- テストは今はない。足すときは別の作業として扱う。
- CI が落ちたら Claude が同じ PR で直す。テストやチェックを外して通すことはしない。

### 3-6. Draft の間の確認と Ready（2027-01-02 オーナーが決定）

> Draft の間に、Copilot と Claude のレビュー、直し、CI、オーナーへの質問、プレビューやスマホでの確認まで済ませます。全部済んだら Claude Duet が Ready for review にして知らせます。Ready は「オーナーの最終チェック待ち」です。
> オーナーの言葉:「レディーになってるものだけを私が、確認して、最後マージする…そういう体制にしたいです。」

| 状態 | 意味 | 判定 | オーナーがすること |
|---|---|---|---|
| Draft | レビュー・直し・CI・質問・プレビューやスマホでの確認の途中 | 🟡（確認中、答え待ち、スマホで試す）か 🔴 | チャットの質問に答える。プレビューかスマホで確かめる |
| Ready | 確認が全部済み。オーナーの最終チェック待ち | 🟢 | マージできるかを決めて、マージする |

1. UI・認証・API を変えた PR は、Draft のうちにオーナーが確かめる（必須）。Web版は Vercel のプレビュー URL で変更した画面と Google ログインを、モバイル版はアプリをスマホに入れて試す（[mobile/android/README.md の「PR のブランチをスマホで試す」](../mobile/android/README.md#pr-のブランチをスマホで試す)）。文書・CI だけの PR は確認なしでよい（決めてほしい点 3、2026-12-17 決定）。
2. 次の全部がそろったら、Claude Duet が Ready for review にしてチャットで知らせる: CI が成功、Copilot の指摘にすべて答えている、Claude のレビューの直しが済んでいる、判断してほしいことに全部答えがあり本文に反映してある、1. の確認で問題がない。
3. オーナーは Ready の PR だけを見る。見るのは、オーナーの言葉で「最終的にマージできるかどうかっていう判断」。不明点や細かい直しは Draft のうちに済ませる（「不明点とか…細かく直すとか、その辺はドラフトのままでやって全然構わない」）。
4. Ready のあとで直してほしい点が出たら、PR のコメントかチャットで伝える。Claude Duet が Draft に戻して直し、済んだらもう一度 Ready にする。
5. Claude Duet が Ready に切り替えられない間は、確認が全部済んだ PR だけをチャットで知らせ、オーナーが「Ready for review」を押してからマージする。
6. Ready にしても、CI（`ci.yml`・`bff.yml`・`mobile.yml`）も Copilot のレビューも動き直さない（PR を開いたとき、push したとき、開き直したときだけ。2027-01-02 に #241・#242・#244 で確かめた）。

### 3-7. マージと本番確認

- マージ方式は今まで通りマージコミット（「Merge pull request #xxx」）。スカッシュやリベースは使わない（決めてほしい点 7、2026-12-17 決定）。
- `main` へのマージがそのまま本番デプロイになるので、マージはオーナーだけが行う。
- マージ後、本番の画面で動作を確かめる。本番で動かないときは、まずデプロイの状態を見る（`.claude/agents/vercel-deploy-doctor.md` の順番）。
- マージ後のブランチは消してよい（自動削除は今はオフ）。

## 4. Dependabot の PR

```mermaid
flowchart TD
    A["Dependabot が更新 PR を作る<br>毎週月曜 9:00（JST）"] --> B{"どの更新？"}
    B -- パッチ・マイナー --> C["CI が通ったものを Claude が確かめる"]
    C --> D["Claude がまとめて報告"]
    D --> E["オーナーがマージ"]
    B -- メジャー、または next-auth --> F["Claude が変更点を調べて報告"]
    F --> G["オーナーが扱いを決める"]

    classDef claude fill:#dbeafe,stroke:#2563eb,color:#1e3a8a
    classDef owner fill:#ffedd5,stroke:#ea580c,color:#7c2d12
    classDef auto fill:#e5e7eb,stroke:#6b7280,color:#111827
    class C,D,F claude
    class E,G owner
    class A auto
```

- 毎週月曜 9:00（JST）に npm と GitHub Actions の更新 PR が出る（#160 で追加予定）。
- Next.js と eslint-config-next は1本にまとまる。next-auth はベータなので個別。
- CI が通ったパッチ・マイナー更新は、Claude が中身を確かめてまとめて報告し、オーナーがマージする。
- メジャー更新と next-auth の更新は、変更点を調べてから扱いを決める。
- 上の2つの扱いは決めてほしい点 4（2026-12-17 決定）。

## 5. モバイル版と共通の変更

モバイル版（Android、KMP）はこのリポジトリの `mobile/` に置く予定で、Web版とは別の作業として進めている。

- `mobile/` 配下はモバイル版の作業。Web版の作業では触らない。
- BFF や API（`src/app/api/` やトークンの保管方法、API契約）を変えるときは、先にモバイル版側の API 契約の文書と食い違いがないかを確かめ、両方で合意してから PR にする。
- `CLAUDE.md`、`.claude/rules/`、`.github/` のような共有ファイルは、Web版の作業で変えてよい。変えるときは PR 本文に「モバイル版にも影響」と書く（決めてほしい点 5、2026-12-17 決定）。

## 6. Claude が作業するときの決まり

- 作業を始める前に、このリポジトリの開いている PR を見て、同じファイルを触る PR がないか確かめる。あれば報告に書く。
- Claude が同時に開いておく Draft PR は、積み上げを含めて最大3本まで。3本あるときは、どれかがマージか取り下げされるまで新しい PR を作らない（決めてほしい点 6、2026-12-17 決定）。
- 判断が要るところは、オーナーに1問ずつ、推奨と根拠と成果物へのリンクを付けて聞く。
- 決まったことはこの文書か SPEC.md / DESIGN.md に書き戻す。
- `node_modules/next/dist/docs/` を読んでから Next.js のコードを書く（AGENTS.md）。

## 7. 既知の課題（別の作業として扱う）

- `CLAUDE.md` が参照する `../common/.claude/rules/` はリポジトリの外にあり、クラウドの Claude からは読めない。
- SETUP.md の機能・ファイル構成の記述が今のコードより古い。

## 8. 決めてほしい点

8問すべて、2026-12-17 にオーナーが1問ずつ決めた。

| # | 決めること | 推奨（Claudeの案） | 状態 |
|---|---|---|---|
| 1 | 仕様Issue が必要な作業の範囲 | 機能追加・仕様変更だけ必須。不具合の修正・依存更新・CI・文書は Issue なしで、PR本文に理由を書く（今の実態に合わせる） | 決定（2026-12-17、推奨どおり） |
| 2 | 仕様Issue を閉じるタイミング | 実装 PR のマージで閉じる（`Closes #xxx`）。git.md の「クローズしてから実装」を直す。モバイル版側も同じ方針 | 決定（2026-12-17、推奨どおり。git.md も修正済み） |
| 3 | マージ前のプレビュー確認 | UI・認証・API を変えた PR はプレビューでの確認を必須にする。文書・CI だけの PR は不要 | 決定（2026-12-17、推奨どおり） |
| 4 | Dependabot の PR の扱い | CI が通ったパッチ・マイナーは Claude がまとめて報告し、オーナーがマージ。メジャーと next-auth は個別に調べる | 決定（2026-12-17、推奨どおり） |
| 5 | 共有ファイル（CLAUDE.md、.claude/rules/、.github/）の担当 | Web版の作業で変えてよい。モバイル版に影響するときは PR 本文に書き、モバイル版側にも知らせる | 決定（2026-12-17、推奨どおり） |
| 6 | Claude が同時に開く Draft PR の上限 | 積み上げを含めて3本 | 決定（2026-12-17、推奨どおり） |
| 7 | マージ方式 | 今まで通りマージコミット | 決定（2026-12-17、推奨どおり） |
| 8 | `@claude`（Claude Code Action）の扱い | 残す。`@beta` から `@v1` への更新は別の PR で行う | 決定（2026-12-17、推奨どおり）。`@v1` への更新は #204、許すコマンドの追加は #210 で済み |

## 9. AI の分担と 12 月 30 日からの切り替え

> 仕様Issue までは Claude Duet、実装とテストは Claude Code（`@claude`）が受け持ち、マージはオーナーがします（2026-12-19 オーナーが通話で決定）。
> 2026-12-29 までは Duet を多めに使い、2026-12-30 からは claude.ai と Claude Code に任せられる分を移します（2026-12-28 オーナーが「12月30日から」と決定。はじめの予定は 2027-01-10）。
> どの AI でも続きができるよう、決まったことは必ずこのリポジトリの Markdown に書き戻します。
> 2026-12-30 からの「PR の確認・判断の整理」は Claude Code が受け持ちます（2026-12-21 オーナーが決定。オーナーの言葉:「2027-01-10〜 PRの確認・判断の整理 はClaude Code が行う。」「全リポジトリ同じ」）。
> Draft PR を出すと、Copilot が自動で 1 回レビューします（深さは Lite）。指摘は Claude Code が 1 件ずつ確かめ、直すか、直さない理由を PR に書きます。マージの判断はオーナーのままです（2026-12-28 オーナーが決定）。

2. の「Claude（Claude Duet・Claude Code）」を、どの Claude が受け持つかに分けたものです。

```mermaid
flowchart LR
    A["調査・仕様Issue の下書き（3-2）"] --> B["オーナーが確定"]
    B --> C["Issue に @claude<br/>依頼文は Duet が「貼って」のあと投稿"]
    C --> D["claude.yml で実装<br/>lint・型・ビルドを通す"]
    D --> E["Draft PR（3-4）"]
    E --> P["Copilot の最初のレビュー<br/>自動で1回・Lite"]
    P --> F["確認・判断の整理<br>12月30日からは Claude Code<br/>Copilot の指摘も確かめる"]
    F --> R["Draft のまま判断とプレビュー・スマホでの確認<br/>済んだら Duet が Ready にする（3-6）"]
    R --> G{"オーナーが最終チェックしてマージ（3-7）"}
    G -- 直してほしい点あり --> D

    classDef duet fill:#dbeafe,stroke:#2563eb,color:#1e3a8a
    classDef code fill:#dcfce7,stroke:#16a34a,color:#14532d
    classDef owner fill:#ffedd5,stroke:#ea580c,color:#7c2d12
    classDef copilot fill:#f3e8ff,stroke:#9333ea,color:#581c87
    class A,F,R duet
    class C,D,E code
    class B,G owner
    class P copilot
```

色の意味: 青は Duet（12 月 30 日からは claude.ai。ただし「確認・判断の整理」は Claude Code）、緑は Claude Code、紫は Copilot、橙はオーナー。

| 工程 | 〜2026-12-29 | 2026-12-30〜 | オーナー |
|---|---|---|---|
| 調査・仕様Issue の下書き（3-2） | Claude Duet | claude.ai | 内容を確定する |
| 設計ドキュメント | 基本は作らない（DESIGN.md は今のまま） | 同じ | 要るときだけ指示する |
| 実装・テスト・Draft PR（3-3〜3-5） | Claude Code（Issue に `@claude`、`claude.yml`） | 同じ | Duet が見せた依頼文に「貼って」と答える（投稿は Duet がオーナーのアカウントで行う。2027-01-01 オーナーが決定） |
| Dependabot の PR の確認（4.） | Claude Duet | Claude Code（2026-12-21 オーナーが決定） | マージする |
| Copilot の最初のレビュー | なし | Copilot（Draft PR を出したときに自動で 1 回、深さは Lite） | — |
| PR の確認・判断の整理 | Claude Duet | Claude Code（2026-12-21 オーナーが決定）。Copilot の指摘も 1 件ずつ確かめ、直すか、直さない理由を PR に書く | — |
| Ready for review への切り替え（3-6） | しない（オーナー） | Claude Duet（確認が全部済んだら。2027-01-02 オーナーが決定） | Ready の PR を最終チェックする |
| プレビュー・スマホでの確認（Draft の間）、本番の確認、マージ | しない | しない | オーナー |

12 月 30 日からの切り替えの決まり:

| 項目 | 決まり |
|---|---|
| 正本 | このリポジトリの Markdown（この文書、SPEC.md、mobile/docs/ など）と仕様Issue。claude.ai と Claude Code はこれを読んで続きをする |
| Duet にしかない情報 | チャンネルのメモ、スレッドのやりとり、Claude Doc に頼らない。決まったことはその都度 PR か仕様Issue に書き戻す（6. と同じ） |
| claude.ai で続けるとき | 最初にこの文書と関係する仕様Issue を読ませ、1 問ずつ聞く決まりで進める |
| Claude Code で続けるとき | Issue・PR に `@claude` と書いて GitHub Actions 上で動かす。依頼文は Duet が書いてチャットで見せ、オーナーの「貼って」のあとにオーナーのアカウントで投稿する。実装を手元の Claude Code で進めることはしない（2027-01-01 オーナーが決定） |
| Copilot のレビュー | Draft PR を出したときに自動で 1 回（深さは Lite）。push のたびにはしない。Copilot のレビューだけでは Claude Code は動かないので、レビューが付いたら PR に `@claude` と書いて確認を頼む。Copilot の承認はマージの条件にしない（2026-12-28 オーナーが決定） |
| `@claude` の仕組み | `claude.yml`（`anthropics/claude-code-action@v1`）。Issue を開いたときと、Issue・PR のコメントやレビューに `@claude` と書いたときに動く（argama147 だけ）。許すコマンドは 2. の表のとおり、CI と同じビルド・テストと、確認用に読むだけの git・gh（#204・#210 で更新済み）。シークレット `CLAUDE_CODE_OAUTH_TOKEN` が要る |
