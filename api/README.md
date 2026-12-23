# api/ — モバイル版 BFF の API 契約

このフォルダはモバイル版が使う BFF（/api/v1）の契約です。**[openapi.yaml](openapi.yaml) が契約の正**で（D13）、決めた経緯と理由は [mobile/docs/api-contract.md](../mobile/docs/api-contract.md) にあります。Web版と Chrome 拡張の /api/tasks はこのフォルダの対象外です。

## 何がどこで使われるか

openapi.yaml から TypeScript の型を作り、Kotlin の DTO は手書きして、どちらも同じ JSON 例（fixtures）で確かめます。

```mermaid
flowchart LR
  oas["openapi.yaml<br/>（契約の正）"]
  fx["fixtures/<br/>要求と応答の JSON 例"]
  cat["fixtures/categorize/<br/>日付・TZ・タスク → 区分"]
  ts["bff/ の TypeScript の型<br/>（openapi-typescript で生成）"]
  bfft["BFF のテスト<br/>応答が openapi.yaml に合う"]
  kt["shared の Kotlin DTO<br/>（手書き）"]
  ktt["shared の commonTest<br/>読んで書き戻すと同じ"]
  catk["TaskCategorizer（Kotlin）"]
  catw["Web 用の分類（TypeScript）"]
  oas --> ts --> bfft
  fx --> bfft
  fx --> ktt
  kt --> ktt
  cat --> catk
  cat --> catw
  classDef src fill:#dbe8fb,stroke:#3b6db3,color:#1b1b1b
  classDef bff fill:#d8f0dc,stroke:#3a8a4a,color:#1b1b1b
  classDef later fill:#e6e6e6,stroke:#888888,color:#1b1b1b
  class oas,fx,cat src
  class ts,bfft bff
  class kt,ktt,catk,catw later
```

青はこのフォルダにあるもの、緑は [bff/](../bff/README.md) にあるもの（I6 の骨組み）、灰色はこれから作るもの（shared のテストの枠は I4）です。

## ファイル

| パス | 中身 |
| --- | --- |
| [openapi.yaml](openapi.yaml) | OpenAPI 3.1。A1〜A3、T1〜T6、エラーの形、X-App-Version と 426、X-Request-Id |
| [redocly.yaml](redocly.yaml) | 構文チェック（Redocly CLI）の設定。recommended のルール |
| `fixtures/<operationId>/<状態>.json` | エンドポイントごとの要求と応答の例。ファイル名は HTTP の状態とエラーコード（例: `404-NOT_FOUND.json`） |
| `fixtures/common/` | 426 と 403 のようにどのエンドポイントでも返るエラーと、初版では返さない 412 CONFLICT の形 |
| [fixtures/categorize/](fixtures/categorize/README.md) | 期限別の区分の共通テストケース |

## JSON 例の形

1つのファイルに、要求1つと応答1つを入れます。

```json
{
  "description": "T3 追加できた。作ったタスクを丸ごと返す",
  "operationId": "createTask",
  "requestValid": true,
  "request": {
    "method": "POST",
    "path": "/api/v1/lists/MTIzNDU2Nzg5/tasks",
    "query": {},
    "headers": { "X-App-Version": "1.0.0+1", "Authorization": "Bearer at_example_access_0001", "Content-Type": "application/json" },
    "body": { "title": "にんにくに追肥する", "notes": null, "due": "2026-12-17" }
  },
  "response": {
    "status": 201,
    "headers": { "X-Request-Id": "01JFXK3Q8V2N7T", "Content-Type": "application/json" },
    "body": { "task": { "id": "dGFzay02", "...": "..." } }
  }
}
```

| 項目 | 意味 |
| --- | --- |
| description | どんな場面の例か |
| operationId | openapi.yaml の operationId。どのエンドポイントにも結ばない例（412 CONFLICT）は null |
| requestValid | 要求が openapi.yaml に合うか。false の例は、BFF が 400 INVALID_ARGUMENT で断ることを確かめる |
| request | method、path（ID を埋めたもの）、query、headers、body（ボディなしは null） |
| response | status、headers、body（204 は null） |

トークン、認可コード、メールアドレスはどれも見本の値で、本物ではありません。

## 例がある組み合わせ

api-contract.md の9本のエンドポイントと14のエラーコードに、少なくとも1つずつ例があります。

| エンドポイント | 成功 | エラー |
| --- | --- | --- |
| A1 authGoogle | 200 | 400 INVALID\_ARGUMENT、401 AUTH\_CODE\_INVALID、401 REAUTH\_REQUIRED、403 SCOPE\_MISSING |
| A2 authRefresh | 200 | 401 SESSION\_EXPIRED、401 REAUTH\_REQUIRED |
| A3 authSignout | 204 | 401 UNAUTHENTICATED |
| T1 getSnapshot | 200（完了あり、completedMin なし、打ち切り） | 400 INVALID\_ARGUMENT、401 REAUTH\_REQUIRED、502 UPSTREAM\_ERROR、426 UPGRADE\_REQUIRED（common） |
| T2 listTaskLists | 200 | 503 UNAVAILABLE、403 SCOPE\_MISSING（common） |
| T3 createTask | 201（全項目、title だけ） | 400 INVALID\_ARGUMENT、404 NOT\_FOUND、429 RATE\_LIMITED |
| T4 updateTask | 200（期限を消す、完了、取消、まとめて戻す） | 400 INVALID\_ARGUMENT、404 NOT\_FOUND |
| T5 moveTask | 200（別のリストへ、並べ替え） | 400 MOVE\_NOT\_ALLOWED、404 NOT\_FOUND |
| T6 deleteTask | 204（削除、既に消えていた） | 500 INTERNAL |
| （初版では返さない） | — | 412 CONFLICT（common） |

## 構文チェック

```bash
cd api
REDOCLY_TELEMETRY=off npx @redocly/cli@2.97.0 lint
```

Redocly CLI の版は 2026-12-19 に npm で確かめた最新の安定版（2.97.0）で、CI（[.github/workflows/bff.yml](../.github/workflows/bff.yml)、I7）も同じ版を使います。版を上げるときは、このファイル、redocly.yaml、bff.yml の3か所をそろえます。

## 変えるときの決まり

- 契約は Pull Request で変え、openapi.yaml の差分をレビューします。JSON 例も同じ PR で直します。
- 項目の追加は互換ありとして同じ /api/v1 で行います。名前の変更・削除・意味の変更は /api/v2 にします。
- 契約の中身（api-contract.md の D1〜D13）を変える必要が出たら、PR の中で決めずに仕様Issueと文書に戻して本人に聞きます。
