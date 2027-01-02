# 今日のタスク モバイル版 全体設計（モジュール構成案）

> Claude Doc「今日のタスク モバイル版 全体設計（モジュール構成案）」から 2026-12-17 に移した版です。これからはこのファイルを正にして、変更は Pull Request で行います。

モバイル版は「KMPの共通ビルド（Model層だけ）」と「Androidネイティブのビルド（ViewModel＋Compose＋Hilt）」の2つのGradleビルドに分け、どちらもCloudflare上のBFFだけを相手にする構成を提案します。Google Tasks APIを直接呼ぶのはBFFだけです。BFFはリストと未整列のタスクを返し、期限別・リスト別の並べ分けと通知の区分決めは共通ビルドで行います。

## 前提と決定事項

これまでに決めた方針を、この設計の前提として置きます。下半分は [仕様差分](spec.md) の質問Q1〜Q23（2026-12-15に決定）のうち、設計に効くものです。

| 項目 | 決定内容 |
| --- | --- |
| 対象 | Web版に加えてAndroid版を作る（iOSは当面対象外） |
| サーバー | VercelからCloudflareへ移行。小規模の商用スタートを無料枠で始めるため |
| トークン | GoogleのトークンはBFFがサーバー側で保管する（BFF方式） |
| Web | Next.jsの静的出力（SSRなし）。APIはBFFへ寄せる |
| KMPの範囲 | 共通ロジックとしてModel層のみ。Compose Multiplatformは使わない |
| Android UI | Androidネイティブのプロジェクトで ViewModel＋Jetpack Compose＋Hilt |
| プロジェクト分割 | KMPに依存するプロジェクトと依存しないプロジェクトを分ける |
| 収益 | 当面は無料のみ |
| 進め方 | 計画が固まってから実装を始める。2026-12-25 に実装フェーズへ入った（[process.md](process.md)） |
| 対象端末 | Android 9（API 28）以上。最初の版はスマホ縦の画面だけで、画面の作りは WindowSizeClass で切り替えられる形にする（Q3・Q10・Q20） |
| 並べ分けの場所 | BFFはリストと未整列のタスクを返し、期限別・リスト別の並べ分けは共有モデル（KMP）で行う（Q11） |
| 期限とタイムゾーン | 期限は日付だけ。区分は端末のタイムゾーンで決める（Q1・Q2） |
| 表示方式 | 期限別とリスト別を切り替える。前回の表示とタブを覚え、リスト別の既定は手動順。切り替えはまずモバイル版だけ（Q12〜Q14） |
| 通知 | 区分ごとに1件、全区分で1つの時刻に毎日1回。チャンネルは期限切れ・本日・明日・明後日・一週間・一週間より先の6つ。対象は選択中のフィルターセットのリストだけで、期限切れは何日前のものでも数える（Q15〜Q18） |
| カードの操作 | タップで詳細ダイアログ（スマホは全画面）、項目ごとに確定したらすぐ保存。長押しはリスト別の手動順のときだけ並べ替え（Q19〜Q21） |
| 削除とリスト移動 | 削除の直後に数秒だけ Snackbar で取り消せ、その間は API を呼ばない。操作履歴は今まで通り端末に残す。リスト移動は tasks.move（Q8・Q9） |
| タブの件数 | ドット＋数値、最大は99+。0件は何も出さず、期限切れだけ赤（Q22・Q23） |
| 最初の版の追加機能 | キャッシュ表示、共有から追加、ダークテーマ（Q7） |
| 設定 | 最初は端末ごとに保存し、BFFのデータ保存先が決まったらBFFで同期する（Q5） |

## 現状のWeb版

今のWeb版は、Next.js 16（App Router）のRoute Handlerがすでに「Googleを隠すBFF」の役割を果たしています。モバイル版は、このAPIの形をほぼそのまま引き継げます。読んだのは main ブランチの最新コミット（PR #158 のマージ、2026-07-22）です。

### 構成

| 部分 | 中身 |
| --- | --- |
| 認証 | NextAuth v5 beta＋Google OAuth。スコープは openid / email / profile / tasks。access\_type=offline と prompt=consent でrefresh\_tokenを取得 |
| セッション | DBなしのJWT。Googleのaccess\_token・refresh\_tokenを暗号化Cookieに入れ、jwtコールバックで期限60秒前に更新 |
| API | src/app/api/tasks/route.ts（GET・POST・PATCH・DELETE）と src/app/api/tasks/lists/route.ts（GET） |
| Google呼び出し | googleapis SDK。tasklists.list のあと、リストごとに tasks.list を「未完了」と「完了込み」の2セット並列で呼ぶ（1＋2N回） |
| Chrome拡張対応 | src/proxy.ts で許可した拡張IDのオリジンにCORSを返し、本番Cookieを SameSite=None にしている |
| UI | TaskList.tsx（約2,200行）にタブ・楽観的更新・各操作が集約。モーダル類は components/ 配下 |
| 端末内保存 | 表示設定とフィルターセットは localStorage（src/lib/settings.ts）。操作履歴は最新20件を localStorage（src/lib/taskHistory.ts） |

### 機能

- 9つのタブ: 期限切れ・今日・今日完了・明日・明後日・1週間以内・1か月以内・長期・期限なし
- タスクの追加・編集（タイトル・メモ・期限）・完了／完了取消・削除・リスト移動
- 楽観的更新と、失敗時のロールバック、成功後の再取得による同期
- 表示するタブとリストの設定、名前付きフィルターセット（ALLが既定）
- 設定のQRコード共有（Base64エンコードしたURL）
- 操作履歴20件とUndo（作成と削除はUndo不可）
- 日付が変わったら再取得（1分ごとと、タブが前面に戻ったとき）

### Google Tasks APIの使い方

- due は「UTC午前0時固定の日付」なので、dueMin・dueMax は使わず、全件取得してからJSTの YYYY-MM-DD 文字列で比較している
- 今日完了の判定は completed（実際の完了時刻）をJSTに変換して比較。完了タスクを取るには showCompleted と showHidden の両方が必要
- リスト移動は新しいリストへ insert してから元を delete している（タスクIDが変わる）。tasks.move の destinationTasklist に変え、Web版も合わせる（Q9）
- 繰り返し情報はAPIから取れない
- 1回の取得は最大100件（maxResults=100）で、ページングはしていない

### データモデル

GET /api/tasks はサーバー側で分類済みのJSONを返します。

