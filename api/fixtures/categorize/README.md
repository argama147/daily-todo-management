# 期限別の区分の共通テストケース

[cases.json](cases.json) は「今の時刻、端末のタイムゾーン、タスク → 期限別の区分」の表です。Kotlin の TaskCategorizer（shared）と Web 用の分類（TypeScript）の両方でこの表を回し、2つの実装の区分の境がずれないことを確かめます（[api-contract.md](../../../mobile/docs/api-contract.md) の「Web版との違いと互換」）。

## 区分と境

今日からの日数は、端末のタイムゾーンでの「今日」から期限の日付までを暦の日で数えます（時間で割らないので、夏時間の日も1日です）。

| 区分 | 決め方 | Web版 /api/tasks のキー |
| --- | --- | --- |
| EXPIRED（期限切れ） | 未完了で、期限が今日より前 | expiredTasks |
| TODAY（本日） | 未完了で、期限が今日 | todayTasks |
| TOMORROW（明日） | 未完了で、+1日 | tomorrowTasks |
| DAY\_AFTER\_TOMORROW（明後日） | 未完了で、+2日 | dayAfterTomorrowTasks |
| WITHIN\_WEEK（一週間） | 未完了で、+3〜+7日 | futureTasks.withinWeek |
| WITHIN\_MONTH（一ヶ月） | 未完了で、+8〜+30日 | futureTasks.withinMonth |
| LONG\_TERM（一ヶ月以上） | 未完了で、+31日以降 | futureTasks.longTerm |
| NO\_DEADLINE（期限なし） | 未完了で、期限がない | futureTasks.noDeadline |
| COMPLETED\_TODAY（今日完了） | 完了で、completedAt を端末のタイムゾーンの日付にすると今日。期限は見ない | completedTasks |
| null（期限別に出ない） | 完了で、今日より前に完了した、または completedAt がない | （返さない） |

```mermaid
flowchart TD
  start(["タスク"]) --> st{"status"}
  st -- completed --> ca{"completedAt を端末の<br/>タイムゾーンの日付にすると今日？"}
  ca -- はい --> ct["COMPLETED_TODAY"]
  ca -- "いいえ・null" --> none["null（期限別に出ない）"]
  st -- needsAction --> due{"due"}
  due -- null --> nd["NO_DEADLINE"]
  due -- 日付 --> diff{"今日からの日数"}
  diff -- "0未満" --> ex["EXPIRED"]
  diff -- "0" --> td["TODAY"]
  diff -- "1" --> tm["TOMORROW"]
  diff -- "2" --> dat["DAY_AFTER_TOMORROW"]
  diff -- "3〜7" --> wk["WITHIN_WEEK"]
  diff -- "8〜30" --> mo["WITHIN_MONTH"]
  diff -- "31以上" --> lt["LONG_TERM"]
```

区分の名前（EXPIRED など）はテストで照らし合わせるための識別子です。通知のチャンネル「一週間より先」（Q17）は WITHIN\_MONTH と LONG\_TERM をまとめたもので、この表では分けたまま持ちます。

## 1件の形

```json
{
  "id": "los-angeles-same-instant-tomorrow",
  "group": "timezone",
  "description": "同じ時刻のロサンゼルスは 12月17日 7:30。18日期限は明日",
  "now": "2026-12-17T15:30:00Z",
  "timeZone": "America/Los_Angeles",
  "today": "2026-12-17",
  "task": { "status": "needsAction", "due": "2026-12-18", "completedAt": null },
  "expected": "TOMORROW"
}
```

| 項目 | 意味 |
| --- | --- |
| now | 今の時刻（UTC） |
| timeZone | 端末のタイムゾーン（IANA 名） |
| today | now を timeZone で日付にしたもの。テストでは、まず now と timeZone からこの日付が出ることを確かめる |
| task | 区分に効く項目だけ（status、due、completedAt）。形は openapi.yaml の Task と同じ |
| expected | 期待する区分。null は期限別に出ない |

TaskCategorizer は今日の日付とタイムゾーンを引数で受けるので（[design.md](../../../mobile/docs/design.md)）、テストは today と timeZone を渡します。Web 用の分類は今は Asia/Tokyo 固定なので、tz を足す作業（D9）までは timeZone が Asia/Tokyo の行だけを回します。

## 入っている例

全38件で、10の結果（9区分と null）にそれぞれ1件以上あります。

| group | 件数 | 確かめること |
| --- | --- | --- |
| boundary | 11 | -1日、0、+1、+2、+3、+7、+8、+30、+31日、期限なし（Asia/Tokyo） |
| completed | 4 | 今日完了、今日の0時ちょうど、昨日の 23:59:59、completedAt がない |
| calendar | 9 | 年末から年始、うるう年の2月29日、うるう年でない2月末、1月31日から +30日 |
| timezone | 11 | 同じ時刻と同じタスクでも、東京・ロサンゼルス・UTC・UTC+14・UTC-11・UTC+5:30 で区分が変わる。完了時刻の日付も変わる |
| dst | 3 | ニューヨークの夏時間が始まる日から +1、+7、+8日 |
