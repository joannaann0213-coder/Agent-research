import { createCipheriv, createDecipheriv, hkdfSync, randomBytes, scryptSync } from 'node:crypto';

/**
 * 加密的一次性「信封」。服务端不建数据库，需要记住的东西都加密后交给来连接的程序保管，
 * 用的时候再带回来。没有服务端密钥就打不开，也改不了。
 *
 * 每种用途用不同的密钥：拿授权请求的信封冒充访问凭据是打不开的。
 */
export type SealType = 'client' | 'client-secret' | 'request' | 'code' | 'access' | 'refresh' | 'parcel';

const VERSION = 1;
const IV_LENGTH = 12;
const TAG_LENGTH = 16;

export class Sealer {
  private readonly keys = new Map<SealType, Buffer>();
  private readonly secret: string;
  private master: Buffer | null = null;

  constructor(secret: string) {
    this.secret = secret;
  }

  /** ttlSeconds 为 null 表示不过期。 */
  seal(type: SealType, payload: Record<string, unknown>, ttlSeconds: number | null): string {
    const body = JSON.stringify({ ...payload, exp: ttlSeconds === null ? 0 : Math.floor(Date.now() / 1000) + ttlSeconds });
    const iv = randomBytes(IV_LENGTH);
    const cipher = createCipheriv('aes-256-gcm', this.key(type), iv);
    cipher.setAAD(aad(type));
    const content = Buffer.concat([cipher.update(body, 'utf8'), cipher.final()]);
    return Buffer.concat([Buffer.from([VERSION]), iv, cipher.getAuthTag(), content]).toString('base64url');
  }

  /** 打不开、被改过、用途不对或过期，一律返回 null。 */
  open<T>(type: SealType, sealed: unknown): (T & { exp: number }) | null {
    if (typeof sealed !== 'string' || sealed.length < 40 || sealed.length > 16_000 || !/^[\w-]+$/.test(sealed)) return null;
    const bytes = Buffer.from(sealed, 'base64url');
    if (bytes[0] !== VERSION || bytes.length < 1 + IV_LENGTH + TAG_LENGTH) return null;
    try {
      const decipher = createDecipheriv('aes-256-gcm', this.key(type), bytes.subarray(1, 1 + IV_LENGTH), { authTagLength: TAG_LENGTH });
      decipher.setAAD(aad(type));
      decipher.setAuthTag(bytes.subarray(1 + IV_LENGTH, 1 + IV_LENGTH + TAG_LENGTH));
      const body = Buffer.concat([decipher.update(bytes.subarray(1 + IV_LENGTH + TAG_LENGTH)), decipher.final()]).toString('utf8');
      const payload = JSON.parse(body) as T & { exp: number };
      return payload.exp === 0 || payload.exp > Date.now() / 1000 ? payload : null;
    } catch {
      return null;
    }
  }

  private key(type: SealType): Buffer {
    let key = this.keys.get(type);
    if (!key) {
      // 密钥多半是部署的人随手敲的，先用慢速算法加工一遍，让人没法靠猜来解开
      this.master ??= scryptSync(this.secret, 'qq-mail-connector', 32);
      key = Buffer.from(hkdfSync('sha256', this.master, 'qq-mail-connector', `v${VERSION}:${type}`, 32));
      this.keys.set(type, key);
    }
    return key;
  }
}

const aad = (type: SealType): Buffer => Buffer.from(`qq-mail-connector:v${VERSION}:${type}`);