```
Task = { id, title, due, status, listId, listTitle, notes? }
CategorizedTasks = {
  todayTasks, expiredTasks, completedTasks,
  tomorrowTasks, dayAfterTomorrowTasks,
  futureTasks: { withinWeek, withinMonth, longTerm, noDeadline }
}
PATCH body = { taskId, listId, status?, due?, title?, notes?, newListId? }
```

### 読めなかった部分と注意点

- CLAUDE.md が参照する ../common/.claude/rules/（tech-react・tech-nextauth・tech-datetime など）はリポジトリの外にあり、読めていません
- 各UIコンポーネントの細部（TaskList.tsx の全分岐、SettingsModal.tsx）は流し読みで、機能一覧はREADME・SPEC・lib層・APIから組み立てています
- SPEC.md と README の機能一覧は初期版のままで、実装（9タブ・編集・履歴など）より古い内容です
- 本番のCloudflare移行先（Workersのコードなど）はまだリポジトリにありません

## 全体アーキテクチャ

Android アプリは Web や Chrome 拡張と同じ BFF を使い、Google には直接つながりません。

```mermaid
flowchart LR
  subgraph clients["クライアント"]
    web["Web版<br/>Next.js 静的出力"]
    ext["Chrome拡張"]
    app["Androidアプリ<br/>android ビルド ＋ shared ビルド（KMP）"]
  end
  bff["BFF<br/>Cloudflare Workers ＋ Hono"]
  store[("D1<br/>Google の refresh_token（暗号化）<br/>セッション")]
  google["Google Tasks API"]
  web -- "/api/tasks（Cookie、当面）" --> bff
  ext -- "/api/tasks" --> bff
  app -- "/api/v1（Bearer）" --> bff
  bff --- store
  bff --> google
```

どのクライアントも BFF だけを通して Google Tasks に触れます。

Android アプリの中では、画面側の android ビルドが KMP の shared ビルドを呼び、BFF と通信するのは shared ビルドだけです。BFF がモバイルに返すのはリストと未整列のタスクで、期限別・リスト別の並べ分けと通知の区分決めは shared ビルドが行います。Web 版は当面、BFF が分類した JSON を使い続けます。Google の認可だけは Play services の SDK が必要なので android ビルド（core/auth）が行い、受け取った認可コードを BFF に渡します。

## KMP共通ビルドの責務

KMP側には「画面を知らないもの」だけを置きます。ドメインモデル、BFFとの通信、Repository、端末内の設定と履歴の保存までが共通で、ViewModelより上とプラットフォームSDKに触る部分はAndroid側です。

### ターゲット

- androidTarget と jvm の2つ。jvm はユニットテストを速く回すためのもので、アプリには使いません
- iOS は有効にしませんが、commonMain に expect/actual を作らない書き方にして、後から iosArm64 などを足すだけで済む形にします
- Android ターゲットは AGP の KMP 向けプラグイン（com.android.kotlin.multiplatform.library）で構成します

### モジュールごとの中身

| モジュール | 置くもの | 主な依存 |
| --- | --- | --- |
| :shared:model | Task、TaskList、TaskId などの値クラス、TaskStatus、DueCategory（期限切れ・本日・明日・明後日・一週間・一週間より先などの期限別の区分）、ViewMode（期限別・リスト別）、AppSettings、TaskFilterSet、NotificationSettings、TaskHistoryItem と TaskOperation（sealed）、AppError（sealed）。純粋関数として、期限別の並べ分け（TaskCategorizer、今日の日付と端末のタイムゾーンを引数で受ける）、リスト別の並べ（手動順・期限順）、フィルターセットの適用、区分ごとの件数、通知の対象と内容の計算、Undo可否と逆操作の計算 | kotlinx-datetime、kotlinx-serialization（端末に保存する設定と一覧のJSON化だけ） |
| :shared:network | BFF契約のDTO（@Serializable）、BffApi インタフェースと Ktor 実装（リストと未整列タスクの取得、追加・更新・削除・tasks.move による移動・並べ替え）、AuthTokenProvider インタフェース、accessToken の付与と更新、HTTPエラーから AppError への変換、DTOからモデルへの変換関数 | Ktor client core（エンジンは呼び出し側から渡す）、ContentNegotiation、Auth（Bearer） |
| :shared:data | TaskRepository、TaskListRepository、SettingsRepository、HistoryRepository のインタフェースと実装（モデルへの変換は :shared:network の関数を呼ぶ）、楽観的更新とロールバック、削除の保留と取り消し、前回取得した一覧のキャッシュ | :shared:model、:shared:network、Coroutines、DataStore（KMP版、Preferences） |

### 決めたこと

- **並べ分けは共通側が正**: BFF はリストと未整列のタスクを返し、期限別・リスト別の並べ分け、タブの件数、通知の区分決めはすべて :shared:model の同じ関数で行います。Web 版は当面 BFF が分類した JSON を使い続けるので、BFF にはモバイル用の未整列の取得を足します
- **区分は端末のタイムゾーンで決める**: TaskCategorizer は今日の日付とタイムゾーンを引数で受け、Android 側が端末の値を渡します。期限は日付だけなので、Google の due（UTC 午前0時）は日付として読みます
- **楽観的更新はRepositoryに置く**: TaskRepository が StateFlow\<TaskSnapshot>（リストと未整列のタスク）を唯一の状態として持ち、操作時に先に書き換え、BFFが失敗したら戻し、成功したら再取得します。ViewModel は購読して、表示方式に合わせて並べ分けた結果を受け取るだけになり、jvm のテストで挙動を確かめられます
- **削除は数秒保留してから呼ぶ**: 削除すると Repository が一覧からすぐ外し、取り消しの猶予（5秒）が過ぎてから BFF を呼びます。猶予中に取り消せば何も送りません。操作履歴には今まで通り残します
- **起動時はキャッシュを先に出す**: 前回取得した一覧を JSON で丸ごと DataStore に保存しておき（N6）、起動直後はそれを表示してから取得し直して上書きします
- **Repositoryは中断関数とFlowで公開**: 一回きりの操作は suspend fun が Result\<T> を返し、一覧は Flow で流します。失敗は AppException が運ぶ AppError（sealed）で、ViewModel は when で網羅的に扱えます
- **トークンは共通側で持たない**: 共通側は AuthTokenProvider（読む・保存する・消す）だけを知り、実体の保管はAndroid側が実装します。401 のときの更新（A2）と、同時に1回だけにする順番の管理は共通側が行います
- **HTTPエンジンは注入**: commonMain は ktor-client-core だけに依存し、OkHttp エンジンは Android 側で渡します。iOS を足すときは Darwin エンジンを渡すだけです
- **設定と履歴はDataStoreに保存**: 表示設定、フィルターセット、リスト別の並び順、前回の表示方式とタブ、通知の時刻、操作履歴を、Web の localStorage と近い JSON 形式で保存します。操作履歴は一覧と同じファイル、設定は別のファイルに置きます。最初は端末ごとの保存で、BFF の保存先が決まったら同期に切り替えます。DataStore のファイルパスは生成関数の引数で受け取ります

