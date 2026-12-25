import { MailError } from '../errors.ts';
import { oneLine } from '../mime/text.ts';
import { type Provider, PROVIDERS } from '../providers.ts';

/** 检查并整理用户填写的邮箱地址。只填 QQ 号或 @ 前面的名字也可以。 */
export function parseAddress(input: string, provider: Provider): string {
  let address = input.normalize('NFKC').replace(/\s+/g, '').toLowerCase();
  if (!address) throw new MailError('invalid_input', `请填写 ${provider.name}地址。`);
  if (provider.bareName.test(address)) address += `@${[...provider.servers.keys()][0]}`;
  const [local, domain, extra] = address.split('@');
  if (!local || !domain || extra !== undefined || !/^[a-z0-9._-]{1,64}$/.test(local)) {
    throw new MailError('invalid_input', `邮箱地址不对，应该像 ${provider.exampleAddress} 这样。`);
  }
  if (provider.servers.has(domain)) return address;
  const other = PROVIDERS.find((item) => item.servers.has(domain));
  throw new MailError('invalid_input', other ? `这是 ${other.name}的地址，这里只能连接 ${provider.name}。` : provider.onlyThese);
}

/** 授权码一般是 16 位，复制时常带空格。长度不强求，免得邮箱改了规则就用不了。大小写要原样保留。 */
export function parseAuthCode(input: string, provider: Provider): string {
  const code = input.normalize('NFKC').replace(/[\s\u200b\ufeff]+/g, '');
  if (!code) throw new MailError('invalid_input', '请填写授权码。');
  if (!/^[a-z0-9]{8,64}$/i.test(code)) throw new MailError('invalid_input', provider.notACode);
  return code;
}

/** 发件人名字，对方收信时会看到。不填就只显示地址。 */
export function parseDisplayName(input: string | undefined): string {
  return oneLine(input ?? '').replace(/["<>\\]/g, '').slice(0, 60);
}
