import type { FolderRole } from './mail/folders.ts';

export interface NetworkOptions {
  /** 一个域名有几台服务器时，每台等多少毫秒没连上就换下一台。Node 默认 250，跨境线路常常不够。 */
  autoSelectFamilyAttemptTimeout?: number;
  /**
   * 加密握手用哪些算法。Node 默认会带上抗量子算法，握手的第一个包有 1.6 KB，要拆成两段发，
   * 有的服务器等不齐就一直不回应。只用常见的几种，一段就能发完。
   */
  ecdhCurve?: string;
}

/**
 * 支持哪些邮箱。每一家的服务器、文件夹名字、给用户看的说明，以及和别家不一样的脾气都写在这里，
 * 别处只按这张表做事，不再判断是哪一家。
 */
export interface Provider {
  /** 给程序看的名字，也用来区分两个连接器。 */
  id: string;
  /** 给人看的名字。 */
  name: string;
  /** 只用在给程序看的英文出错信息里。 */
  englishName: string;
  /** 部署者换服务器地址用的环境变量，都以它开头。 */
  envPrefix: 'QQMAIL' | 'MAIL163';
  /** 在云端版网站里的位置。QQ 邮箱最早，放在根目录，这样早就连上的不受影响。 */
  base: '' | '/163';
  /** 网页和图标的主色，让两个连接器一眼就能分开，免得把授权码填错地方。 */
  theme: 'blue' | 'green';
  /** 运营这个邮箱的公司。授权页要写明「不是它的官方页面」。 */
  company: string;
  /** 支持的后缀，以及各自的服务器。第一个是默认的。 */
  servers: Map<string, { imap: string; smtp: string }>;
  /** 只填了名字、没写后缀时，符合这个样子就补上默认后缀。 */
  bareName: RegExp;
  exampleAddress: string;
  onlyThese: string;
  /** 固定的文件夹名字（小写）。先认名字，再认服务器标注的用途，免得用户自建的文件夹抢了位置。 */
  folders: Map<string, FolderRole>;
  /** 连收信服务器时要用的网络设置。和 Node 默认一样的不写。 */
  network: NetworkOptions;
  /**
   * 收信服务器不回应一部分云端机器的连接，要换一台机器再试。同一时刻从 Vercel 香港连 163，
   * 有的机器马上连上，有的一直没有回应，换地址也没用；它的发信服务器和 QQ 邮箱没有这种情况。
   */
  ignoresSomeMachines: boolean;
  /** 登录以后要再报一次自己是什么程序，否则打不开文件夹。 */
  identifyAfterLogin: boolean;
  /** 发信后服务器会自己在「已发送」存一份，但可能晚一点才出现。没看到时，隔这些时间（毫秒）再看。 */
  sentCopyWaits: number[];
  webmail: string;
  /** 登录网页版以后，怎么拿到授权码。 */
  codeSteps: string[];
  codeHint: string;
  notACode: string;
  /** 关于授权码，另外要提醒的。 */
  codeNote?: string;
  helpUrl?: string;
  /** 网页版里管收信软件的那一页，和在那里怎么让外部软件看到 30 天以前的邮件。 */
  servicePage: string;
  showAll: string;
  /** 登录失败时，工具给出的说明。 */
  loginFailed: string;
  /** 登录失败时，授权页上列出可以检查什么。最可能的原因放前面。 */
  loginTips: (code: string) => string[];
  /** 移动、删除或标记没有生效时怎么办。 */
  changeRefused: string;
}

const QQ_SERVERS = { imap: 'imap.qq.com', smtp: 'smtp.qq.com' };
const TOO_MANY_TRIES = '刚才试了很多次的话，过十几分钟再试。';

export const QQ: Provider = {
  id: 'qq-mail',
  name: 'QQ 邮箱',
  englishName: 'QQ Mail',
  envPrefix: 'QQMAIL',
  base: '',
  theme: 'blue',
  company: '腾讯',
  servers: new Map([['qq.com', QQ_SERVERS], ['vip.qq.com', QQ_SERVERS], ['foxmail.com', QQ_SERVERS]]),
  bareName: /^\d{5,12}$/,
  exampleAddress: '12345678@qq.com',
  onlyThese: '这里只能连接 QQ 个人邮箱：@qq.com、@vip.qq.com 或 @foxmail.com。企业邮箱不支持。',
  folders: new Map([['inbox', 'inbox'], ['sent messages', 'sent'], ['drafts', 'drafts'], ['deleted messages', 'trash'], ['junk', 'junk']]),
  network: {},
  ignoresSomeMachines: false,
  identifyAfterLogin: false,
  sentCopyWaits: [],
  webmail: 'mail.qq.com',
  codeSteps: [
    '点「设置」，再点「账号与安全」里的「安全设置」。',
    '找到「POP3/IMAP/SMTP 服务」，开启它，按提示用手机验证。',
    '点「生成授权码」，复制后粘贴到这里。它只显示一次。',
  ],
  codeHint: '16 位字母，不是 QQ 密码',
  notACode: '这不像授权码。授权码是 16 位字母，在 QQ 邮箱设置里生成，不是 QQ 密码。',
  helpUrl: 'https://help.mail.qq.com/detail/106/985',
  servicePage: 'POP3/IMAP/SMTP',
  showAll: '把「收取选项」改成「全部」',
  loginFailed:
    '登录 QQ 邮箱失败。常见原因：授权码不对或已经失效（改过 QQ 密码后旧授权码会作废）；邮箱设置里没有开启 IMAP/SMTP 服务；短时间内登录太频繁；从境外网络登录被拦下（比如开着 VPN）。' +
    '请到网页版 QQ 邮箱「设置 → 账号与安全」检查，必要时重新生成授权码。',
  loginTips: (code) => [
    code.length === 16 ? '授权码有没有复制错？它不是 QQ 密码。' : `授权码是 16 位字母，你填的是 ${code.length} 位，可能没复制完整。`,
    '改过 QQ 密码的话，旧授权码会作废，要重新生成一个。',
    '「POP3/IMAP/SMTP 服务」要保持开启。',
    TOO_MANY_TRIES,
  ],
  changeRefused: '请到网页版「设置 → 账号与安全」看看是不是勾选了「禁止收信软件删信」。',
};

