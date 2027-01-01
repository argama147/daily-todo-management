---
applyTo: "mobile/**/*.kt"
---

# モバイル版（Android）のレビューの観点

`mobile/` では、リポジトリ直下の `CLAUDE.md` と `AGENTS.md` にある Next.js、React、Tailwind の決まりを当てはめない。

## 構成

- `mobile/shared` の共通コードに、Android だけの API や Hilt が入っていないか。
- 依存の向きが `mobile/android` から `mobile/shared` への一方向になっているか。
- 通信先が BFF の `/api/v1` だけになっているか。

## 状態と非同期処理

- ViewModel が `MutableStateFlow` を外に公開していないか。
- 読み込み中、空、失敗、通信なしの状態が画面で区別されているか。
- `CancellationException` を `catch` や `runCatching` で握りつぶしていないか。
- 更新に失敗したとき、画面の表示が元に戻るか。

## 日付と認証

- 期限を時刻付きで扱っていないか。期限は日付だけで持つ。
- 「今日」や「期限切れ」の区分を、端末のタイムゾーンで決めているか。
- トークンがログ、例外の文、テストのデータに出ていないか。

## テスト

- 並べ分けと Repository の新しい分岐に、テストがあるか。
- 画面の変更に、ライトとダークのスクリーンショットテストがあるか。
