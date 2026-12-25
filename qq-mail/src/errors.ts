/**
 * 可以直接给用户看的错误。message 用中文写清楚「怎么了、怎么办」，
 * 不带授权码、邮件内容或内部堆栈。
 */
export type MailErrorCode =
  | 'auth_failed'
  | 'not_configured'
  | 'unreachable'
  | 'timeout'
  | 'folder_not_found'
  | 'invalid_id'
  | 'not_found'
  | 'invalid_input'
  | 'too_large'
  | 'unsupported'
  | 'rejected'
  | 'send_unknown'
  | 'mail_error';

export class MailError extends Error {
  readonly code: MailErrorCode;
  /** 邮件服务器返回的原话，已经清理过。 */
  readonly serverText: string;

  constructor(code: MailErrorCode, message: string, options?: { cause?: unknown; serverText?: string }) {
    super(message, options);
    this.name = 'MailError';
    this.code = code;
    this.serverText = options?.serverText ?? '';
  }
}

/** 服务器原话可能很长或带控制字符，展示前收拾一下。 */
export function cleanServerText(value: unknown, max = 200): string {
  const text = String(value ?? '')
    // eslint-disable-next-line no-control-regex
    .replace(/[\u0000-\u001f\u007f]+/g, ' ')
    .replace(/\s+/g, ' ')
    .trim();
  return text.length > max ? `${text.slice(0, max)}…` : text;
}

/**
 * 意外错误的代号，比如「TypeError index.mjs:4123」：错误类型、代码、执行的命令、出错位置。
 * 用户不用看懂，发回来开发者就能找到原因。不含邮件内容、授权码和本机路径。
 */
export function errorTag(error: unknown): string {
  const source = ((error instanceof MailError ? error.cause : undefined) ?? error ?? {}) as Record<string, unknown>;
  const command = /\b(?:UID )?[A-Z]{3,12}\b/.exec(String(source.executedCommand ?? ''))?.[0];
  const place = /([\w.-]+\.[cm]?[jt]s:\d+):\d+\)?$/m.exec(String(source.stack ?? ''))?.[1];
  return cleanServerText([source.name, source.code ?? source.responseStatus, command, place].filter(Boolean).join(' '), 80) || '未知';
}
