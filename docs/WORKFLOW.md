# 作業の進め方（今日のタスク Web版）

このリポジトリで作業するときの流れと決まりごとをまとめた文書です。
新しい作業は、この文書の流れに沿って始めます。

> 状態: **案**。末尾の「決めてほしい点」が決まったら、この表示を外して確定版にします。

## 1. 前提

- 対象: 今日のタスク Web版（Next.js App Router ＋ NextAuth v5 ＋ Google Tasks API）。
- 本番: Vercel。`main` にマージされると本番に自動デプロイされる。PR ごとに Vercel のプレビュー環境ができる。
- オーナー: argama147。Issue と PR はオーナーだけが作れる（`restrict-contributions.yml`）。
- 関連文書: 仕様は [SPEC.md](../SPEC.md)、設計は [DESIGN.md](../DESIGN.md)、Google API の注意点は [API_NOTES.md](../API_NOTES.md)、環境構築は [README.md](../README.md) と [SETUP.md](../SETUP.md)。
- Git の細かいルールは [.claude/rules/git.md](../.claude/rules/git.md)、テンプレートは [.claude/rules/pr-templates.md](../.claude/rules/pr-templates.md)。この文書はそれを含む全体の流れを書いたもの。

## 2. 役割

| 役割 | 担当 | やること |
|---|---|---|
| オーナー | アーガマ | 何をやるかの判断、仕様の確定、PR のレビュー、Ready for review への切り替え、マージ、本番の確認 |
| Claude（Claude Duet・Claude Code） | Claude | 調査、仕様Issue の下書き、実装、Draft PR の作成、CI の確認、報告 |
| Claude Code Action | Issue / コメントの `@claude` | オーナーが `@claude` と書いたときだけ動く（`claude.yml`） |

**Claude がしないこと**: `main` への直接 push、PR のマージ、Ready for review への切り替え、本番デプロイの操作、Vercel や Google Cloud の設定変更、リポジトリ外への公開や連絡。

## 3. 作業の流れ

```
作業の種類を決める → (仕様Issue) → ブランチ → Draft PR → CI → プレビュー確認 → レビュー → マージ（＝本番デプロイ）→ 本番確認
```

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
- 本文は実装 PR テンプレート（`.github/PULL_REQUEST_TEMPLATE/impl.md`）の見出しに沿う: 関連仕様Issue / 実装内容 / 変更ファイル / テスト手順 / スクリーンショット / 備考。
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

### 3-6. プレビュー確認とレビュー

1. UI・認証・API を変えた PR は、Vercel のプレビュー URL で変更した画面と Google ログインを確かめてからマージする（必須）。文書・CI だけの PR は確認なしでよい（決めてほしい点 3、2026-12-17 決定）。
2. オーナーがレビューし、問題なければ Ready for review に切り替えてマージする。
3. 直してほしい点は PR のコメントか、チャットで Claude に伝える。

### 3-7. マージと本番確認

- マージ方式は今まで通りマージコミット（「Merge pull request #xxx」）。
- `main` へのマージがそのまま本番デプロイになるので、マージはオーナーだけが行う。
- マージ後、本番の画面で動作を確かめる。本番で動かないときは、まずデプロイの状態を見る（`.claude/agents/vercel-deploy-doctor.md` の順番）。
- マージ後のブランチは消してよい（自動削除は今はオフ）。

## 4. Dependabot の PR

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
- Claude が同時に開いておく Draft PR は、積み上げを含めて最大3本まで。
- 判断が要るところは、オーナーに1問ずつ、推奨と根拠と成果物へのリンクを付けて聞く。
- 決まったことはこの文書か SPEC.md / DESIGN.md に書き戻す。
- `node_modules/next/dist/docs/` を読んでから Next.js のコードを書く（AGENTS.md）。

## 7. 既知の課題（別の作業として扱う）

- `restrict-contributions.yml` が PR で起動に失敗している（原因未調査、#160・#161 で確認）。
- `claude.yml` が `anthropics/claude-code-action@beta` のまま。
- `CLAUDE.md` が参照する `../common/.claude/rules/` はリポジトリの外にあり、クラウドの Claude からは読めない。
- SETUP.md の機能・ファイル構成の記述が今のコードより古い。

## 8. 決めてほしい点

上から順に1問ずつ決めます。決まったら「決定」に書き、状態を「決定」にします。

| # | 決めること | 推奨（Claudeの案） | 状態 |
|---|---|---|---|
| 1 | 仕様Issue が必要な作業の範囲 | 機能追加・仕様変更だけ必須。不具合の修正・依存更新・CI・文書は Issue なしで、PR本文に理由を書く（今の実態に合わせる） | 決定（2026-12-17、推奨どおり） |
| 2 | 仕様Issue を閉じるタイミング | 実装 PR のマージで閉じる（`Closes #xxx`）。git.md の「クローズしてから実装」を直す。モバイル版側も同じ方針 | 決定（2026-12-17、推奨どおり。git.md も修正済み） |
| 3 | マージ前のプレビュー確認 | UI・認証・API を変えた PR はプレビューでの確認を必須にする。文書・CI だけの PR は不要 | 決定（2026-12-17、推奨どおり） |
| 4 | Dependabot の PR の扱い | CI が通ったパッチ・マイナーは Claude がまとめて報告し、オーナーがマージ。メジャーと next-auth は個別に調べる | 決定（2026-12-17、推奨どおり） |
| 5 | 共有ファイル（CLAUDE.md、.claude/rules/、.github/）の担当 | Web版の作業で変えてよい。モバイル版に影響するときは PR 本文に書き、モバイル版側にも知らせる | 決定（2026-12-17、推奨どおり） |
| 6 | Claude が同時に開く Draft PR の上限 | 積み上げを含めて3本 | 未決 |
| 7 | マージ方式 | 今まで通りマージコミット | 未決 |
| 8 | `@claude`（Claude Code Action）の扱い | 残す。`@beta` から `@v1` への更新は別の PR で行う | 未決 |
