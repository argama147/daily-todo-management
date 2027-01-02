# mobile/android — Android アプリ

「今日のタスク」の Android アプリです。画面（Compose）、ViewModel、Hilt での組み立て、Google の認可、通知を受け持ちます。設計の正は [../docs/design.md](../docs/design.md) です。

今あるのは一覧画面（[../docs/tasks-screen.md](../docs/tasks-screen.md)）と、カードをタップして開く詳細画面です（[../docs/taskdetail-screen.md](../docs/taskdetail-screen.md)。U1 まで）。サインインができるまでは BFF につながず、`:core:di` の `SampleBffApi` が返す架空のタスクで動きます。

## 中の作り

```mermaid
flowchart TD
  app[":app<br/>起動、画面の切り替え"]
  subgraph feature["feature"]
    t["tasks<br/>一覧画面"]
    f["signin・taskdetail<br/>settings・history"]
  end
  subgraph core["core"]
    ds[":core:designsystem<br/>テーマと部品"]
    di[":core:di<br/>Hilt モジュール"]
    noti[":core:notification<br/>毎日の通知"]
    auth[":core:auth<br/>Google 認可、トークンの保管"]
    test[":core:testing<br/>テスト用のフェイク"]
  end
  subgraph shared["mobile/shared"]
    data[":data"]
    network[":network"]
  end
  app --> t & f & ds & di & noti
  t & f --> ds & data
  t & f -. "テストだけ" .-> test
  di --> auth & data & network
  noti --> data
  auth --> network
  test --> data
  classDef now stroke:#3b82f6,stroke-width:3px
  classDef later stroke:#888888,stroke-width:2px,stroke-dasharray:5 5
  class app,t,ds,di,test,data,network now
  class f,noti,auth later
```

青い枠はコードがあるもの、灰色の点線の枠は依存だけをつないだ空のモジュールです。

| 項目 | 中身 |
| --- | --- |
| applicationId | `com.argama147.todaytodo`。Google Play で公開した後は変えられない |
| パッケージ | `com.argama147.todaytodo` の下に、モジュールの場所をそのまま付ける（`:core:auth` は `com.argama147.todaytodo.core.auth`） |
| 対応する端末 | Android 9（API 28）以上。最初の版はスマホ縦だけ |
| 共通ビルド | `com.argama147.todo.shared:data` のように書くと、`../shared` のモジュールに置き換わる |

## 使い方

JDK 21 と Android SDK が要ります。Android Studio では、この `mobile/android` フォルダを開きます。

```bash
cd mobile/android
./gradlew build               # 全モジュールのビルド、Lint、テスト、書式と静的解析
./gradlew ktlintFormat        # 書式を直す
./gradlew testDebugUnitTest           # テストだけ
./gradlew verifyRoborazziDebug        # スクリーンショットを基準画像と比べる
./gradlew recordRoborazziDebug        # 基準画像を作り直す
./gradlew :app:installDebug   # つないだ端末にデバッグ版を入れる
```

## PR のブランチをスマホで試す

Draft の PR を、マージの前にスマホで試すときの手順です（[docs/WORKFLOW.md の 3-6](../../docs/WORKFLOW.md)、2027-01-02 本人が決定）。PR のブランチを、いつもの作業フォルダとは別のフォルダ（git worktree）に出して入れるので、いつものフォルダに作業中の変更があってもそのままで構いません。ブランチ名は Claude Duet がチャットで伝えます（PR 画面の上にも出ています）。

```mermaid
flowchart LR
  A["別のフォルダに<br/>PR のブランチを出す"] --> B["スマホを USB でつなぐ"]
  B --> C[":app:installDebug で入れる"]
  C --> D["試して、結果をチャットで伝える"]
  D --> E["別のフォルダを消す"]
```

