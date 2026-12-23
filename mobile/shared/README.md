# mobile/shared — 共通ビルド（KMP）

Android アプリが使う Model 層です。画面を知らないもの（モデル、並べ分け、BFF との通信、Repository）だけを置きます。設計の正は [../docs/design.md](../docs/design.md) です。

今は `:model` にタスクのモデルと並べ分け（M2）、フィルターセット・通知・操作履歴の計算（M5）、`:network` に BFF との通信（M3）、`:data` に一覧の保存と更新（M4）があります。

## 中の作り

```mermaid
flowchart LR
  app["mobile/android<br/>（これから作る）"]
  subgraph shared["mobile/shared"]
    data[":data<br/>一覧の保存と更新（M4）"]
    network[":network<br/>BFF との通信（M3）"]
    model[":model<br/>モデル・並べ分け（M2）<br/>フィルターセット・通知・<br/>操作履歴の計算（M5）"]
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

val shownLists = filterSets.selected.filter(lists)                           // 選択中のフィルターセットで絞る

val dueGroups = TaskCategorizer.groupByDue(shownLists, tasks, today, timeZone)   // 期限別の9区分
val listGroups = TaskCategorizer.groupByList(shownLists, tasks, sortOrders)      // リスト別。sortOrders はリストごとの並び順
```

| 使うもの | 中身 |
| --- | --- |
| `DueGroup.category` / `tasks` / `count` | 区分、並べたタスク、タブの件数 |
| `ListGroup.sortOrder` | 手動順か期限順。長押しでの並べ替えは手動順のときだけ |
| `ListGroup.activeTasks` | 未完了のタスク。`ListedTask.depth` が字下げの深さ |
| `ListGroup.completedTasks` / `count` | 完了したタスク、タブの件数（未完了だけ） |

## フィルターセットと通知の使い方

決まりは [design.md の「フィルターセットと通知の決まり」](../docs/design.md#フィルターセットと通知の決まり)にあります。

```kotlin
val home = TaskFilterSet.create("家", lists)                       // 今あるリストはすべてオン
    .withLists(listOf(workListId), included = false)
val filterSets = TaskFilterSets().add(home).select(home.id)        // 最初は ALL だけ

// 毎日の通知。1件が1つの通知チャンネルに当たる
DueNotifications.of(lists, tasks, filterSets.selected, today, timeZone).forEach { … }
```

| 使うもの | 中身 |
| --- | --- |
| `TaskFilterSets` | すべてのセットと選択中のもの。変えると新しい値が返るので、それを端末に保存する |
| `TaskFilterSet.isValidName` | 名前の入力欄の確認に使う。合わない名前を `create`・`renamed` に渡すと例外になる |
| `DueNotification` | 区分、件数、先頭5件のタイトル、タップで開くタブ |

## 操作履歴の使い方

決まりは [design.md の「操作履歴と取り消しの決まり」](../docs/design.md#操作履歴と取り消しの決まり)にあります。

```kotlin
// 操作が成功したら残す。値が変わらない変更と並べ替えは null になる
TaskOperation.of(before, edit)?.let { history = history.add(TaskHistoryItem.of(before, it, clock.now())) }

when (val plan = item.planUndo(snapshot.lists, snapshot.tasks)) {
    is UndoPlan.Edit -> repository.editTask(item.taskId, plan.edit)
    is UndoPlan.Move -> repository.moveTask(item.taskId, plan.previousId, plan.destinationListId)
    UndoPlan.AlreadyUndone -> …                                    // 送らずに history.remove(item.id)
    UndoPlan.TargetMissing, UndoPlan.NotUndoable -> …              // 戻せないと知らせる
}
```

| 使うもの | 中身 |
| --- | --- |
| `TaskOperation.of` / `ofMove` | 1項目の変更と、別のリストへの移動から、履歴に残す操作を作る。操作する前のタスクを渡す |
| `TaskOperation.canUndo` | 取り消しのボタンを出すか。追加と削除は false |
| `TaskHistory` | 最新20件。変えると新しい値が返るので、それを端末に保存する |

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

## 一覧の保存と更新の使い方

`TaskRepository`（`:data`）を、アプリの中で1つだけ作ります。操作はすぐ `snapshot` に反映され、失敗したら元に戻ります。決まりは [design.md の「一覧の保存と更新の決まり」](../docs/design.md#一覧の保存と更新の決まり)にあります。

```kotlin
val repository = TaskRepository(
    api = api,
    cacheFilePath = File(context.noBackupFilesDir, "tasks.preferences_pb").path,
    scope = applicationScope,                                       // Dispatchers.IO と SupervisorJob
)

repository.snapshot.collect { snapshot -> … }                       // 最初は前回の一覧。null はまだ何もない
repository.refresh()

repository.editTask(taskId, TaskEdit.Completion(true)).onFailure { … }   // もう元に戻っている。知らせるだけ
```

| 使うもの | 中身 |
| --- | --- |
| `TaskSnapshot.tasks` / `lists` | `TaskCategorizer` にそのまま渡す |
| `TaskSnapshot.savingTaskIds` | 応答を待っているタスク |
| `TaskSnapshot.undoableDeletes` | 取り消せる削除。ここにある間だけ「元に戻す」を出し、押されたら `undoDelete` を呼ぶ |
| `sendPendingDeletes` → `BffApi.signOut` → `clear` | サインアウトの順番。`clear` はサインインの直前にも必ず呼ぶ |

`:network` は公開していないので、`BffApi` を作るモジュール（`:core:di`）は `:network` にも依存させます。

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
