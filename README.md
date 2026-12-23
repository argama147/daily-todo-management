# 今日のタスク（Webアプリ） の開発リポジトリ

Google Tasks と連携し、今日が期限のタスクを全リストから一覧表示する Next.js アプリ。

期限切れのタスクや完了したタスク（今日操作したもののみ）もリスト表示する。

Googleカレンダーのタスク管理画面だと、リストの種類がたくさんある場合、今日が期限タスクがわかりずらい画面構成となっている。そこで今日のタスクを中心としたWebアプリを作ってみた。

Vercel にデプロイして運用中。ローカル開発環境でも動作する。

|Googleカレンダーのタスク管理画面|
|----|
|<img width="1095" height="294" alt="スクリーンショット 2026-03-22 21 27 10" src="https://github.com/user-attachments/assets/bdc7d9c6-21b1-4b76-8f7d-1270f3818e34" />|


|このアプリ動作画面（画面は開発中のもの）|
|----|
|<img width="1111" height="523" alt="スクリーンショット 2026-03-22 22 30 20" src="https://github.com/user-attachments/assets/8aca7bbf-9d8a-4fb6-a484-802935410765" /> />|


## 使い方


### 1. Google Cloud Console の設定

#### 1-1. プロジェクトの作成

1. [Google Cloud Console](https://console.cloud.google.com/) を開く
2. 画面上部のプロジェクト選択 → **「新しいプロジェクト」** をクリック
3. プロジェクト名を入力して作成

#### 1-2. Google Tasks API の有効化

1. 左メニュー **「APIとサービス」→「ライブラリ」** を開く
2. 検索欄に **「Google Tasks API」** と入力
3. 結果をクリック → **「有効にする」** ボタンを押す

#### 1-3. OAuth 同意画面の設定

1. 左メニュー **「Google Auth Platform」→「概要」** を開く（または「APIとサービス」→「OAuth 同意画面」）
2. **「開始」** をクリックし、以下を入力：
   - アプリ名: 任意（例: `今日のタスク`）
   - ユーザーサポートメール: 自分のメールアドレス
3. **「対象」** セクションで **「外部」** を選択 → 保存
4. **「テストユーザー」** に自分の Google アカウントのメールアドレスを追加

#### 1-4. OAuth 2.0 クライアント ID の作成

1. 左メニュー **「APIとサービス」→「認証情報」** を開く
2. **「認証情報を作成」→「OAuth クライアント ID」** をクリック
3. 以下を設定：
   - アプリケーションの種類: **「ウェブアプリケーション」**
   - 承認済みの JavaScript 生成元（Vercel の場合）: `https://<your-app>.vercel.app` を追加
   - 承認済みのリダイレクト URI:
     - ローカル: `http://localhost:3000/api/auth/callback/google`
     - Vercel: `https://<your-app>.vercel.app/api/auth/callback/google`
4. 作成後に表示される **クライアント ID** と **クライアントシークレット** をコピーしておく

---

### 2. 環境変数の設定

**ローカル開発:** プロジェクトルートの `.env.local` を編集：

```env
GOOGLE_CLIENT_ID=取得したクライアントID
GOOGLE_CLIENT_SECRET=取得したクライアントシークレット
AUTH_SECRET=ランダムな文字列（下記コマンドで生成）
NEXTAUTH_URL=http://localhost:3000
```

**Vercel:** プロジェクトの **Settings → Environment Variables** に同じ変数を登録。`NEXTAUTH_URL` は Vercel の URL に変更する（例: `https://<your-app>.vercel.app`）。

`AUTH_SECRET` の生成:

```bash
openssl rand -base64 32
```

---

### 3. ローカルで起動

```bash
npm install
npm run dev
```

`http://localhost:3000` を開いて **「Google でログイン」** をクリック。

---

### 4. Vercel へデプロイ

1. [Vercel](https://vercel.com/) にリポジトリを連携してプロジェクトを作成
2. **Settings → Environment Variables** に環境変数を登録（手順 2 参照）
3. `git push` でデプロイが自動実行される

---

## 開発フロー

| 作業 | リンク |
|---|---|
| 仕様Issueを作成 | [New 仕様 Issue](../../issues/new?title=%5B%E4%BB%95%E6%A7%98%5D%20&labels=spec&body=%23%23%20%E6%A6%82%E8%A6%81%0A%3C%21--%20%E3%81%A9%E3%81%AE%E3%82%88%E3%81%86%E3%81%AA%E4%BB%95%E6%A7%98%E3%82%92%E8%BF%BD%E5%8A%A0%E3%83%BB%E5%A4%89%E6%9B%B4%E3%81%99%E3%82%8B%E3%81%8B%E3%80%81%E8%83%8C%E6%99%AF%E3%82%84%E7%9B%AE%E7%9A%84%E3%82%92%E8%AA%AC%E6%98%8E%E3%81%97%E3%81%A6%E3%81%8F%E3%81%A0%E3%81%95%E3%81%84%20--%3E%0A%0A%23%23%20%E8%BF%BD%E5%8A%A0%E3%83%BB%E5%A4%89%E6%9B%B4%E5%86%85%E5%AE%B9%0A-%0A%0A%23%23%20%E5%A4%89%E6%9B%B4%E3%81%97%E3%81%AA%E3%81%84%E7%AF%84%E5%9B%B2%EF%BC%88%E3%82%B9%E3%82%B3%E3%83%BC%E3%83%97%E5%A4%96%EF%BC%89%0A-%0A%0A%23%23%20%E5%82%99%E8%80%83%0A%3C%21--%20%E3%81%9D%E3%81%AE%E4%BB%96%E3%80%81%E5%AE%9F%E8%A3%85%E6%99%82%E3%81%AB%E8%80%83%E6%85%AE%E3%81%99%E3%81%B9%E3%81%8D%E4%BA%8B%E9%A0%85%E3%81%8C%E3%81%82%E3%82%8C%E3%81%B0%E8%A8%98%E8%BC%89%E3%81%97%E3%81%A6%E3%81%8F%E3%81%A0%E3%81%95%E3%81%84%20--%3E) |

---

## 機能

- Google アカウントで OAuth 2.0 ログイン / ログアウト
- 全タスクリストから今日期限のタスクを抽出して一覧表示
- 各タスクにリスト名バッジを表示
- 丸ボタンでタスクを完了にする
- 「更新」ボタンで最新状態を再取得
<!-- 一時 -->
