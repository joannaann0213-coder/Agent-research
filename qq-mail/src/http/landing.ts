import { consentTitle } from '../auth/pages.ts';
import type { MailEndpoints } from '../constants.ts';
import { type Connector, MAX_CONNECTORS, PROVIDERS, QQ } from '../providers.ts';
import { html, type Page, STAMP } from './layout.ts';

/** 首页，每个连接器各一页：部署好以后打开网址看到的页面，告诉用户怎么把它加进 Claude 或 ChatGPT。base 是这个连接器对外的网址。 */
export function landingPage(options: { connector: Connector; base: string; problems: string[]; restricted: boolean; endpoints: MailEndpoints }): Page {
  const { connector, base, problems, endpoints } = options;
  const { provider, number } = connector;
  const { name } = provider;
  if (problems.length > 0) {
    return {
      title: '邮箱连接器',
      status: 503,
      body: `<main><div class="letter"><div class="inner">
<header><div><h1>还差一步</h1><p>服务已经部署好了，但设置没填完整，暂时不能用。</p></div>${STAMP}</header>
<div class="warn">${problems.map((problem) => `<p>${html(problem)}</p>`).join('')}</div>
<h2>在 Vercel 里怎么补</h2>
<ol>
<li>打开 <a href="https://vercel.com/dashboard" target="_blank" rel="noopener noreferrer">Vercel</a>，点进这个项目。</li>
<li>点「Settings」（设置），再点「Environment Variables」（环境变量），添加上面缺的那一项。</li>
<li>回到「Deployments」（部署记录），点最新一条右边的「…」，选「Redeploy」（重新部署）。</li>
</ol>
<p class="fine">用 Docker 部署的：补上环境变量，再重启容器。</p>
</div></div></main>`,
    };
  }
  const url = `${base}/mcp`;
  const first = number === 1;
  const tabs = PROVIDERS.map((item) => `<a href="${item.base || '/'}"${item === provider ? ` aria-current="${first ? 'page' : 'true'}"` : ''}>${item.name}</a>`).join('');
  const intro = first ? `已经部署好了。把下面的地址加进 Claude、ChatGPT 或 Codex，就能连上你的 ${name}。` : `这个地址给第 ${number} 个 ${name}用。步骤和第一个一样，只是名字和地址不同。`;
  const next = number < MAX_CONNECTORS ? `<p class="fine">还有别的 ${name}？一个地址只连一个邮箱，<a href="${provider.base}/${number + 1}">第 ${number + 1} 个用这个地址</a>。</p>` : '';
  /** 名字以数字结尾时，和后面的中文隔开。 */
  const called = first ? name : `${connector.name} `;
  return {
    title: `${called}连接器`,
    body: `<main><nav class="tabs" aria-label="选择邮箱">${tabs}</nav><div class="letter"><div class="inner">
<header><div><h1>${name}连接器${first ? '' : `<span class="whole">（第 ${number} 个）</span>`}</h1><p>${intro}</p></div>${STAMP}</header>
<h2>连接地址</h2>
<div class="withbutton"><p class="address" id="url">${html(url)}</p><button type="button" id="copy" hidden>复制</button></div>
${next}<h2>加进 Claude</h2>
<ol>
<li>打开 <a href="https://claude.ai/customize/connectors" target="_blank" rel="noopener noreferrer">Claude 的连接器页面</a>。手机上请用浏览器打开，App 里可能没有下面的按钮。</li>
<li>点「Add」（添加），选「Add custom connector」（添加自定义连接器）。也可能是先选「Custom」，再选「Web」。</li>
<li>粘贴上面的地址，点「Continue」（继续）和「Add」（添加）。</li>
<li>点「Connect」（连接），在弹出的页面里填邮箱和授权码。</li>
<li>新开一个对话，说「检查一下 ${called}连上了吗」。同一个账号在手机、网页和电脑上都能用。</li>
</ol>
<h2>加进 ChatGPT</h2>
<ol>
<li>用电脑上的浏览器打开 <a href="https://chatgpt.com/plugins" target="_blank" rel="noopener noreferrer">ChatGPT 的插件页面</a>。手机 App 里不能添加。</li>
<li>点「+」，选「Add custom MCP server」（添加自定义 MCP 服务器）。</li>
<li>名字填「${connector.name}」，粘贴上面的地址，认证方式选「OAuth」。勾选「I understand and want to continue」（我了解并继续），再点「Create as a plugin」（创建为插件）。</li>
<li>按提示点「Connect」（连接）和「Install」（安装），哪个先出现就先点哪个。弹出「${consentTitle(connector)}」的页面时，填邮箱和授权码。</li>
<li>新开一个对话，输入「@」选中它，说「检查一下 ${called}连上了吗」。</li>
</ol>
<p class="fine">想让 dot 也能用：dot 用的是你账号里装好的插件。在手机 App 里打开 dot 的资料页，点「Customize」→「Plugins」，看看里面有没有「${connector.name}」。<br>能不能添加、能不能写草稿，要看你的 ChatGPT 套餐。</p>
<h2>加进 Codex</h2>
<ol>
<li>在电脑上打开 Codex 的「Settings」（设置），点「MCP servers」，再点「Add server」（添加服务器）。</li>
<li>名字填 <code>${connector.id}</code>（不能用中文），类型选「Streamable HTTP」，粘贴上面的地址。保存后点「Restart」（重启）。</li>
<li>点它旁边的「Authenticate」（登录），在弹出的页面里填邮箱和授权码。</li>
</ol>
<h2>能不能连上 ${name}</h2>
<dl class="state">
<dt>收信服务器 ${html(endpoints.imapHost)}</dt><dd id="imap">检查中…</dd>
<dt>发信服务器 ${html(endpoints.smtpHost)}</dt><dd id="smtp">检查中…</dd>
</dl>
<p id="later" hidden>连不上和你的网络没有关系，过十几分钟再打开这一页看看。</p>
${connector.path === QQ.base ? PLUGIN : ''}<p class="fine">这是自己搭建的服务，不是${provider.company}、Anthropic 或 OpenAI 的官方页面。${options.restricted ? '只有名单里的邮箱可以连接。' : ''}</p>
</div></div></main>`,
    script: `
(function(){
var copy=document.getElementById('copy'),url=document.getElementById('url');
if(navigator.clipboard){copy.hidden=false;copy.addEventListener('click',function(){navigator.clipboard.writeText(url.textContent).then(function(){copy.textContent='已复制';setTimeout(function(){copy.textContent='复制'},2000)},function(){copy.textContent='请手动复制'})})}
function show(id,ok){var el=document.getElementById(id);el.textContent=ok?'能连上':'连不上';el.className=ok?'good':'bad';if(!ok)document.getElementById('later').hidden=false}
fetch('${provider.base}/status').then(function(r){return r.json()}).then(function(s){show('imap',s.imap);show('smtp',s.smtp)}).catch(function(){show('imap',false);show('smtp',false)});
})();`,
  };
}

/** 插件里的使用技巧只写了 QQ 邮箱的。 */
const PLUGIN = `<h2>在 Claude 里也可以装成插件</h2>
<p>插件里已经填好了上面的地址，还带一份使用技巧，让 Claude 更懂怎么处理邮件。下载后在 <a href="https://claude.ai/customize/plugins/yours" target="_blank" rel="noopener noreferrer">Claude 的插件页面</a>点「Add」（添加），选「Upload plugin」（上传插件）。装了插件就不用再单独加连接器。</p>
<p><a class="button" href="/plugin.zip" download="qq-mail-plugin.zip">下载插件</a></p>
`;
