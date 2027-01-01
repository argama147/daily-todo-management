/** 今の時刻（UTC のミリ秒）。期限のテストで時刻を進められるように、外から渡す。 */
export type Clock = () => number;