### 並べ分けの決まり

並べ分けは :shared:model の TaskCategorizer にまとめ、リスト・未整列のタスク・今日の日付・端末のタイムゾーンを渡すと、タブの順に並んだ結果と件数を返します。

```mermaid
flowchart LR
  subgraph input["渡すもの"]
    lists["表示するリスト"]
    tasks["未整列のタスク"]
    env["今日の日付と<br/>端末のタイムゾーン"]
  end
  manual["リストごとに手動順へ<br/>親 → そのサブタスク → 次の親"]
  due["期限別 DueGroup<br/>9区分"]
  list["リスト別 ListGroup<br/>未完了と完了"]
  lists & tasks --> manual
  manual --> due
  manual --> list
  env --> due
```

| 項目 | 期限別 | リスト別 |
| --- | --- | --- |
| まとまり | 9区分。境は [api/fixtures/categorize/README.md](../../api/fixtures/categorize/README.md) のとおり | 渡したリストごと |
| 並び順 | 一週間・一ヶ月・一ヶ月以上は期限の昇順（同じ期限なら手動順）。ほかはリストの順と手動順 | 未完了はリストごとに選んだ手動順か期限順、完了は新しい順 |
| サブタスク | 親と関係なく、自分の期限の区分に入る | 親のすぐ下に置き、字下げの深さを付ける |
| 件数 | その区分のタスクの数 | 未完了の数（サブタスクも1件） |
| タスクがないとき | 空の区分を返す | 空のリストを返す |

- **手動順**: position を文字列のまま辞書順に比べます。比べられるのは同じ親の中だけです
- **期限順**（リスト別だけ）: 期限の早い順で、期限なしは最後です。同じ期限なら手動順にします。サブタスクは親の下に置いたまま、その中で期限の早い順にします。親の場所は親の期限で決まります
- **親だけ完了したとき**: 未完了のサブタスクは、字下げなしで残します。場所は、手動順なら親のあったところ、期限順なら自分の期限のところです
- **親が取得した範囲にないとき**: サブタスクは消さずに、字下げなしで出します。場所は、手動順ならそのリストの最後、期限順なら自分の期限のところです
- **リストの絞り込み**: 渡したリストのタスクだけを並べます。選択中のフィルターセットで絞ったリストを渡します
- **件数は数だけ**: 「99+」や0件のときに何も出さない扱い、色は画面側で決めます

### フィルターセットと通知の決まり

フィルターセットは「どのリストを出すか」だけを決め、期限別・リスト別の一覧と通知のどれにも同じものを使います。通知は期限別の並べ分けの結果から作るので、件数も順番もタブと同じになります。

```mermaid
flowchart LR
  lists["すべてのリスト"] --> set["選択中の<br/>TaskFilterSet"]
  set -- "絞ったリスト" --> cat["TaskCategorizer"]
  tasks["未整列のタスク"] --> cat
  cat --> tabs["タブと一覧"]
  cat -- "期限別" --> notif["DueNotifications<br/>区分ごとに1件"]
```

| フィルターセットの場面 | 動き |
| --- | --- |
| はじめ | ALL だけがある。ALL は消せない。リストごとのオン・オフと名前は変えられる |
| 新しく作った | 今あるリストはすべてオン。一覧の最後に足す |
| 後からリストができた | ALL だけ自動でオン。ほかのセットではオフ |
| 選択中のセットを消した | ALL に戻る |
| 名前 | 前後の空白を除いて1〜10文字 |

- **リストは ID で覚える**: Web 版は名前で覚えていますが、ID なら Google 側で名前を変えても選んだままになり、同じ名前のリストも区別できます。BFF での同期（Q5）で Web 版とそろえるときは、名前と ID の読み替えが要ります

| 通知の区分 | 中身になる期限別の区分 |
| --- | --- |
| 期限切れ・本日・明日・明後日・一週間 | 同じ名前の区分 |
| 一週間より先 | 一ヶ月と一ヶ月以上 |
| （通知しない） | 完了、期限なし |

- **1件の中身**: 件数と、先頭5件のタイトルです。0件の区分は返しません
- **タップで開くタブ**: その区分のタブです。「一週間より先」はタブが2つにまたがるので、タスクのある近いほうを開きます
- **区分を非表示にしても通知は変わらない**: 通知のオン・オフは端末の通知設定だけで決めます

### 操作履歴と取り消しの決まり

履歴の1件は「どのタスクの、どの項目を、何から何へ変えたか」です。取り消すときは、いまの一覧と見比べて、BFF に送る逆の操作を決めます。

```mermaid
flowchart TD
  item(["履歴の1件"]) --> kind{"追加か削除？"}
  kind -- はい --> no["取り消せない"]
  kind -- いいえ --> found{"タスクと、戻す先のリストが<br/>手元の一覧にある？"}
  found -- いいえ --> missing["戻せないと知らせる"]
  found -- はい --> back{"もう前の値に<br/>戻っている？"}
  back -- はい --> drop["何も送らず、履歴から外す"]
  back -- いいえ --> send["逆の操作を送る<br/>成功したら履歴から外す"]
```

| 操作 | 履歴 | 取り消し |
| --- | --- | --- |
| タイトル、メモ、期限の変更 | 項目ごとに1件。前と後の値を持つ | 前の値に戻す |
| 完了、完了の取消 | 残す | 逆にする |
| 別のリストへの移動 | 残す。前のリストと、すぐ上にあったタスクを持つ | 前のリストの、そのタスクの下に戻す |
| 追加、削除 | 残す | できない（W21） |
| 手動順の並べ替え | 残さない（2026-12-23 に決定） | もう一度ドラッグして戻す |

- **最新20件**: 新しいものを先頭に入れ、超えた分は古いものから消します
- **残すとき**: BFF が受け付けた操作だけを、TaskRepository が残します。失敗した操作、取り消した削除、値が変わらない変更は残しません
- **置き場所**: HistoryRepository は履歴の画面に見せる入口で、実体は TaskRepository と同じものです。履歴は一覧と同じファイルに置き、サインアウトの clear で一度に消します。タスクのタイトルやメモが入っているためです
- **取り消しに失敗したとき**: 履歴に残し、もう一度押せるようにします。応答を待つ間に続けて押されても、1件が消えたり、二重に戻ったりしません
- **取り消したこと**: 履歴に残さず、取り消した1件を外します
- **後から同じ項目を変えていたとき**: Web 版と同じく、その操作の前の値に戻します。後からの変更は上書きされます
- **移動を戻す場所**: 目印のタスクが元のリストにもうないときと、完了したタスクを戻すとき（Google の制限）は、先頭に戻します。サブタスクは元の親のすぐ下に、字下げなしで戻します。T5 が親を受けないためです

