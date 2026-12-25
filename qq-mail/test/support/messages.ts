import { gbk } from './gbk.ts';

type Charset = 'utf-8' | 'gbk' | 'gb18030' | 'gb2312';

const encode = (text: string, charset: Charset): Buffer => (charset === 'utf-8' ? Buffer.from(text) : gbk(text));
export const word = (text: string, charset: Charset = 'utf-8'): string => (/^[\x20-\x7e]*$/.test(text) ? text : `=?${charset}?B?${encode(text, charset).toString('base64')}?=`);
const base64 = (bytes: Buffer): string => bytes.toString('base64').replace(/.{76}/g, '$&\r\n');

export interface SampleMessage {
  from: string;
  to?: string;
  cc?: string;
  subject: string;
  date?: Date;
  text?: string;
  html?: string;
  charset?: Charset;
  messageId?: string;
  inReplyTo?: string;
  references?: string;
  attachments?: { name: string; type: string; content: Buffer; encodedName?: string }[];
  headers?: string[];
}

/** 把「张三 <a@qq.com>」里的名字编码。 */
const address = (value: string, charset: Charset): string =>
  value
    .split(', ')
    .map((item) => {
      const match = /^(.*?)\s*<(.+)>$/.exec(item);
      return match ? `"${word(match[1]!, charset)}" <${match[2]}>` : item;
    })
    .join(', ');

/** 拼一封和国内邮箱发出来的格式相近的邮件。 */
export function sample(message: SampleMessage): Buffer {
  const charset = message.charset ?? 'utf-8';
  const headers = [
    `From: ${address(message.from, charset)}`,
    `To: ${address(message.to ?? '测试用户 <tester@qq.com>', charset)}`,
    ...(message.cc ? [`Cc: ${address(message.cc, charset)}`] : []),
    `Subject: ${word(message.subject, charset)}`,
    `Date: ${(message.date ?? new Date()).toUTCString().replace('GMT', '+0000')}`,
    ...(message.messageId ? [`Message-ID: ${message.messageId}`] : []),
    ...(message.inReplyTo ? [`In-Reply-To: ${message.inReplyTo}`] : []),
    ...(message.references ? [`References: ${message.references}`] : []),
    ...(message.headers ?? []),
    'MIME-Version: 1.0',
  ];
  const leaf = (type: string, content: string): string =>
    `Content-Type: ${type}; charset="${charset}"\r\nContent-Transfer-Encoding: base64\r\n\r\n${base64(encode(content, charset))}\r\n`;

  let body: string;
  if (message.text !== undefined && message.html !== undefined) {
    body = `Content-Type: multipart/alternative; boundary="alt_1"\r\n\r\n--alt_1\r\n${leaf('text/plain', message.text)}--alt_1\r\n${leaf('text/html', message.html)}--alt_1--\r\n`;
  } else if (message.html !== undefined) body = leaf('text/html', message.html);
  else body = leaf('text/plain', message.text ?? '');

  if (message.attachments?.length) {
    const parts = message.attachments
      .map((item) => {
        const name = item.encodedName ?? word(item.name, charset);
        return `--mix_1\r\nContent-Type: ${item.type}; name="${name}"\r\nContent-Disposition: attachment; filename="${name}"\r\nContent-Transfer-Encoding: base64\r\n\r\n${base64(item.content)}\r\n`;
      })
      .join('');
    body = `Content-Type: multipart/mixed; boundary="mix_1"\r\n\r\n--mix_1\r\n${body}${parts}--mix_1--\r\n`;
  }
  return Buffer.from(`${headers.join('\r\n')}\r\n${body}`, 'latin1');
}
