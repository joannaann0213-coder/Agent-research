// 生成可以直接用的成品：npm run build
//   plugin/   Claude Code 插件（仓库根目录的 .claude-plugin/marketplace.json 指向它）
//   desktop/  Claude 桌面版扩展，双击安装
//   cloud/    云端服务，可以直接部署到 Vercel 或 Docker
import { existsSync } from 'node:fs';
import { mkdir, readdir, readFile, rm, writeFile } from 'node:fs/promises';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { Client } from '@modelcontextprotocol/sdk/client/index.js';
import { InMemoryTransport } from '@modelcontextprotocol/sdk/inMemory.js';
import { build } from 'esbuild';
import { VERSION } from '../src/constants.ts';
import { HELPERS } from '../src/http/relay.ts';
import { createZip } from '../src/http/zip-writer.ts';
import { MailPool } from '../src/mail/client.ts';
import { createMailServer } from '../src/mcp/server.ts';
import { desktopManifest, LICENSE, localPluginFiles, marketplaceManifest } from '../src/plugin/content.ts';
import { QQ } from '../src/providers.ts';

const root = fileURLToPath(new URL('..', import.meta.url));
const at = (...parts) => join(root, ...parts);

async function write(path, content) {
  await mkdir(dirname(path), { recursive: true });
  await writeFile(path, content);
}

/** 读中文 PDF 要用的字符对照表直接放进代码，成品就不用带上百个小文件。 */
const embedCharacterMaps = {
  name: 'embed-character-maps',
  setup({ onLoad }) {
    onLoad({ filter: /[\\/]src[\\/]pdf[\\/]cmaps\.ts$/ }, async () => {
      const folder = at('node_modules/pdfjs-dist/cmaps');
      const names = (await readdir(folder)).filter((name) => name.endsWith('.bcmap')).sort();
      const maps = await Promise.all(names.map(async (name) => [name, (await readFile(join(folder, name))).toString('base64')]));
      return {
        loader: 'js',
        contents: `const MAPS = ${JSON.stringify(Object.fromEntries(maps), null, 2)};
export function characterMap(filename) {
  return Object.hasOwn(MAPS, filename) ? new Uint8Array(Buffer.from(MAPS[filename], 'base64')) : null;
}
`,
      };
    });
  },
};

/** 把源代码和用到的库合成一个文件。不压缩，方便别人检查里面有什么。 */
async function bundle(entry) {
  const result = await build({
    absWorkingDir: root,
    entryPoints: [entry],
    plugins: [embedCharacterMaps],
    bundle: true,
    write: false,
    outfile: 'out.mjs',
    platform: 'node',
    format: 'esm',
    target: 'node20',
    charset: 'utf8',
    legalComments: 'none',
    metafile: true,
    banner: {
      js: `// 由 qq-mail/scripts/build.mjs 生成，不要手改。源代码在 qq-mail/src，第三方库的许可见 THIRD_PARTY_LICENSES.txt。
import { createRequire as __createRequire } from 'node:module';
const require = __createRequire(import.meta.url);`,
    },
  });
  const packages = new Set();
  for (const file of Object.keys(Object.values(result.metafile.outputs)[0].inputs)) {
    const match = /^(.*node_modules\/(?:@[^/]+\/)?[^/]+)\//.exec(file);
    if (match) packages.add(match[1]);
  }
  return { code: Buffer.from(result.outputFiles[0].contents), packages };
}

async function collectLicenses(...bundles) {
  const sections = [];
  for (const path of [...new Set(bundles.flatMap((item) => [...item.packages]))].sort()) {
    const { name, version, license, author } = JSON.parse(await readFile(at(path, 'package.json'), 'utf8'));
    const file = (await readdir(at(path))).find((item) => /^(?:licen[cs]e|copying)(?:\.|$)/i.test(item));
    const text = file ? (await readFile(at(path, file), 'utf8')).trim() : `(${license}; ${typeof author === 'string' ? author : (author?.name ?? name)})`;
    if (!license && !file) throw new Error(`${name} 没有写明许可证`);
    sections.push(`${name} ${version} (${license ?? 'see below'})\n\n${text}`);
    if (name === 'pdfjs-dist') {
      sections.push(`Adobe CMap resources, included in pdfjs-dist (BSD-3-Clause)\n\n${(await readFile(at(path, 'cmaps/LICENSE'), 'utf8')).trim()}`);
      sections.push(`core-js, included in pdfjs-dist (MIT)\n\nCopyright (c) 2013-2025 Denis Pushkarev (zloirock.ru), 2025-2026 CoreJS Company (core-js.io)\n\n${LICENSE.slice(LICENSE.indexOf('Permission')).trim()}`);
    }
  }
  return `This product bundles the following open source packages.\n\n${sections.join(`\n\n${'-'.repeat(72)}\n\n`)}\n`;
}