### BFF との通信の決まり

BFF との通信は :shared:network の BffApi にまとめ、呼び出し側には「成功した結果」か AppException（中身は AppError）だけが届きます。

```mermaid
sequenceDiagram
  participant R1 as 要求1
  participant R2 as 要求2
  participant N as BffApi
  participant S as AuthTokenProvider<br/>（Android 側の保存先）
  participant B as BFF
  R1->>N: getSnapshot
  R2->>N: updateTask
  N->>B: 2つとも古い accessToken で送る
  B-->>N: 2つとも 401 UNAUTHENTICATED
  Note over N: 更新は1つずつ。要求2は待つ
  N->>B: A2（refreshToken）
  B-->>N: 新しい組
  N->>S: save
  Note over N: 要求2は、保存済みのトークンが<br/>送ったものと違うので A2 を呼ばない
  N->>B: 2つとも新しい accessToken で1回だけやり直す
  B-->>N: 200
  N-->>R1: 結果
  N-->>R2: 結果
```

| 場面 | 動き | 端末のトークン |
| --- | --- | --- |
| 401 UNAUTHENTICATED | A2 で更新し、元の要求を1回だけやり直す | 新しい組に替える |
| やり直しても 401 UNAUTHENTICATED | AppError.Unauthenticated。もう更新しない | 残す |
| A2 が SESSION\_EXPIRED か REAUTH\_REQUIRED | 待っていた要求もすべて失敗させる | 消す（サインイン画面へ） |
| A2 の応答が届かない | AppError.Network。次の要求でもう一度更新する | 残す |
| 更新の途中で画面を閉じた | 更新は最後まで続ける。途中でやめると、BFF だけが新しい refreshToken を知っている状態になる | 新しい組に替える |
| T1〜T6 が REAUTH\_REQUIRED | AppError.ReauthRequired。更新では直らないので A2 は呼ばない | 残す |

- **DTO とモデル**: DTO は契約の形のまま公開し、モデルへの変換関数（toModel）を並べて置きます。画面で使わない etag、webViewLink、リストの updatedAt はモデルに入れません
- **変えない項目と消す項目**: PATCH の項目は FieldChange（Keep か To）で表します。Keep はキーごと省き、To(null) は null を送ります
- **エラー**: 判断に使うのは code だけです。JSON でない 5xx は Unavailable、それ以外の契約にない応答は Unexpected にします
- **自動の再送はしない**: やり直すのは 401 の1回だけです（D8）。RATE\_LIMITED の待ち時間は AppError に載せて返します
- **トークンを外に出さない**: トークンと認可コードは SecretString に入れ、文字列にしても \*\*\* になります。応答を読めなかったときの例外には、応答の中身が入る元の例外を付けません
- **時間切れ**: 接続10秒、要求全体30秒。T1 は BFF が Google の全ページを取り終えるまで待つため、長めにしています

### 一覧の保存と更新の決まり

一覧の状態は :shared:data の TaskRepository が1つだけ持ちます。取得した一覧は書き換えず、その後にした操作を重ねて見せます。失敗した操作は重ねるのをやめるだけで元に戻り、同時にしたほかの操作には影響しません。

```mermaid
flowchart LR
  bff["BFF"] -- "T1 で取得" --> fetched["取得した一覧"]
  cache[("DataStore<br/>前回の一覧（JSON）")] -- "起動時" --> fetched
  ops["端末でした操作<br/>（した順）"]
  view["snapshot<br/>いま見せる一覧"]
  fetched --> view
  ops -- "重ねる" --> view
  ops -- "失敗・取り消し" --> drop["外すだけで戻る"]
  ops -- "成功" --> again["取り直した一覧に入ったら外す"]
```

削除だけは、取り消せる5秒を待ってから送ります。

```mermaid
stateDiagram-v2
  state "取り消せる（5秒）" as undoable
  state "送信中" as sending
  [*] --> undoable: 削除。一覧からすぐ外す
  undoable --> [*]: 取り消し。何も送らず元に戻す
  undoable --> sending: 5秒たった、サインアウトの前、次の起動
  sending --> [*]: 204。取り直す
  sending --> [*]: 失敗。一覧に戻す
```

| 場面 | 動き |
| --- | --- |
| 起動した | 前回の一覧を出す。保留中だった削除があれば、一覧に出さずにすぐ送る |
| 取得に失敗した | 今の一覧のまま、失敗を返す。やり直すかは画面で選ぶ（D6） |
| 取得中にまた頼まれた | 取得は同時に1本だけ。途中で頼まれた分は、終わった後の1回にまとめる（W11） |
| 操作が成功した | BFF が返した中身に替え、後ろで取り直す |
| 操作が失敗した | その操作だけを戻す。通ったか分からない失敗（圏外、5xx）と 404 では、取り直して実際の結果に合わせる |
| 同じタスクを続けて操作した | 見た目はすぐ変わる。送るのは前の結果を待ってから、した順に。移動どうしも同じ。ほかのタスクは同時に送る |
| 追加の応答を待っている | 仮の ID で先頭に出し、届いたら本物に替える。待つ間にした変更は、本物の ID で送る |
| 画面を閉じた | 始めた操作は最後まで続ける |
| サブタスクのある親を削除・移動した | サブタスクも一緒に動かして見せる。実際の結果は取り直して合わせる（Google の説明に書かれていない） |

サインアウトでは、別のアカウントに前の一覧が見えないように、次の順で呼びます。clear は端末の一覧を消し、済んでいない操作と取得を止めます。

```mermaid
sequenceDiagram
  participant A as アプリ
  participant R as TaskRepository
  participant B as BffApi
  A->>R: sendPendingDeletes
  R->>B: 保留中の削除を送る
  A->>B: signOut（A3）
  A->>R: clear
  Note over A: サインイン画面
  A->>R: clear（サインインの直前にも必ず）
  A->>B: signIn（A1）
```