/** 网易的个人邮箱。三个后缀用的是同一套系统，只是服务器地址不同。 */
export const NETEASE: Provider = {
  id: '163-mail',
  name: '163 邮箱',
  englishName: '163 Mail',
  envPrefix: 'MAIL163',
  base: '/163',
  theme: 'green',
  company: '网易',
  servers: new Map([
    ['163.com', { imap: 'imap.163.com', smtp: 'smtp.163.com' }],
    ['126.com', { imap: 'imap.126.com', smtp: 'smtp.126.com' }],
    ['yeah.net', { imap: 'imap.yeah.net', smtp: 'smtp.yeah.net' }],
  ]),
  bareName: /^[a-z0-9][a-z0-9._-]{4,30}$/,
  exampleAddress: 'name@163.com',
  onlyThese: '这里只能连接网易的个人邮箱：@163.com、@126.com 或 @yeah.net。企业邮箱和 VIP 邮箱不支持。',
  folders: new Map([['inbox', 'inbox'], ['已发送', 'sent'], ['草稿箱', 'drafts'], ['已删除', 'trash'], ['垃圾邮件', 'junk']]),
  network: { autoSelectFamilyAttemptTimeout: 3_000, ecdhCurve: 'X25519:P-256:P-384' },
  ignoresSomeMachines: true,
  identifyAfterLogin: true,
  sentCopyWaits: [1_000, 2_000, 3_000],
  webmail: 'mail.163.com',
  codeSteps: [
    '点页面上方的「设置」，再点「POP3/SMTP/IMAP」。',
    '找到「IMAP/SMTP服务」，点「开启」，按提示用手机验证。',
    '复制页面给出的授权码，粘贴到这里。它只显示一次。',
  ],
  codeHint: '一般是 16 位，不是邮箱密码',
  notACode: '这不像授权码。授权码一般是 16 位字母和数字，在 163 邮箱设置里生成，不是邮箱密码。',
  codeNote: '授权码大约半年会过期。过期后重新生成一个，再连接一次就行。',
  servicePage: 'POP3/SMTP/IMAP',
  showAll: '把收取范围改成「收取全部邮件」',
  loginFailed:
    '登录 163 邮箱失败。常见原因：授权码不对，或者已经过期、被停用；邮箱设置里没有开启 IMAP/SMTP 服务；短时间内登录太频繁；163 邮箱觉得登录地点不对，拦下了。' +
    '请到网页版 163 邮箱「设置 → POP3/SMTP/IMAP」检查，必要时重新生成授权码，再重新连接。',
  loginTips: (code) => [
    code.length === 16 ? '授权码有没有复制错？它不是邮箱密码，大小写也要一样。' : `授权码一般是 16 位，你填的是 ${code.length} 位，可能没复制完整。`,
    '「IMAP/SMTP服务」要保持开启。',
    '授权码会过期（大约半年）。过期了就重新生成一个。',
    TOO_MANY_TRIES,
  ],
  changeRefused: '请过一会儿再试，或者到网页版 163 邮箱里操作。',
};

export const PROVIDERS: Provider[] = [QQ, NETEASE];

/**
 * 网站里的一个连接器，一个只管一个邮箱。同一家有好几个邮箱时，每个用单独的网址，
 * 免得 AI 应用把它们当成同一个，连上第二个就顶掉第一个。
 */
export interface Connector {
  provider: Provider;
  /** 第几个，最多 9 个。 */
  number: number;
  /** 在网站里的位置：第一个是 /163，第二个是 /163/2。 */
  path: string;
  /** 给人看的名字：163 邮箱、163 邮箱 2。 */
  name: string;
  /** 给程序看的名字：163-mail、163-mail-2。 */
  id: string;
}

export const MAX_CONNECTORS = 9;

export function connectorOf(provider: Provider, number = 1): Connector {
  if (number === 1) return { provider, number, path: provider.base, name: provider.name, id: provider.id };
  return { provider, number, path: `${provider.base}/${number}`, name: `${provider.name} ${number}`, id: `${provider.id}-${number}` };
}

/** 具体的一个邮箱：哪一家的、哪个地址。还不知道地址时是空的。 */
export interface Owner {
  provider: Provider;
  address: string;
}

/** 「163 邮箱（name@163.com）」。同一家的邮箱连了好几个时，要靠地址分清楚。 */
export const labelOf = ({ provider, address }: Owner): string => (address ? `${provider.name}（${address}）` : provider.name);

/** 「@qq.com、@vip.qq.com、@foxmail.com」这样的写法。 */
export const listDomains = (provider: Provider): string => [...provider.servers.keys()].map((domain) => `@${domain}`).join('、');
