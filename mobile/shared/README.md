# mobile/shared — 共通ビルド（KMP）

Android アプリが使う Model 層です。画面を知らないもの（モデル、並べ分け、BFF との通信、Repository）だけを置きます。設計の正は [../docs/design.md](../docs/design.md) です。

今は骨組みの段階で、各モジュールには依存とプラグインがつながっていることを確かめる最小のコードとテストだけがあります。中身は M2〜M4（[../docs/implementation-prep.md](../docs/implementation-prep.md)）で作ります。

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
| テスト | 共通のテストは `commonTest` に置き、jvm で実行する |

## 使い方

JDK 21 と Android SDK が要ります。SDK の場所は `ANDROID_HOME` か、このフォルダの `local.properties` で渡します。

```bash
cd mobile/shared
./gradlew build     # Android と jvm のビルド、テスト
./gradlew jvmTest   # テストだけ
```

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
<!-- 一時 -->