- **サインインの直前にも消す**: セッション切れや、サインアウトの途中でアプリが終わったときは、前の一覧が残っていることがあるためです
- **消せなかったら進まない**: clear が例外を投げたら、サインインへ進みません
- **保存するもの**: BFF が受け付けた操作までの一覧と、まだ届いていない削除だけです。応答待ちの追加や変更は残しません（オフライン編集は初版ではしない）
- **保存場所**: Android ではバックアップの対象外のフォルダ（noBackupFilesDir）に置き、一覧が別の端末に復元されないようにします
- **まだ作っていない Repository**: TaskListRepository は T2 を使う「共有から追加」の画面（U4）と一緒に作ります。それまで、リストは snapshot にあるものを使います

### 設定の保存の決まり

設定は :shared:data の SettingsRepository が持ち、変えるたびに端末へ保存します。最初は端末ごとの保存です（Q5）。

| 設定 | はじめの値 | 補足 |
| --- | --- | --- |
| 区分の表示（W23） | すべて出す | 出さない区分のほうを覚える |
| フィルターセット（W24） | ALL だけ | 選択中のものも覚える |
| リスト別の並び順（Q13） | 手動順 | リストごと |
| 前回の表示方式（Q12） | 期限別 | — |
| 前回のタブ（Q12） | 期限別は本日、リスト別は先頭 | 表示方式ごとに覚える。もう出していなければ先頭のタブを開く |
| 前回追加したリスト | なし（一番上のリスト） | 期限別と共有からの追加で、はじめに選ぶ。BFF が追加を受け付けたときだけ書き換える（`AppSettings.lastAddedList`） |
| 通知の時刻（Q16） | 朝8時 | 端末のタイムゾーン |

サインアウトしても設定は残し、次にサインインした人が同じかどうかで分けます。

```mermaid
flowchart TD
  signin["サインイン成功（A1）<br/>user.id が届く"] --> switch["switchUser(user.id)"]
  switch --> same{"前と同じ人？"}
  same -- はい --> keep["設定をそのまま使う"]
  same -- いいえ --> reset["初期値に戻す"]
  keep --> list["一覧へ"]
  reset --> list
```

- **一覧より先に切り替える**: switchUser が例外を投げたら、一覧へ進みません。前の人のフィルターセットの名前を見せないためです
- **アプリの更新で形が変わったとき**: なくなった項目と選択肢は読み飛ばし、ほかの設定は残します。設定に項目を足すときは、既定値を付けます
- **保存できなかったとき**: 前の設定のまま、失敗を返します

### 置かないもの

- ViewModel、Hilt のモジュール、Compose の型
- Google のサインインと認可（Play services の SDK）
- トークンの暗号化保存（Android Keystore）
- 日付の表示用フォーマット、文字列リソース、通知の表示と予約（NotificationChannel、WorkManager）。何を通知するかの計算は共通側に置きます

## Androidアプリ側の責務

Android側は、画面の状態（ViewModel）、Compose の UI、Hilt での組み立て、Google の認可とトークンの保管を受け持ちます。共通側のクラスには Hilt の注釈を付けず、Android側の Hilt モジュールでコンストラクタを呼んで提供します。

### 認証とトークン

1. Play services の AuthorizationClient で、openid・email・profile・tasks のスコープと requestOfflineAccess（BFFのWebクライアントID）を指定して認可し、serverAuthCode を受け取る
2. serverAuthCode を BFF の POST /api/v1/auth/google に送る。BFF が Google と交換して refresh\_token を保管し、アプリ用の accessToken と refreshToken を返す（D2）
3. アプリは accessToken と refreshToken を DataStore に、Tink の AEAD（鍵は Android Keystore）で暗号化して保存する。EncryptedSharedPreferences は非推奨のため使わない
4. 共通側の AuthTokenProvider をこの保存先で実装する。401 を受けたときの更新は共通側が行い、更新できずに clear が呼ばれたらサインイン画面へ戻す

Google の access\_token と refresh\_token は端末に置きません。Web のログインはこれまで通り BFF の OAuth リダイレクトで行い、セッションは Cookie です。

### ViewModel と UiState

- 画面ごとに ViewModel を置き、StateFlow\<UiState> を公開する。UiState は sealed interface（Loading、SignedOut、Content、Failed）
- Content には表示方式（期限別・リスト別）、選択中のタブ、区分ごとのタスクと件数、フィルターセット、処理中のタスクIDを持たせる。キャッシュを表示している間は「更新中」の印も持つ
- スナックバーなど一度きりの通知は UiState のメッセージ項目として持ち、表示後に消す（Channel は使わない）。削除の取り消しもこのメッセージに「取り消す」操作を付けて出す
- 画面側は collectAsStateWithLifecycle で購読する

### Compose UI

- Material 3 でライトとダークの両テーマを用意する。区分やリストのタブは PrimaryScrollableTabRow と HorizontalPager で切り替え、上のバーで期限別とリスト別を切り替える。一覧画面の状態と表示の決まりは [tasks-screen.md](tasks-screen.md) にまとめる
- タブの件数は、区分の名前の右上に Badge でドットと数字を出す（BadgedBox では2文字の名前に重なる）。100件以上は「99+」、0件は何も出さず、期限切れだけ error の色にする
- 詳細と追加の画面の状態と表示の決まりは [taskdetail-screen.md](taskdetail-screen.md) にまとめる
- カードをタップすると詳細ダイアログを開く。スマホでは全画面で開く。広い画面では中央の小さいダイアログにする（Q20）が、作るのは初版の後で、初版は中身の部品を外枠と分けるところまで。各項目は、欄を離れたらすぐ保存する
- 追加は ModalBottomSheet、期限は DatePicker（日付だけ）。追加時の期限の初期値は表示中の区分に合わせ、リストは前回追加したものにする
- リスト別の手動順のときだけ、長押しでカードをドラッグして並べ替える
- 日付が変わったときは、前面に戻った時（ON\_RESUME）と、前面にいる間の日付・タイムゾーン変更の通知で再取得する。Web の1分ごとの確認に当たる部分です
- 最初の版はスマホ縦の画面だけを作るが、レイアウトは WindowSizeClass を受け取る形にしておく

### 通知

- 期限切れ・本日・明日・明後日・一週間・一週間より先の6つの NotificationChannel を作り、ON/OFF は端末の通知設定で切り替える
- 毎日1つの時刻に WorkManager で一覧を取得し、共通側の関数で区分ごとの件数と先頭数件のタイトルを出して、区分ごとに1件ずつ通知する
- 対象は選択中のフィルターセットのリストだけ。期限切れも同じで、そのリストの中なら何日前のものでも数える
- Android 13 以上では POST\_NOTIFICATIONS の実行時許可を求める。WorkManager は時刻ちょうどには動かないので、ずれが気になる場合は AlarmManager を検討する