/** 工具清单直接问服务要，免得两边写得不一样。 */
async function listTools() {
  const server = createMailServer({ pool: new MailPool({ provider: QQ }), account: () => { throw new Error('只列工具'); }, permissions: { organize: true, send: true }, saveAttachment: async () => '' });
  const client = new Client({ name: 'build', version: VERSION });
  const [a, b] = InMemoryTransport.createLinkedPair();
  await Promise.all([server.connect(a), client.connect(b)]);
  const { tools } = await client.listTools();
  await client.close();
  return tools.map(({ name, title }) => ({ name, description: name.startsWith('send_') ? `${title}（要先打开「允许直接发送邮件」）` : title }));
}

const { version } = JSON.parse(await readFile(at('package.json'), 'utf8'));
if (version !== VERSION) throw new Error(`package.json 是 ${version}，src/constants.ts 是 ${VERSION}，请改成一致`);

const icon = await readFile(at('assets/icon.png'));
const [local, cloud, pdf] = await Promise.all([bundle('src/entry/stdio.ts'), bundle('src/entry/cloud.ts'), bundle('src/pdf/worker.ts')]);
const [localLicenses, cloudLicenses] = await Promise.all([collectLicenses(local, pdf), collectLicenses(cloud, pdf)]);

await rm(at('plugin'), { recursive: true, force: true });
const pluginFiles = {
  ...localPluginFiles(),
  '.claude-plugin/icon.png': icon,
  'server/index.mjs': local.code,
  'server/pdf.mjs': pdf.code,
  'THIRD_PARTY_LICENSES.txt': localLicenses,
};
for (const [name, content] of Object.entries(pluginFiles)) await write(at('plugin', name), content);
await write(at('..', '.claude-plugin', 'marketplace.json'), marketplaceManifest());

await rm(at('desktop'), { recursive: true, force: true });
const desktopFiles = {
  'manifest.json': desktopManifest(await listTools()),
  'icon.png': icon,
  'server/index.mjs': local.code,
  'server/pdf.mjs': pdf.code,
  LICENSE,
  'THIRD_PARTY_LICENSES.txt': localLicenses,
};
// 不压缩：有用户报告，Windows 上的 Claude 桌面版 1.12603.1 遇到压缩过的大文件会卡住，装不上也不提示
await write(at('desktop', 'qq-mail.mcpb'), createZip(desktopFiles, { compress: false }));

if (!existsSync(at('cloud/vercel.json'))) throw new Error('缺少 cloud/vercel.json');
await rm(at('cloud/server'), { recursive: true, force: true });
await write(at('cloud/server/index.mjs'), cloud.code);
await write(at('cloud/server/pdf.mjs'), pdf.code);
// 另外几份和主程序一样，只是各在各的机器上运行
for (const file of await readdir(at('cloud/api'))) if (file !== 'index.mjs') await rm(at('cloud/api', file));
for (const path of HELPERS) {
  await write(at(`cloud${path}.mjs`), "// 和 index.mjs 一样的另一份，由 scripts/build.mjs 生成。用处见 src/http/relay.ts。\nexport { default } from '../server/index.mjs';\n");
}
await write(at('cloud/LICENSE'), LICENSE);
await write(at('cloud/THIRD_PARTY_LICENSES.txt'), cloudLicenses);

const size = (bytes) => `${(bytes / 1024 / 1024).toFixed(1)} MB`;
console.log(`QQ 邮箱 ${VERSION}
  plugin/server/index.mjs  ${size(local.code.length)}
  cloud/server/index.mjs   ${size(cloud.code.length)}
  （两处的 pdf.mjs 都是   ${size(pdf.code.length)}）
  desktop/qq-mail.mcpb     ${size((await readFile(at('desktop/qq-mail.mcpb'))).length)}`);