```bash
cd ~/<いつもの作業フォルダ>/daily-todo-management
git fetch origin <ブランチ名>
git worktree add --detach ../todo-pr FETCH_HEAD   # いま取ってきたブランチの中身
cd ../todo-pr/mobile/android
export ANDROID_HOME="$HOME/Library/Android/sdk"   # local.properties は Git に入っていないので、SDK の場所をここで渡す
"$ANDROID_HOME/platform-tools/adb" devices      # スマホが device と出るか
./gradlew :app:installDebug

# 試し終わったら
cd ../../../daily-todo-management
git worktree remove ../todo-pr
```

| こんなとき | すること |
| --- | --- |
| `adb devices` にスマホが出ない | スマホの開発者向けオプションで USB デバッグを入れ、つないだときに出る許可を押す |
| SDK が見つからないと出る | `ANDROID_HOME` を、Android Studio の Settings → Android SDK に出ている場所にする |
| 署名が違うので入れられないと出る | 別の Mac や CI で作ったアプリが入っている。スマホからアプリを消してから入れ直す（アプリのデータも消える） |
| Google ログインが通らない | この Mac のデバッグ用の鍵の SHA-1 が、Google Cloud の Android クライアントに入っているか確かめる（[../docs/implementation-prep.md](../docs/implementation-prep.md) の H1 の 3） |
| 試している間に直しが push された | `../todo-pr` で `git fetch origin <ブランチ名> && git checkout --detach FETCH_HEAD` をしてから、もう一度 `installDebug` |

- Android Studio で試すときは、`../todo-pr/mobile/android` のフォルダを開き、`app` を選んで Run します。
- CI（`mobile.yml`）はデバッグ版をビルドしていますが APK を残していないので、スマホに入れる方法は今はこの手順だけです。
- この手順は 2027-01-02 に、`settings.gradle.kts`（`:app` と `../shared`・`../build-logic` の取り込み）と上の「使い方」から書きました。`installDebug` は動かしていません。

## モジュールの設定

設定は [../build-logic](../build-logic) の convention plugin にまとめ、各モジュールには依存だけを書きます。

| plugin | 使う場所 | まとめていること |
| --- | --- | --- |
| `todo.kotlin.lint` | 全モジュール（下の `application` と `library` が付ける） | ktlint と detekt |
| `todo.android.application` | app | SDK と Java の版、Compose、Hilt |
| `todo.android.library` | core | SDK と Java の版、namespace |
| `todo.android.feature` | feature | `todo.android.library` と `todo.android.junit5` に加えて、Compose、Hilt、lifecycle、Navigation 3、designsystem と共通ビルドの `:data` |
| `todo.android.junit5` | テストを書くモジュール | JUnit 5、Turbine、Coroutines のテスト部品 |
| `todo.android.screenshot` | スクリーンショットのテストを書くモジュール | `todo.android.junit5` に加えて、Roborazzi、Robolectric、JUnit 4 |

core のモジュールでテストを書くときは、`todo.android.library` の下に `todo.android.junit5` を足します。

## テーマ

画面は必ず `TodoTheme`（`:core:designsystem`）の中に置き、色は `MaterialTheme.colorScheme` から取ります。

| 端末 | 配色 |
| --- | --- |
| Android 12 以上 | 端末の壁紙から作った配色（Material You） |
| Android 11 以前 | Web版のアイコンの緑から作った配色（`Color.kt`） |

ライトとダークは、どちらも端末の設定に合わせて切り替わります。`TodoTheme(dynamicColor = false)` にすると、どの端末でも緑の配色になります。端末で見た目が変わらないので、スクリーンショットのテストで使います。

## テスト

```mermaid
flowchart LR
  vm["ViewModel のテスト<br/>JUnit 5・Turbine"] --> fake[":core:testing<br/>フェイクの Repository<br/>MainDispatcherExtension"]
  shot["スクリーンショットのテスト<br/>JUnit 4・Roborazzi"] --> robo["Robolectric<br/>JVM の上で画面を描く"]
  robo --> cmp{"基準画像と同じ？"}
  cmp -- "同じ" --> ok["成功"]
  cmp -- "違う" --> ng["失敗<br/>差分画像を build/outputs/roborazzi に出す"]
```

