# mobile/shared — 共通ビルド（KMP）

Android アプリが使う Model 層です。画面を知らないもの（モデル、並べ分け、BFF との通信、Repository）だけを置きます。設計の正は [../docs/design.md](../docs/design.md) です。

今は `:model` にタスクのモデルと並べ分け（M2）、`:network` に BFF との通信（M3）があります。`:data` は骨組みの段階で、中身は M4（[../docs/implementation-prep.md](../docs/implementation-prep.md)）で作ります。

## 中の作り

```mermaid
flowchart LR
  app["mobile/android<br/>（これから作る）"]
  subgraph shared["mobile/shared"]
    data[":data<br/>Repository（M4）"]
    network[":network<br/>BFF との通信（M3）"]
    model[":model<br/>モデル・並べ分け（M2）"]
  end
  logic["mobile/build-logic<br/>todo.kmp.library"]
  catalog["mobile/gradle/<br/>libs.versions.toml"]
  app -.-> data
  data --> network --> model
  data --> model
  logic -. "3モジュールの設定" .-> shared
  catalog -. "版" .-> logic
  classDef now stroke:#3b82f6,stroke-width:3px
  classDef later stroke:#888888,stroke-width:2px,stroke-dasharray:5 5
  class data,network,model,logic,catalog now
  class app later
```

青い枠は今あるもの、灰色の点線の枠はこれから作るものです。

| 項目 | 中身 |
| --- | --- |
| group とパッケージ | `com.argama147.todo.shared`。android 側は `com.argama147.todo.shared:data` で取り込む |
| ターゲット | Android（minSdk 28）と jvm。jvm はテストを速く回すためのもので、アプリには使わない |
| テスト | 共通のテストは `commonTest` に置き、jvm で実行する。`api/fixtures/` のファイルを読むテストだけは `jvmTest` に置く |

## 使い方

JDK 21 と Android SDK が要ります。SDK の場所は `ANDROID_HOME` か、このフォルダの `local.properties` で渡します。

```bash
cd mobile/shared
./gradlew build     # Android と jvm のビルド、テスト
./gradlew jvmTest   # テストだけ
```

## 並べ分けの使い方

`TaskCategorizer`（`:model`）に、BFF から受け取ったリストとタスクを渡します。並び順の決まりは [design.md の「並べ分けの決まり」](../docs/design.md#並べ分けの決まり)にあります。

```kotlin
val timeZone = TimeZoneContext.System.currentTimeZone()
val today = Clock.System.todayIn(timeZone)

val dueGroups = TaskCategorizer.groupByDue(lists, tasks, today, timeZone)   // 期限別の9区分
val listGroups = TaskCategorizer.groupByList(lists, tasks)                  // リスト別
```

| 使うもの | 中身 |
| --- | --- |
| `DueGroup.category` / `tasks` / `count` | 区分、並べたタスク、タブの件数 |
| `ListGroup.activeTasks` | 未完了のタスク。`ListedTask.depth` が字下げの深さ |
| `ListGroup.completedTasks` / `count` | 完了したタスク、タブの件数（未完了だけ） |

## BFF との通信の使い方

`BffApi`（`:network`）を、HTTP エンジンとトークンの保存先を渡して1つだけ作ります。401 のときの更新などの決まりは [design.md の「BFF との通信の決まり」](../docs/design.md#bff-との通信の決まり)にあります。

```kotlin
val api = BffApi(
    engine = OkHttp.create(),                                       // Android 側で用意する
    config = BffConfig(baseUrl = "https://…", appVersion = "1.0.0+1"),
    tokenProvider = encryptedTokenStore,                            // AuthTokenProvider の実装
)

val snapshot = api.getSnapshot(completedMin = startOfToday)
val tasks = snapshot.tasks.map { it.toModel() }

api.updateTask(listId, taskId, UpdateTaskRequest(due = FieldChange.To(null)))   // 期限を消す。ほかは変えない
```

| 使うもの | 中身 |
| --- | --- |
| `BffApi` | A1 サインイン、A3 サインアウト、T1〜T6。A2（更新）は中で呼ぶ |
| `AuthTokenProvider` | トークンの保存先。`load`・`save`・`clear` を Android 側で実装する |
| `AppException.error` | 失敗の理由（`AppError`）。`isRetryable` で、そのままやり直せるかが分かる |

`api/fixtures/` に JSON 例を足すと、`FixtureContractTest` がそのまま照合の対象にします。

## CI

PR と main への push で、[モバイル CI](../../.github/workflows/mobile.yml) が同じ `./gradlew build` を動かします。

```mermaid
flowchart LR
  ev["PR・main への push"] --> ch{"共通ビルド・api/ の<br/>変更があるか"}
  ch -->|"ある"| b["Gradle Wrapper の確認<br/>→ ./gradlew build"]
  ch -->|"ない・文書だけ"| skip["飛ばす"]
  b & skip --> res["モバイル CI 結果"]
```

テストが落ちたときは、実行結果のページの Artifacts にある `shared-test-reports` に、テストの詳しい結果（HTML）が7日間残ります。

変わっていないテストは、Gradle のビルドキャッシュから前の結果を使います。`api/fixtures/` のようにモジュールの外のファイルを読むテストを足すときは、そのフォルダをテストのタスクの入力（`inputs.dir`）に書きます。書かないと、例だけを変えたときに前の結果が使われ、ずれに気づけません。

## 知っておくこと

Android のビルドには Google Maven（dl.google.com）への接続が要ります。つながらない環境では、プラグインを取得できないので jvm のテストも動きません。

ビルドのたびに「android host tests are not enabled」という警告が3つ出ます。共通のテストは jvm だけで実行する設計なので、そのままで問題ありません。
