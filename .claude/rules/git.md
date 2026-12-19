# Git / GitHub ルール — todo プロジェクト固有

## PR 作成時のルール

- Assignees に接続中の GitHub アカウント（`argama147`）を必ず設定すること
  ```bash
  gh pr create --assignee argama147 ...
  ```

---

## 作業フロー

**原則として、仕様Issue → 実装PRの順で進める。**

1. 仕様Issue（テンプレート: `.github/ISSUE_TEMPLATE/spec.yml`、ラベル `spec`）を作成し、内容が確定してから実装に着手する（Issue は開いたままにする）
2. 実装PR（テンプレート: `impl.md`）には必ず元の仕様IssueへのリンクをCloses #xxx で記載する。PR のマージで Issue が自動で閉じる
3. 仕様Issue が必要な範囲などの詳細は `docs/WORKFLOW.md` を参照

仕様Issueのテンプレートは `spec.yml` だけ。手順はスキル `create-spec-issue` に沿う。
`spec.yml` は Issue フォーム（YAML）で、`gh issue create --template` では本文に読み込めないため、CLI では `spec.yml` と同じ見出し（概要／追加・変更内容／変更しない範囲（スコープ外）／備考）の本文を自分で渡す。

```bash
# 仕様Issue作成（見出しは spec.yml の項目と同じ）
gh issue create --title "[仕様] ..." --label spec --assignee argama147 --body "### 概要 ..."

# 実装PR作成
gh pr create --template impl.md ...
```
