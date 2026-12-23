/** 新しく暗号化するときに使う鍵の版。鍵を入れ替えるときは、keys に次の版を足してからここを上げる。 */
const CURRENT_KEY_VERSION = 1;

const KEY_BYTES = 32; // AES-256
const IV_BYTES = 12; // AES-GCM の推奨の長さ

export type Encrypted = {
  readonly ciphertext: string;
  readonly iv: string;
};

const toBase64 = (bytes: Uint8Array): string => btoa(String.fromCharCode(...bytes));
const fromBase64 = (value: string): Uint8Array<ArrayBuffer> => Uint8Array.from(atob(value), (c) => c.charCodeAt(0));

/**
 * D1 に置く Google のトークンの暗号化（AES-256-GCM、N4）。
 *
 * 利用者とトークンの種類も認証の対象に入れるので、D1 の中で暗号文をほかの利用者の行や
 * ほかの列に移しても復号できない。
 */
export class TokenCipher {
  private constructor(
    readonly keyVersion: number,
    private readonly key: CryptoKey,
  ) {}

  static async create(env: Env, keyVersion: number = CURRENT_KEY_VERSION): Promise<TokenCipher> {
    const keys: Readonly<Record<number, string | undefined>> = {
      1: env.GOOGLE_TOKEN_ENCRYPTION_KEY_V1,
    };
    const raw = keys[keyVersion];
    if (!raw) throw new Error(`Google token encryption key v${keyVersion} is not set`);
    return new TokenCipher(keyVersion, await importKey(raw, keyVersion));
  }

  async encrypt(plaintext: string, userId: string, kind: "access" | "refresh"): Promise<Encrypted> {
    const iv = crypto.getRandomValues(new Uint8Array(IV_BYTES));
    const ciphertext = await crypto.subtle.encrypt(
      { name: "AES-GCM", iv, additionalData: additionalData(userId, kind) },
      this.key,
      new TextEncoder().encode(plaintext),
    );
    return { ciphertext: toBase64(new Uint8Array(ciphertext)), iv: toBase64(iv) };
  }

  /** 鍵が違う、または書き換えられた暗号文は例外になる（500）。鍵の設定まちがいで、保存した行を消さないため。 */
  async decrypt(encrypted: Encrypted, userId: string, kind: "access" | "refresh"): Promise<string> {
    const plaintext = await crypto.subtle.decrypt(
      { name: "AES-GCM", iv: fromBase64(encrypted.iv), additionalData: additionalData(userId, kind) },
      this.key,
      fromBase64(encrypted.ciphertext),
    );
    return new TextDecoder().decode(plaintext);
  }
}

const additionalData = (userId: string, kind: string) => new TextEncoder().encode(`google:${kind}:${userId}`);

async function importKey(raw: string, keyVersion: number): Promise<CryptoKey> {
  let bytes: Uint8Array<ArrayBuffer> | null;
  try {
    bytes = fromBase64(raw.trim());
  } catch {
    bytes = null;
  }
  // 値そのものはエラーに入れない（ログに出るため）
  if (bytes?.length !== KEY_BYTES) {
    throw new Error(`Google token encryption key v${keyVersion} must be ${KEY_BYTES} bytes in base64`);
  }
  return crypto.subtle.importKey("raw", bytes, "AES-GCM", false, ["encrypt", "decrypt"]);
}
