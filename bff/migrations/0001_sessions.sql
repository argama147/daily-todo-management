-- アプリ用セッションと、Google の refresh_token の保管先（R4）。時刻はすべて UTC のミリ秒。
-- 表のつながりと決まりは bff/README.md「ログインを続ける仕組み」。

-- Google の利用者と、暗号化した Google の refresh_token（N4）。1人1行で、端末をまたいで共有する。
-- 暗号化と読み書きは A1（B2）で作る。鍵は Workers の秘密の値に置き、この表には置かない。
CREATE TABLE google_accounts (
  user_id TEXT NOT NULL PRIMARY KEY, -- Google の sub
  refresh_token_ciphertext TEXT NOT NULL,
  refresh_token_iv TEXT NOT NULL,
  encryption_key_version INTEGER NOT NULL, -- 鍵を入れ替えるときに、どの鍵で暗号化したかを見分ける
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL
) STRICT;

-- 端末ごとのセッション（N2）。消すと、下の2つの表の行も消える。
CREATE TABLE sessions (
  id TEXT NOT NULL PRIMARY KEY,
  user_id TEXT NOT NULL REFERENCES google_accounts (user_id) ON DELETE CASCADE,
  platform TEXT NOT NULL,
  generation INTEGER NOT NULL DEFAULT 0, -- 今使える refreshToken の世代。入れ替えるたびに 1 増える
  created_at INTEGER NOT NULL,
  expires_at INTEGER NOT NULL -- いちばん新しい refreshToken の期限
) STRICT;

CREATE INDEX sessions_user_id ON sessions (user_id);
CREATE INDEX sessions_expires_at ON sessions (expires_at);

-- トークンは SHA-256 のハッシュだけを置く。元の値は端末だけが持つ。
CREATE TABLE access_tokens (
  token_hash TEXT NOT NULL PRIMARY KEY,
  session_id TEXT NOT NULL REFERENCES sessions (id) ON DELETE CASCADE,
  expires_at INTEGER NOT NULL
) STRICT;

CREATE INDEX access_tokens_session_id ON access_tokens (session_id);

-- 使い終わった行も期限まで残す。もう一度届いたことに気づくため（N3）。
CREATE TABLE refresh_tokens (
  token_hash TEXT NOT NULL PRIMARY KEY,
  session_id TEXT NOT NULL REFERENCES sessions (id) ON DELETE CASCADE,
  generation INTEGER NOT NULL,
  expires_at INTEGER NOT NULL,
  superseded_at INTEGER -- 次の世代に替わった時刻。NULL なら今の世代
) STRICT;

CREATE INDEX refresh_tokens_session_id ON refresh_tokens (session_id, generation);
