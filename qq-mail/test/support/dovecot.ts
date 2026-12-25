import { type ChildProcess, spawn } from 'node:child_process';
import { chmodSync, mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { connect, createServer } from 'node:net';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

export interface Dovecot {
  port: number;
  stop(): Promise<void>;
}

/** 测试用的邮箱账号。授权码是假的。 */
export const TEST_USER = 'tester@qq.com';
export const TEST_USER_163 = 'tester@163.com';
/** 同一个服务器上的另一个账号。 */
export const SECOND_USER = 'second@foxmail.com';
export const SECOND_USER_163 = 'second@163.com';
export const TEST_USER_126 = 'tester@126.com';
export const SECOND_CODE = 'ponmlkjihgfedcba';
export const TEST_CODE = 'abcdefghijklmnop';

/** 测试数据放在项目的 test/.tmp 里（已加入 .gitignore），用完删除。邮件进程以 nobody 运行，所以路径要能访问到。 */
export function createTestDir(): { dir: string; remove: () => void } {
  const base = join(dirname(fileURLToPath(import.meta.url)), '..', '.tmp');
  mkdirSync(base, { recursive: true });
  const dir = mkdtempSync(join(base, 'run-'));
  chmodSync(dir, 0o755);
  return { dir, remove: () => rmSync(dir, { recursive: true, force: true }) };
}

export async function freePort(): Promise<number> {
  return await new Promise((resolve, reject) => {
    const server = createServer();
    server.once('error', reject);
    server.listen(0, '127.0.0.1', () => {
      const address = server.address();
      server.close(() => resolve(typeof address === 'object' && address ? address.port : 0));
    });
  });
}

/**
 * 在临时目录里启动一个真实的 IMAP 服务器（明文，只监听本机；外面再套一层模仿真实邮箱的 TLS 代理）。
 * 需要以 root 运行，适合容器和 CI。
 */
export async function startDovecot(dir: string, users: Record<string, string>, folders: { name: string; use?: string }[]): Promise<Dovecot> {
  const port = await freePort();
  const home = join(dir, 'mail');
  mkdirSync(home, { recursive: true });
  chmodSync(home, 0o777);
  writeFileSync(join(dir, 'users'), Object.entries(users).map(([user, code]) => `${user}:{PLAIN}${code}::::::`).join('\n'));
  writeFileSync(
    join(dir, 'dovecot.conf'),
    `
base_dir = ${dir}/run
state_dir = ${dir}/state
log_path = ${dir}/dovecot.log
protocols = imap
listen = 127.0.0.1
ssl = no
disable_plaintext_auth = no
auth_mechanisms = plain login
auth_username_format = %Lu
auth_failure_delay = 0 secs
mail_location = maildir:~/Maildir:LAYOUT=fs
mail_uid = nobody
mail_gid = nogroup
first_valid_uid = 1
first_valid_gid = 1
default_login_user = nobody
default_internal_user = root
default_internal_group = root
namespace inbox {
  inbox = yes
  separator = /
${folders.map(({ name, use }) => `  mailbox "${name}" {\n    auto = subscribe\n${use ? `    special_use = ${use}\n` : ''}  }\n`).join('')}}
passdb {
  driver = passwd-file
  args = ${dir}/users
}
userdb {
  driver = static
  args = uid=nobody gid=nogroup home=${home}/%u
}
# 关掉「登录失败越多、等得越久」的惩罚，测试才跑得快
service anvil {
  unix_listener anvil-auth-penalty {
    mode = 0
  }
}
service imap-login {
  inet_listener imap {
    port = ${port}
  }
  inet_listener imaps {
    port = 0
  }
}
`,
  );

  const child: ChildProcess = spawn('dovecot', ['-F', '-c', join(dir, 'dovecot.conf')], { stdio: ['ignore', 'inherit', 'inherit'] });
  let exited = false;
  child.once('exit', () => {
    exited = true;
  });
  for (let i = 0; ; i++) {
    if (exited) throw new Error(`Dovecot 没能启动，日志在 ${dir}/dovecot.log`);
    if (await canConnect(port)) break;
    if (i > 100) throw new Error('Dovecot 启动超时');
    await new Promise((resolve) => setTimeout(resolve, 50));
  }
  return {
    port,
    stop: async () => {
      if (exited) return;
      const done = new Promise((resolve) => child.once('exit', resolve));
      child.kill('SIGTERM');
      await done;
    },
  };
}

async function canConnect(port: number): Promise<boolean> {
  return await new Promise((resolve) => {
    const socket = connect(port, '127.0.0.1');
    socket.once('data', () => {
      socket.destroy();
      resolve(true);
    });
    socket.once('error', () => resolve(false));
    socket.setTimeout(500, () => {
      socket.destroy();
      resolve(false);
    });
  });
}
