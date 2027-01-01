-- A1（B2）で使う列を google_accounts に足す。時刻はすべて UTC のミリ秒。

-- Google の access_token（約1時間）も暗号化して置き、T1〜T6 のたびに取り直さずに済むようにする。
ALTER TABLE google_accounts ADD COLUMN access_token_ciphertext TEXT;
ALTER TABLE google_accounts ADD COLUMN access_token_iv TEXT;
ALTER TABLE google_accounts ADD COLUMN access_token_expires_at INTEGER;

-- Google に refresh_token を断られた時刻。NULL でなければ、サインインし直すまで REAUTH_REQUIRED を返す。
ALTER TABLE google_accounts ADD COLUMN reauth_required_at INTEGER;
