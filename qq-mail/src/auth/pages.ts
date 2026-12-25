import { html, type Page, STAMP } from '../http/layout.ts';
import { type Connector, listDomains } from '../providers.ts';
import { askerOf } from './oauth.ts';

/** 授权页：用户在这里填邮箱、授权码，决定允许对方（Claude、ChatGPT 或本机程序）做什么。 */

export interface ConsentForm {
  address: string;
  displayName: string;
  organize: boolean;
  send: boolean;
}

export const EMPTY_FORM: ConsentForm = { address: '', displayName: '', organize: true, send: false };

export interface ConsentError {
  message: string;
  field: 'address' | 'auth_code' | null;
  tips?: string[];
  /** 邮件服务器的原话，折叠起来，排查问题时才看。 */
  serverText?: string;
}

/** 授权页的标题。连好几个时写明是第几个，免得填错。 */
export const consentTitle = ({ provider, number }: Connector): string => (number === 1 ? `连接 ${provider.name}` : `连接第 ${number} 个 ${provider.name}`);

export function consentPage(options: { connector: Connector; sealedRequest: string; redirectUri: string; host: string; form: ConsentForm; error?: ConsentError | undefined }): Page {
  const { connector, sealedRequest, redirectUri, host, form, error } = options;
  const { provider } = connector;
  const { name } = provider;
  const title = consentTitle(connector);
  const target = new URL(redirectUri);
  const asker = askerOf(redirectUri);
  // 前后的空格是中文和英文名字之间的间隔
  const app = asker === 'Claude' || asker === 'ChatGPT' ? ` ${asker} ` : '这个程序';
  const invalid = (field: ConsentError['field']): string => (error?.field === field ? ' aria-invalid="true" aria-describedby="error"' : '');
  const checked = (value: boolean): string => (value ? ' checked' : '');

  const source =
    asker === 'local'
      ? `<p class="warn"><b>请求来自这台电脑上的程序（${html(target.host)}）。</b><br>只有你刚才在自己电脑的程序（比如 Claude Code 或 Codex）里点了连接，才继续。不确定就点「取消」。</p>`
      : `<p class="asker">请求来自 <b>${html(target.hostname)}</b>。只有你刚才在${app}里点了「连接」，才继续填写；别人发来的链接不要填。</p>`;

  return {
    title,
    status: error ? 400 : 200,
    leavesSite: true,
    body: `<main><div class="letter"><div class="inner">
<header><div><h1>${title}</h1><p>连上以后，在${app}里说一句话，就能查信、读信、写草稿。</p></div>${STAMP}</header>
${source}
${error ? failure(error, name) : ''}
<form method="post" action="${connector.path}/authorize" id="form" autocomplete="off">
<input type="hidden" name="request" value="${html(sealedRequest)}">
<input type="hidden" name="time_zone" id="zone" value="">
<div class="field">
<label class="name" for="address">${name}地址</label>
<input type="text" inputmode="email" id="address" name="address" value="${html(form.address)}" placeholder="${provider.exampleAddress}" maxlength="100" autocapitalize="none" autocorrect="off" spellcheck="false" required${invalid('address')}>
<p class="hint">支持 ${listDomains(provider)}</p>
</div>
<div class="field">
<label class="name" for="code">授权码</label>
<div class="withbutton"><input type="password" id="code" name="auth_code" maxlength="100" placeholder="${provider.codeHint}" autocomplete="off" autocapitalize="none" autocorrect="off" spellcheck="false" required${invalid('auth_code')}><button type="button" id="show" hidden>显示</button></div>
<details open>
<summary>怎么拿到授权码</summary>
<ol>
<li>用电脑打开 <a href="https://${provider.webmail}" target="_blank" rel="noopener noreferrer">${provider.webmail}</a> 并登录。</li>
${provider.codeSteps.map((step) => `<li>${step}</li>`).join('\n')}
</ol>
<p class="fine">${[
      provider.codeNote,
      `想让${app}看到 30 天以前的邮件：在同一项服务的设置里，${provider.showAll}并保存。`,
      provider.helpUrl && `<a href="${provider.helpUrl}" target="_blank" rel="noopener noreferrer">${name}官方说明</a>`,
    ].filter(Boolean).join('<br>')}</p>
</details>
</div>
<h2>允许${app}做什么</h2>
<label class="check"><input type="checkbox" checked disabled><span>查找和阅读邮件<small>必需。读信不会把邮件标成已读。</small></span></label>
<label class="check"><input type="checkbox" name="organize" value="1"${checked(form.organize)}><span>写草稿和整理邮件<small>包括标记和移动。删除只是放进「已删除」，不会彻底删掉。</small></span></label>
<label class="check"><input type="checkbox" name="send" value="1"${checked(form.send)}><span>直接发送邮件<small>不勾选时只能写草稿，由你自己检查后发送。</small></span></label>
<details${form.displayName ? ' open' : ''}>
<summary>发件人名字（选填）</summary>
<input type="text" name="display_name" id="display" aria-label="发件人名字" value="${html(form.displayName)}" maxlength="60" placeholder="对方收信时看到的名字">
<p class="hint last">不填就只显示邮箱地址。</p>
</details>
<div class="actions">
<button class="main" type="submit" id="submit">同意并连接</button>
<button type="submit" name="action" value="cancel" formnovalidate>取消</button>
</div>
</form>
<p class="fine">授权码加密后存在${app}的连接凭据里，这个网站不保存授权码，也不保存邮件。想断开时，在${app}里断开连接，或者到 ${name}停用这个授权码。</p>
<p class="fine">这个页面由 <b>${html(host)}</b> 提供，不是${provider.company}、Anthropic 或 OpenAI 的官方页面。请确认这是你自己或你信任的人搭建的，再填写授权码。</p>
</div></div></main>`,
    script: `
try{document.getElementById('zone').value=Intl.DateTimeFormat().resolvedOptions().timeZone||''}catch(e){}
(function(){
var code=document.getElementById('code'),show=document.getElementById('show'),form=document.getElementById('form'),submit=document.getElementById('submit'),error=document.getElementById('error');
show.hidden=false;
show.addEventListener('click',function(){var hidden=code.type==='password';code.type=hidden?'text':'password';show.textContent=hidden?'隐藏':'显示'});
var busy=false;
form.addEventListener('submit',function(event){
  if(busy){event.preventDefault();return}
  if(event.submitter&&event.submitter.value==='cancel')return;
  busy=true;code.type='password';submit.textContent='正在向 ${name}验证…';submit.setAttribute('aria-disabled','true');submit.style.opacity='.65';
});
window.addEventListener('pageshow',function(){busy=false;submit.textContent='同意并连接';submit.removeAttribute('aria-disabled');submit.style.opacity=''});
if(error)error.scrollIntoView({block:'center'});
})();`,
  };
}

function failure({ message, tips, serverText }: ConsentError, name: string): string {
  return `<div class="warn" id="error" role="alert"><p><b>没有连上：</b>${html(message)}</p>${tips?.length ? `<ul>${tips.map((tip) => `<li>${html(tip)}</li>`).join('')}</ul>` : ''}${
    serverText ? `<details><summary>${name}返回的原话</summary><p class="fine">${html(serverText)}</p></details>` : ''
  }</div>`;
}

/** 出错或缺少设置时的说明页。 */
export function messagePage(title: string, paragraphs: string[], status: number): Page {
  return {
    title,
    status,
    body: `<main><div class="letter"><div class="inner"><header><div><h1>${html(title)}</h1></div>${STAMP}</header>${paragraphs.map((text) => `<p>${html(text)}</p>`).join('')}</div></div></main>`,
  };
}