### 共有から追加

- 他のアプリの共有メニューから文字列を受け取り（ACTION\_SEND、text/plain）、ページ名をタイトル、アドレスをメモに入れて、元のアプリの上に追加画面を出す。追加したら元のアプリに戻る（[taskdetail-screen.md の「共有から追加」](taskdetail-screen.md#共有から追加u4)）

### Hilt

- SingletonComponent に OkHttp エンジン、BffApi（1つだけ作って使い回す）、各 Repository、DataStore、AuthTokenProvider を提供する
- ViewModel は @HiltViewModel と hiltViewModel() で受け取る
- テストでは @TestInstallIn で BffApi を Ktor の MockEngine 版に差し替える

### テスト

- 共通側: commonTest で kotlin-test、Turbine、Ktor MockEngine を使い、jvm で実行する（Repository の楽観的更新とロールバック、削除の保留と取り消し、期限別とリスト別の並べ分け、タイムゾーンをまたぐ日付、通知の対象と区分、DTO の変換）
- Android側: ViewModel を JUnit 5（android-junit5 プラグイン）と Turbine で、Repository をフェイクに差し替えて検証する
- UI: Compose のスクリーンショットテストを Roborazzi で書き、実機を使わずに JVM（Robolectric）で動かす（P9）。基準画像はリポジトリに入れ、`build` で比べる。Robolectric の安定版が JUnit 5 に対応していないので、このテストだけは JUnit 4 で書く

## Gradleのモジュール構成

mobile/ の下に KMP 依存の shared ビルドと KMP 非依存の android ビルドを並べ、version catalog と convention plugin は2つのビルドで共有します。android ビルドは shared を includeBuild で取り込み、依存は常に android → shared の一方向です。

### ディレクトリ案

```
daily-todo-management/
├── web/                         # Next.js 静的出力（今のルートから移す案）
├── bff/                         # Cloudflare Workers（TypeScript）
├── api/openapi.yaml             # BFF の契約（OpenAPI 3.1 が正、D13）
└── mobile/
    ├── gradle/libs.versions.toml    # 2ビルド共通の version catalog
    ├── build-logic/                 # convention plugin（2ビルド共通）
    ├── .editorconfig                # Kotlin の書式（ktlint と Android Studio、2ビルド共通）
    ├── config/detekt/detekt.yml     # 静的解析の設定（2ビルド共通）
    ├── config/robolectric/          # スクリーンショットのテストの端末（大きさ、言語、Android の版）
    ├── shared/                      # KMP 依存のビルド
    │   ├── settings.gradle.kts
    │   ├── model/                   # モデル、並べ分け、通知の計算
    │   ├── network/
    │   └── data/                    # Repository、キャッシュ、削除の保留
    └── android/                     # KMP 非依存のビルド
        ├── settings.gradle.kts      # includeBuild("../shared")
        ├── app/                     # Application、MainActivity、画面遷移、共有の受け口
        ├── core/designsystem/       # Material 3 のテーマ（ライト・ダーク）と部品、タブの件数バッジ
        ├── core/auth/               # Google 認可、セッション保管、AuthTokenProvider 実装
        ├── core/di/                 # 共通側のクラスを提供する Hilt モジュール
        ├── core/notification/       # 6つの通知チャンネル、毎日の通知の Worker
        ├── core/testing/            # フェイク Repository、テスト用 Dispatcher、テスト用のタスク
        ├── feature/signin/
        ├── feature/tasks/           # 期限別・リスト別の一覧、完了操作、手動順の並べ替え
        ├── feature/taskdetail/      # 詳細ダイアログと追加の BottomSheet
        ├── feature/settings/        # 表示設定、フィルターセット、通知の時刻
        └── feature/history/         # 操作履歴と Undo
```

feature 同士は依存しません。画面遷移は app がまとめ、各 feature は自分の画面と遷移先の入口だけを公開します。

### android 側の settings.gradle.kts

```kotlin
pluginManagement {
    includeBuild("../build-logic")
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); mavenCentral() }
    versionCatalogs {
        create("libs") { from(files("../gradle/libs.versions.toml")) }
    }
}
rootProject.name = "todo-android"
includeBuild("../shared")
include(
    ":app",
    ":core:designsystem", ":core:auth", ":core:di",
    ":core:notification", ":core:testing",
    ":feature:signin", ":feature:tasks", ":feature:taskdetail",
    ":feature:settings", ":feature:history",
)
```

shared 側の各モジュールに共通の group（com.argama147.todo.shared）を付けると、android 側は implementation("com.argama147.todo.shared:data") と書くだけで Gradle が included build のプロジェクトに置き換えます。カタログは各ビルドの gradle/ 直下に置かないので、既定の libs との衝突は起きません。

### convention plugin

| plugin | 使う場所 | 中身 |
| --- | --- | --- |
| todo.kotlin.lint | 両方のビルドの全モジュール（下の todo.kmp.library・application・library が付ける） | ktlint と detekt。`check` と `build` で動く |
| todo.kmp.library | shared の3モジュール | KMP プラグイン、kotlinx-serialization のプラグイン、com.android.kotlin.multiplatform.library（minSdk 28）、jvm ターゲット、commonTest の kotlin-test、共通の group |
| todo.android.application | app | Android アプリ、Compose、Hilt、KSP、minSdk 28 |
| todo.android.feature | feature 配下 | Android ライブラリ、Compose、Hilt、lifecycle、designsystem と shared:data への依存 |
| todo.android.library | core 配下 | Android ライブラリの共通設定 |
| todo.android.junit5 | Android のユニットテスト | android-junit5 プラグイン、JUnit 5、Turbine |
| todo.android.screenshot | スクリーンショットのテストを書くモジュール | todo.android.junit5、Roborazzi、Robolectric、JUnit 4 のテストを動かす Vintage エンジン。`check` と `build` で基準画像と比べる |

### version catalog

正は [mobile/gradle/libs.versions.toml](../gradle/libs.versions.toml) です。共通ビルドの骨組みを作った 2026-12-23 に、公式の配布元と対応表で確かめて次の版にしました。

| 部品 | 版 | 選んだ理由 |
| --- | --- | --- |
| Kotlin | 2.4.21 | 2.5.0 も出ているが、Hilt・KSP の対応を確かめてから上げる |
| Gradle | 9.7.0 | Kotlin 2.4.21 の対応表（7.6.3〜9.7.0）の上限 |
| AGP | 9.3.1 | 同じ対応表（8.5.2〜9.3.1）の上限。Gradle 9.5.0 以上が要る |
| JDK | 21 | ビルドに使う JDK と、出力するバイトコードの版 |
| compileSdk / targetSdk / minSdk | 37 / 37 / 28 | android ビルドの compileSdk だけは 37.1（Compose 1.13 が求め、AGP 9.3.1 が対応する上限）。28 は Android 9（Q10） |
| Coroutines | 1.11.0 | 最新の安定版 |
| kotlinx-serialization | 1.13.0 | 最新の安定版 |
| kotlinx-datetime | 0.9.1 | 最新の安定版。Instant は kotlin.time.Instant を使う |
| Ktor | 3.6.3 | 最新の安定版 |
| DataStore | 1.3.0 | 最新の安定版。KMP の jvm と Android で使える |
| Turbine | 1.2.1 | 最新の安定版。テストだけ |

対応表は Kotlin 公式の [Compatibility guide for Kotlin Multiplatform](https://kotlinlang.org/docs/multiplatform/multiplatform-compatibility-guide.html) です。Kotlin・Gradle・AGP は1つだけ上げず、この表の範囲で一緒に上げます。

Android だけで使うものは、アプリの骨組みを作った 2026-12-24 に Google Maven と Maven Central で確かめました。

| 部品 | 版 | 使う場所と、選んだ理由 |
| --- | --- | --- |
| Compose BOM | 2026.12.00 | material3 は 1.5.0、ui と foundation は 1.13.1 になる |
| Activity | 1.13.1 | app。最新の安定版 |
| Lifecycle | 2.11.1 | feature と app。最新の安定版 |
| Navigation 3 | 1.2.2 | 画面の切り替え。戻る順番を app が自分のリストとして持てるので、「画面遷移は app がまとめ、feature は入口だけを公開する」形に合う。Compose 専用に作り直された新しい部品で、従来の Navigation Compose は使わない |
| Hilt / KSP | 2.61 / 2.3.16 | 最新の安定版。Kotlin 2.4.21・AGP 9.3.1 との組み合わせはビルドで確かめた |
| androidx.hilt | 1.4.0 | feature の hiltViewModel()。最新の安定版 |
| Play services auth | 22.0.0 | core:auth の Google 認可。最新の安定版 |
| ktor-client-okhttp | 3.6.3 | core:di。Ktor とそろえる |
| JUnit 5 | 5.14.5 | ユニットテスト。6 系も出ているが、端末で動かすテストに Android 15 以上が要るので 5 系にする |
| android-junit5 プラグイン | 2.0.2 | 最新の安定版 |

書式と静的解析の道具は、2026-12-24 に公開元で確かめました（I3）。

| 部品 | 版 | 選んだ理由 |
| --- | --- | --- |
| ktlint | 2.0.0 | 最新の安定版 |
| ktlint-gradle | 15.0.1 | 最新の安定版。ktlint 2.0.0 に対応する |
| detekt | 2.0.0-alpha.7 | 安定版の 1.23.8 は Kotlin 2.0.21・AGP 8.8.1 までの対応なので、[対応表](https://detekt.dev/docs/introduction/compatibility/)で Kotlin 2.4.21 に合う先行版にする。2.0.0 の安定版が出たら替える。Kotlin を上げるときは、この表の範囲で一緒に上げる |

スクリーンショットのテストの道具は、2026-12-24 に公開元で確かめました（I4）。

| 部品 | 版 | 選んだ理由 |
| --- | --- | --- |
| Roborazzi | 1.83.0 | 最新の安定版 |
| Robolectric | 4.18.1 | 最新の安定版。JUnit 5 への対応は 4.19 のベータ版からなので、安定版が出たら JUnit 4 をやめる |
| AndroidX Test core | 1.7.0 | 最新の安定版。画面をテストの中で起動するのに使う |
| JUnit 4 / Vintage エンジン | 4.13.2 / 5.14.5 | スクリーンショットのテストだけ。Vintage は JUnit 5 とそろえる |

Tink と WorkManager は、使う作業（サインイン、通知）で catalog に足します。

### 依存方向

```mermaid
flowchart TD
  subgraph android["android ビルド（11モジュール）"]
    appm[":app"]
    subgraph features["feature"]
      fsign[":feature:signin"]
      ftasks[":feature:tasks"]
      fdetail[":feature:taskdetail"]
      fset[":feature:settings"]
      fhist[":feature:history"]
    end
    cdi[":core:di"]
    cnotif[":core:notification"]
    cauth[":core:auth"]
    cds[":core:designsystem"]
    ctest[":core:testing"]
  end
  subgraph shared["shared ビルド（KMP、3モジュール）"]
    sdata[":shared:data"]
    snet[":shared:network"]
    smodel[":shared:model"]
  end
  appm --> features
  appm --> cds
  appm --> cdi
  appm --> cnotif
  features --> cds
  features --> sdata
  cdi --> cauth
  cdi --> sdata
  cdi --> snet
  cnotif --> sdata
  cauth --> snet
  sdata --> snet
  sdata --> smodel
  snet --> smodel
  features -. "テストだけ" .-> ctest
  ctest --> sdata
```

依存は android ビルドから shared ビルドへの一方向だけです。

矢印は「上の段が下の段に依存する」を表します。具体的には、app は feature と core:designsystem（アプリ全体のテーマを付けるため）と core:di と core:notification、feature は core:designsystem と shared:data、core:di は core:auth と shared:data と shared:network（BffApi を作るため）、core:notification は shared:data（毎日の取得と通知の計算）、core:auth は shared:network（AuthTokenProvider を実装するため）に依存します。core:testing は shared:data に依存し、feature のテストだけが使います。shared 側から android 側を参照することはありません。

## 設計判断とトレードオフ

どの判断も「今はAndroidだけ、後でiOSを足せる」ことを優先し、モジュールを増やしすぎないようにしています。

| 判断 | 採用 | 得るもの | 引き受けるもの |
| --- | --- | --- | --- |
| KMPとAndroidのつなぎ方 | Gradle の composite build（includeBuild） | 共通側の変更がすぐAndroidに反映される | バージョン管理された配布物にはならない。iOS を足すときに公開方式を見直す |
| 共通側のモジュール数 | model・network・data の3つ | 依存方向がはっきりし、model は Ktor なしでテストできる | 小さいアプリにしては分割が多めで、Gradle の設定がやや増える |
| 並べ分けの場所 | 共通側（KMP）が正。BFF はリストと未整列のタスクを返す（Q11） | 期限別・リスト別・タブの件数・通知が同じ関数で決まり、jvm のテストで確かめられる。表示方式を足しても BFF は変わらない | Web 版は当面 BFF の分類を使うので、TypeScript と Kotlin に期限別の分類が2つある。区分の定義を変えるときは両方のテストを直す |
| 区分を決めるタイムゾーン | 端末のタイムゾーン（Q2） | 旅行先でも端末の今日で並ぶ | BFF の分類（Web 用）とずれないよう、Web 側もタイムゾーンを渡せるようにする |
| 楽観的更新の場所 | 共通側の Repository | ViewModel が薄くなり、ロジックを jvm で速くテストできる | Repository が状態を持つので、シングルトンとしての寿命管理に注意がいる |
| 削除の取り消し | 数秒保留してから BFF を呼ぶ（Q8） | 取り消しで Google 側に何も起きず、ID も変わらない | 保留中にアプリが終了すると、次に起動するまで送られない。端末に残しておき、起動したらすぐ送る |
| リスト移動 | tasks.move の destinationTasklist（Q9） | タスク ID が変わらず、履歴と Undo が素直になる | Web 版の移動も合わせて直す |
| UiState の形 | sealed interface | when で漏れなく分岐できる、いつものMVVMの書き方 | 画面が複雑になると Content が大きくなる。必要ならタブ単位で分ける |
| 端末内の保存 | DataStore（KMP版）に JSON | 設定・履歴・前回の一覧を同じ仕組みで保存できる | 項目単位の更新や検索はできない。キャッシュが大きくなったら Room（KMP版）を別に検討。替えても一覧は BFF から取り直せる |
| トークンの扱い | Google トークンは BFF のみ、端末はアプリ用セッション | 端末から Google の refresh\_token が漏れない。Web と同じ方針 | BFF にトークンの保管と暗号化が要る。D1 に暗号化して置き、鍵は Workers の秘密の値に分ける（R4、N4） |
| HTTP クライアント | Ktor（エンジンは注入） | KMP 標準で、iOS では Darwin に差し替えるだけ | Retrofit ほど Android の資料は多くない |
| DI | 共通側は素のコンストラクタ、Hilt は Android 側だけ | 共通側が DI に縛られず、iOS でもそのまま使える | Hilt の @Provides を手で書く量が増える |
| UI | Compose Multiplatform を使わない | Android の Material 3 と最新 API をそのまま使える | iOS を足すときは SwiftUI で画面を別に作る |

## 未決事項と次のステップ

7つのうち4つは本人が決めました。リポジトリの置き場所、API 契約の定義方法、100件を超えるタスク（P1、D13、D4）と、BFF の実装（R3、R4、D2、P11、N4）です。残りは Google の審査、プライバシーポリシー、オフライン対応の3つです。タイムゾーンは端末のタイムゾーンで並べ分けることに決まりました（Q2・Q11）。

- [x] **リポジトリの置き場所**: 決定。同じリポジトリに mobile/ を足す（P1）。Web を web/ に移すのは Cloudflare 移行と同時にする
- [x] **API 契約の定義方法**: 決定。api/openapi.yaml（OpenAPI 3.1）を正とし、BFF と Web の TypeScript 型は生成、Kotlin の DTO は手書きして共通の JSON 例（api/fixtures/）で照合する（D13）。契約には、モバイル用のリストと未整列タスクの取得、tasks.move による移動、手動順の並べ替えを含める
- [x] **BFF の実装**: 決定。中身は下の表「BFF の作り方」。作りの説明は [bff/README.md](../../bff/README.md) にある
- [x] **100件を超えるタスク**: 決定。BFF が nextPageToken を追って全ページをまとめて返す。1リスト1,000件で打ち切り、打ち切ったら truncated の印を付ける（D4）
- [ ] **Google の審査**: tasks は機密スコープなので、テストユーザー100人を超えて公開するには OAuth 同意画面の審査が要る。商用スタートの時期と合わせて確認する。時期は未決
- [ ] **プライバシーポリシー**: Web版の `/privacy` には「独自のサーバーやデータベースに保存しません」とある。BFF は Google のトークンを暗号化して D1 に置くので、モバイル版を公開する前に、Web版の作業として書き換えが要る。Google Play の掲載と、Google の審査でも使う
- [ ] **オフライン対応**: 最初の版は前回の一覧を表示するキャッシュを持つ（Q7）。保存方式は DataStore の JSON に決定（N6、2026-12-23）。通信できない間の操作を受け付けて後で送るかは未決

### BFF の作り方

| 項目 | 決定 | 理由 | 番号 |
| --- | --- | --- | --- |
| 置き場所 | Cloudflare Workers。モバイルが先に使い、Web版の移行は後 | 小規模の商用スタートを無料枠で始められる | P11 |
| アドレス | `https://today-todo-api.argama147.com`。アプリと、移行した後の Web版が使う。Web版の画面は `https://today-todo.argama147.com` | 画面と API を分け、どちらも自分のドメインに置く | 2026-12-23 に決定 |
| フレームワーク | Hono | ミドルウェアがそろい、Workers の実行環境でテストしやすい | R3 |
| 保管先 | D1（SQL） | refreshToken は使うたびに替わるので、古いものをすぐ無効にしたい。KV は反映が遅れることがある | R4 |
| アプリ用セッション | 不透明な accessToken（15分）と、使うたびに替わる refreshToken（90日）。D1 にはハッシュだけを置く | D1 の中身だけが漏れても、セッションを乗っ取られない | D2 |
| Google の refresh\_token | 暗号化して D1 に置き、鍵は Workers の秘密の値に置く。最後の端末でサインアウトしたらすぐ消す | D1 の中身だけが漏れても Google のタスクは読まれず、サインアウトした人の鍵も残らない | N4 |
| 一覧の読み方 | Google への問い合わせを1回にまとめて読む形に直す。先に小さく試し、だめなら有料枠にするかをあらためて相談する。H2 の前に行う | 無料枠では、1つの要求から外を呼べるのは50回まで。今の形では、リスト23個くらいを超えると毎回失敗する見込みで、本人のリストは今21個 | 2026-12-31 に決定。#241 でマージ済み。2027-01-01 に、手元で本物の Google を読んで確かめた。Workers の CPU 時間は、初デプロイの後に見る |
| 設定の同期（Q5） | 同じ D1 に置く。作るのは初版の後 | 表にしやすい | R4 |

### 次のステップ

構成、API 契約、2つの Gradle ビルドの骨組み、共通ビルドと BFF の中身、一覧画面まで終わりました。残りの作業と順番は [handover.md](handover.md) にあります。
