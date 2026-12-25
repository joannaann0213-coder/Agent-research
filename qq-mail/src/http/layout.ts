import { randomBytes } from 'node:crypto';
import type { Provider } from '../providers.ts';

/** 网页外壳。只用系统字体，不加载任何外部资源（国内也能打开），脚本和样式都带一次性口令。 */

export const html = (value: string): string => value.replace(/[&<>"']/g, (char) => `&#${char.charCodeAt(0)};`);

export interface Page {
  title: string;
  body: string;
  script?: string;
  /** 表单提交后会离开这个网站（授权页）。 */
  leavesSite?: boolean;
  status?: number;
}

export function renderPage(page: Page, provider: Provider): Response {
  const nonce = randomBytes(16).toString('base64');
  const document = `<!DOCTYPE html>
<html lang="zh-CN" class="${provider.theme}">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover">
<meta name="robots" content="noindex">
<title>${html(page.title)}</title>
<link rel="icon" href="${provider.base}/icon.png" type="image/png">
<style nonce="${nonce}">${STYLE}</style>
</head>
<body>
${page.body}
${page.script ? `<script nonce="${nonce}">${page.script}</script>` : ''}
</body>
</html>`;
  return new Response(document, {
    status: page.status ?? 200,
    headers: {
      'content-type': 'text/html; charset=utf-8',
      'cache-control': 'no-store',
      'content-security-policy': [
        "default-src 'none'",
        `style-src 'nonce-${nonce}'`,
        `script-src 'nonce-${nonce}'`,
        "img-src 'self'",
        "connect-src 'self'",
        // 浏览器会拿 form-action 检查提交后的每一次跳转，包括 Claude 收到结果后再跳回 App 的那次。
        // 那次的地址由 Claude 决定，写少了会让连接在最后一步失败，所以授权页不设
        ...(page.leavesSite ? [] : ["form-action 'self'"]),
        "frame-ancestors 'none'",
        "base-uri 'none'",
      ].join('; '),
      // same-origin：提交表单时浏览器会带上来源，可以据此拦下别的网站伪造的提交
      'referrer-policy': 'same-origin',
      'x-content-type-options': 'nosniff',
      'x-frame-options': 'DENY',
    },
  });
}

/** 右上角的邮票。 */
export const STAMP = `<div class="stamp" aria-hidden="true"><svg viewBox="0 0 64 64"><rect class="ground" width="64" height="64"/><path d="M9 20h46v28H9z" fill="#fff"/><path class="flap" d="M9 20l23 17 23-17" fill="none" stroke-width="3"/><path d="M9 44h6l-4 4H9zM21 44h6l-4 4h-6zM33 44h6l-4 4h-6zM45 44h6l-4 4h-6z" fill="#d8323c"/></svg></div>`;

const STYLE = `
:root{color-scheme:light dark;--stamp:#1f4e9c;--ground:#1f4e9c;--paper:#fff;--ink:#16213a;--soft:#56617a;--line:#cfd6e4;--hint:#6b7488;--field:#fff;--tint:#f2f5fb;--accent:#1f4e9c;--red:#c4222d;--redtint:#fdeeee;--btn:#1f4e9c;--btnink:#fff;--ok:#1c7c4a}
.green{--stamp:#17704a;--ground:#17704a;--ink:#14261d;--soft:#51645a;--line:#cbdad2;--hint:#64776d;--tint:#eef7f2;--accent:#17704a;--btn:#17704a}
@media(prefers-color-scheme:dark){:root{--ground:#0d1a33;--paper:#17203a;--ink:#eef2fb;--soft:#aab6d0;--line:#3a4768;--hint:#8f9cba;--field:#101830;--tint:#1e2949;--accent:#9dbdf5;--red:#ff9a9a;--redtint:#3a1f2c;--btn:#9dbdf5;--btnink:#0d1a33;--ok:#7bd6a2}
.green{--ground:#0a2116;--paper:#15291f;--ink:#ecf6f0;--soft:#a9c4b6;--line:#37543f;--hint:#8caa9a;--field:#0e1d15;--tint:#1c3629;--accent:#8fdcb4;--btn:#8fdcb4;--btnink:#0a2116}}
*{box-sizing:border-box;min-width:0}
body{margin:0;background:var(--ground);color:var(--ink);font:16px/1.65 "PingFang SC","HarmonyOS Sans SC","MiSans","Microsoft YaHei","Noto Sans SC",system-ui,sans-serif;overflow-x:clip;-webkit-text-size-adjust:100%}
main{width:min(100%,560px);margin:0 auto;padding:max(16px,env(safe-area-inset-top)) max(12px,env(safe-area-inset-right)) max(28px,env(safe-area-inset-bottom)) max(12px,env(safe-area-inset-left))}
.letter{background:var(--paper);border-radius:4px;overflow:clip;box-shadow:0 18px 40px -18px rgb(0 0 0/.55)}
.letter::before{content:"";display:block;height:14px;background:repeating-linear-gradient(135deg,#d8323c 0 16px,#fff 16px 28px,#2f66c4 28px 44px,#fff 44px 56px)}
.inner{padding:24px clamp(18px,5vw,34px) 28px}
header{display:flex;gap:16px;align-items:flex-start;justify-content:space-between}
h1{font-size:clamp(26px,7vw,32px);line-height:1.2;margin:2px 0 8px;font-weight:700}
h2{font-size:18px;line-height:1.4;margin:30px 0 10px}
p{margin:0 0 12px}
a{color:var(--accent);text-underline-offset:3px}
.stamp{flex:none;width:72px;padding:6px;background:radial-gradient(circle at 4px 4px,transparent 2.6px,#fff 3px) -4px -4px/8px 8px;transform:rotate(3deg);filter:drop-shadow(0 1px 1.5px rgb(0 0 0/.35))}
.stamp svg{display:block;width:100%}
.stamp .ground{fill:var(--stamp)}.stamp .flap{stroke:var(--stamp)}
.tabs{display:flex;gap:6px;padding:0 10px}
.tabs a{display:flex;align-items:center;min-height:44px;padding:0 16px;border-radius:8px 8px 0 0;background:rgb(255 255 255/.16);color:#fff;font-weight:600;text-decoration:none}
.tabs a[aria-current]{background:var(--paper);color:var(--ink)}
.tabs a:focus-visible{outline-color:#fff;outline-offset:-4px}
.tabs a[aria-current]:focus-visible{outline-color:var(--accent)}
.asker{margin:14px 0 22px;padding:10px 14px;background:var(--tint);border-radius:6px}
.asker b{overflow-wrap:anywhere}
.warn{background:var(--redtint);border-radius:6px;padding:12px 14px;margin:0 0 20px;overflow-wrap:anywhere}
.warn b{color:var(--red)}
.warn p:last-child{margin-bottom:0}
.warn ul{margin:-6px 0 0;padding:0 0 0 1.2em}
.warn details{background:none;padding:0;margin:6px 0 0}
.warn summary{font-weight:400;font-size:14px;padding:4px 0}
.warn details .fine:last-child{padding-bottom:0}
label.name{display:block;font-weight:600;margin:0 0 6px}
input[type=text],input[type=email],input[type=password]{width:100%;height:48px;padding:0 14px;font:inherit;color:var(--ink);background:var(--field);border:1px solid var(--line);border-radius:6px;-webkit-appearance:none;appearance:none}
::placeholder{color:var(--hint);opacity:1}
input:focus-visible,button:focus-visible,summary:focus-visible,a:focus-visible{outline:3px solid var(--accent);outline-offset:2px}
input[aria-invalid=true]{border:2px solid var(--red)}
.field{margin:0 0 18px}
.withbutton{display:flex;gap:8px}
.withbutton button{flex:none}
.hint{color:var(--soft);font-size:14px;margin:6px 0 0}.hint.last{margin-bottom:14px}
details{margin:10px 0 0;background:var(--tint);border-radius:6px;padding:0 14px}
details .fine:last-child{padding-bottom:14px}
summary{cursor:pointer;padding:11px 0;font-weight:600}
ol{margin:0;padding:0 0 14px 1.4em}
li{margin:0 0 6px}
.check{display:flex;gap:12px;align-items:flex-start;padding:12px 0;border-top:1px solid var(--line);cursor:pointer}
.check:last-of-type{border-bottom:1px solid var(--line)}
.check input{flex:none;width:22px;height:22px;margin:2px 0 0;accent-color:var(--btn)}
.check span{display:block}
.check small{display:block;color:var(--soft);font-size:14px;line-height:1.55}
.actions{display:flex;gap:12px;margin:26px 0 18px}
button{min-height:48px;padding:0 18px;font:inherit;font-weight:600;border-radius:6px;border:1px solid var(--line);background:transparent;color:var(--ink);cursor:pointer}
button.main{flex:1;background:var(--btn);border-color:var(--btn);color:var(--btnink)}
button[disabled]{opacity:.65;cursor:progress}
.fine{color:var(--soft);font-size:14px;margin:0 0 8px}
.withbutton+.fine{margin-top:10px}
.whole{display:inline-block}
.address{font-family:ui-monospace,SFMono-Regular,Menlo,Consolas,monospace;font-size:15px;overflow-wrap:anywhere;background:var(--tint);border-radius:6px;padding:13px 14px;margin:0;flex:1;user-select:all}
.state{display:grid;grid-template-columns:1fr auto;margin:0}
.state dt,.state dd{margin:0;padding:10px 0;border-top:1px solid var(--line)}
.state dd{padding-inline-start:14px;text-align:end;font-weight:600}
.good{color:var(--ok)}.bad{color:var(--red)}
.button{display:inline-flex;align-items:center;min-height:48px;padding:0 18px;border:1px solid var(--line);border-radius:6px;font-weight:600;text-decoration:none;color:var(--ink)}
code{font-family:ui-monospace,SFMono-Regular,Menlo,Consolas,monospace;font-size:.94em;overflow-wrap:anywhere}
@media(max-width:380px){.actions{flex-wrap:wrap}.stamp{width:60px}}
`;
