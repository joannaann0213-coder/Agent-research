import { NETEASE, type Provider, QQ } from '../../src/providers.ts';

/** 一条连接上已经发生过什么。 */
export interface Session {
  loggedIn: boolean;
  /** 登录以后有没有用 ID 命令报过自己是什么程序。 */
  identified: boolean;
}

interface Reply {
  /** 先给出的内容，要自带「* 」。 */
  data?: string;
  answer: string;
}

/** 测试服务器模仿哪一家的脾气。照着真实服务器的回答写的。 */
export interface Flavour {
  provider: Provider;
  user: string;
  folders: { name: string; use?: string }[];
  sent: string;
  greeting: string;
  capabilities: (options: { noMove: boolean }) => string;
  loginOk: string;
  loginFailed: string;
  smtpLoginFailed: { code: number; text: string };
  /** 直接回答，不交给后端。返回 null 表示照常处理。 */
  reply: (command: string, session: Session) => Reply | null;
  /** 把后端回答的一行改成这家的样子；返回 null 表示没有这一行。 */
  rewrite: (line: string) => string | null;
}

export const QQ_SERVER: Flavour = {
  provider: QQ,
  user: 'tester@qq.com',
  folders: [{ name: 'Sent Messages' }, { name: 'Drafts' }, { name: 'Deleted Messages' }, { name: 'Junk' }],
  sent: 'Sent Messages',
  greeting: 'QQMail XMIMAP4Server ready',
  // 行尾真的多一个空格
  capabilities: ({ noMove }) => `IMAP4 IMAP4rev1 XLIST ${noMove ? '' : 'MOVE '}IDLE AUTH=LOGIN AUTH=PLAIN NAMESPACE CHILDREN ID UIDPLUS `,
  loginOk: 'OK Success login ok',
  loginFailed: 'NO Login fail. Account is abnormal, service is not open, password is incorrect, login frequency limited, or system is busy. More information at https://help.mail.qq.com/detail/108/1023',
  smtpLoginFailed: { code: 535, text: 'Login fail. Account is abnormal, service is not open, password is incorrect, login frequency limited, or system is busy.' },
  reply: () => null,
  rewrite: (line) => line,
};

const UNKNOWN = 'BAD Parse command error';

/**
 * 网易用的 Coremail：
 * - 登录以后不用 ID 命令报上名字，就不让打开文件夹，回答「Unsafe Login」。登录前报的不算
 * - 没有 MOVE、NAMESPACE、ENABLE、IDLE，也不认识 LIST 后面的附加要求
 * - STATUS 里只要问到 UIDNEXT 就整条拒绝
 * - 按文字搜索什么都找不到
 * - 打开文件夹时不说 UIDNEXT 和能改哪些标记，编号版本总是 1
 */
export const NETEASE_SERVER: Flavour = {
  provider: NETEASE,
  user: 'tester@163.com',
  folders: [{ name: '草稿箱', use: '\\Drafts' }, { name: '已发送', use: '\\Sent' }, { name: '已删除', use: '\\Trash' }, { name: '垃圾邮件', use: '\\Junk' }, { name: '广告邮件' }, { name: '订阅邮件' }],
  sent: '已发送',
  greeting: 'Coremail System IMap Server Ready(163com[10774b260cc7a37d26d71b52404dcf5c])',
  capabilities: () => 'IMAP4rev1 XLIST SPECIAL-USE ID LITERAL+ STARTTLS XAPPLEPUSHSERVICE UIDPLUS X-CM-EXT-1',
  loginOk: 'OK LOGIN completed',
  loginFailed: 'NO LOGIN Login error or password error',
  smtpLoginFailed: { code: 535, text: 'Error: authentication failed' },
  reply: (command, session) => {
    const name = /^(?:UID )?\w+/i.exec(command)?.[0].toUpperCase() ?? '';
    if (name === 'ID') {
      if (session.loggedIn && /"name" "[^"]+".*"version" "[^"]+"/i.test(command)) session.identified = true;
      return { data: '* ID ("name" "Coremail Imap" "vendor" "Mailtech" "TransID" "xKDXu8K5W2q0Zg==")', answer: 'OK ID completed' };
    }
    if ((name === 'SELECT' || name === 'EXAMINE') && !session.identified) return { answer: `NO ${name} Unsafe Login. Please contact kefu@188.com for help` };
    if (['MOVE', 'UID MOVE', 'NAMESPACE', 'ENABLE', 'IDLE', 'COMPRESS'].includes(name)) return { answer: UNKNOWN };
    if (name === 'LIST' && /\bRETURN\b|^LIST \(/i.test(command)) return { answer: UNKNOWN };
    if (name === 'STATUS' && /\b(?:UIDNEXT|HIGHESTMODSEQ)\b/i.test(command)) return { answer: UNKNOWN };
    if (/^(?:UID )?SEARCH\b.*\b(?:TEXT|BODY|SUBJECT|FROM|TO|CC|HEADER)\b/i.test(command)) return { data: '* SEARCH', answer: 'OK SEARCH completed' };
    return null;
  },
  rewrite: (line) => {
    if (/^\* OK \[(?:UIDNEXT|HIGHESTMODSEQ|PERMANENTFLAGS|UNSEEN)\b/i.test(line)) return null;
    return line
      .replace(/^(\* LIST )\(([^)]*)\) (\S+) "?([^"]+)"?$/i, (_, start: string, flags: string, separator: string, name: string) =>
        `${start}(${flags.split(' ').filter((flag) => !/^\\(?:HasNoChildren|HasChildren|Marked|UnMarked)$/i.test(flag)).join(' ')}) ${separator} "${name}"`)
      .replace(/\b(UIDVALIDITY|APPENDUID|COPYUID) \d+/i, '$1 1');
  },
};