| テスト | 見本 | plugin |
| --- | --- | --- |
| ViewModel、フェイク | `:core:testing` の `FakeTaskRepositoryTest` | `todo.android.junit5`（feature には付いている） |
| 画面の見た目 | `:core:designsystem` の `TodoThemeScreenshotTest` | `todo.android.screenshot` を足す |
| 指の動きや時間で決まる画面の動き | `:feature:tasks` の `ListPageTest`、`MessageEffectTest` | `todo.android.screenshot` に加えて、`ui-test-junit4` と `ui-test-manifest` を足す |

`@Test` は、ViewModel のテストでは `org.junit.jupiter.api.Test`、画面のテストでは `org.junit.Test` です。Robolectric の安定版が JUnit 5 に対応していないためで、取り違えると正しく動きません。

### ViewModel のテスト

```kotlin
class TasksViewModelTest {
    @JvmField
    @RegisterExtension
    val mainDispatcher = MainDispatcherExtension()                       // viewModelScope をテストの仮想時間で動かす

    private val repository = FakeTaskRepository(testSnapshot(testTask("milk")))

    @Test
    fun … = runTest {
        repository.failure = AppError.Network                            // 失敗させる
        …
        assertEquals(listOf(TaskCall.Refresh), repository.calls)         // 呼ばれた操作
    }
}
```

フェイクの削除は、`undoDelete` か `sendPendingDeletes` を呼ぶまで待ちます。設定は `FakeSettingsRepository` を使います。

### スクリーンショットのテスト

```kotlin
@RunWith(RobolectricTestRunner::class)
class TasksScreenshotTest {
    @Test
    fun light() = captureRoboImage("tasks_light.png") {
        TodoTheme(darkTheme = false, dynamicColor = false) { TasksScreen(…) }
    }
}
```

1. テストを書き、`./gradlew recordRoborazziDebug` で基準画像を作る
2. `src/test/screenshots/` にできた画像を見て、思ったとおりならコミットする
3. 見た目をわざと変えたときは、もう一度作り直してコミットする

端末の大きさ、言語、Android の版は [../config/robolectric/robolectric.properties](../config/robolectric/robolectric.properties) で決めています。今の基準画像は GitHub Actions（Linux）で作りました。初めて動かすときは、Robolectric が Android の部品を Maven Central から取るので時間がかかります。

## CI

PR と main への push で、[モバイル CI](../../.github/workflows/mobile.yml) が同じ `./gradlew build` を動かします。

```mermaid
flowchart LR
  ev["PR・main への push"] --> ch{"アプリか、アプリが使う<br/>ファイルの変更があるか"}
  ch -->|"ある"| b["./gradlew build<br/>ビルド、テスト、Lint、<br/>ktlint、detekt、照合"]
  ch -->|"ない・文書だけ"| skip["飛ばす"]
  b & skip --> res["モバイル CI 結果"]
  b -->|"見た目が違う"| cm["差分画像を<br/>PR のコメントに出す"]
```

| 変わったファイル | 共通ビルド | アプリ |
| --- | --- | --- |
| `mobile/shared/`、`mobile/build-logic/`、`mobile/gradle/`、`mobile/config/`、`mobile/.editorconfig`、`mobile.yml` | 動く | 動く |
| `mobile/android/` | 飛ばす | 動く |
| `api/` | 動く | 飛ばす |
| Web版、BFF、文書（`.md`）だけ | 飛ばす | 飛ばす |

- **続けて push したとき**: PR では前の実行を取り消し、新しいものだけ動かします。main では取り消さず、マージごとに最後まで動かします
- **差分画像のコメント**: PR に1つだけ書き、push のたびに書き換えます。直ると「差分はなくなりました」に変わります。画像はブランチではなく、PR ごとの専用の ref（`refs/screenshot-diffs/pr-番号`）に置くので、ブランチの一覧には出ません
- **落ちたとき**: 実行結果のページの Artifacts にある `android-reports` に、テスト・Lint・ktlint・detekt の詳しい結果が7日間残ります
