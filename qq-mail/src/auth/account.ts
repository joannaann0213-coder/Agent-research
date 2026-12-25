import { PERSONAL_DOMAINS } from '../constants.ts';
import { MailError } from '../errors.ts';
import { oneLine } from '../mime/text.ts';

/** 检查并整理用户填写的邮箱地址。只填 QQ 号也可以。 */
export function parseAddress(input: string): string {
  let address = input.normalize('NFKC').replace(/\s+/g, '').toLowerCase();
  if (!address) throw new MailError('invalid_input', '请填写 QQ 邮箱地址。');
  if (/^\d{5,12}$/.test(address)) address += '@qq.com';
  const [local, domain, extra] = address.split('@');
  if (!local || !domain || extra !== undefined || !/^[a-z0-9._-]{1,64}$/.test(local)) {
    throw new MailError('invalid_input', '邮箱地址不对，应该像 12345678@qq.com 这样。');
  }
  if (!PERSONAL_DOMAINS.includes(domain)) {
    throw new MailError('invalid_input', '这里只能连接 QQ 个人邮箱：@qq.com、@vip.qq.com 或 @foxmail.com。企业邮箱不支持。');
  }
  return address;
}

/** 授权码是 16 位字母，复制时常带空格。长度不强求，免得腾讯改了规则就用不了。 */
export function parseAuthCode(input: string): string {
  const code = input.normalize('NFKC').replace(/[\s\u200b\ufeff]+/g, '');
  if (!code) throw new MailError('invalid_input', '请填写授权码。');
  if (!/^[a-z0-9]{8,64}$/i.test(code)) {
    throw new MailError('invalid_input', '这不像授权码。授权码是 16 位字母，在 QQ 邮箱设置里生成，不是 QQ 密码。');
  }
  return code;
}

/** 登录失败时，在授权页上列出可以检查什么。最可能的原因放前面。 */
export function loginFailureTips(code: string): string[] {
  return [
    code.length === 16 ? '授权码有没有复制错？它不是 QQ 密码。' : `授权码是 16 位字母，你填的是 ${code.length} 位，可能没复制完整。`,
    '改过 QQ 密码的话，旧授权码会作废，要重新生成一个。',
    '「POP3/IMAP/SMTP 服务」要保持开启。',
    '刚才试了很多次的话，过十几分钟再试。',
  ];
}

/** 发件人名字，对方收信时会看到。不填就只显示地址。 */
export function parseDisplayName(input: string | undefined): string {
  return oneLine(input ?? '').replace(/["<>\\]/g, '').slice(0, 60);
}
