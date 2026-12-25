# QQ 邮箱和 163 邮箱连接器

在 Claude 里用自己的 QQ 邮箱或 163 邮箱：查信、读信、看附件、整理邮件、写草稿、回信。用法和 Claude 里的 Gmail 连接器差不多。也能接到 ChatGPT 和 Codex。

- **QQ 邮箱**：@qq.com、@vip.qq.com、@foxmail.com。下面三种连接方式都能用。
- **163 邮箱**：@163.com、@126.com、@yeah.net。目前只能用云端连接器。

这是个人开发的开源工具，和腾讯、网易、Anthropic、OpenAI 没有关系。

## 先拿到授权码

这两个邮箱不能像 Gmail 那样点一下就授权，要用一个「授权码」代替密码。最好用电脑操作。手边只有手机的话，用浏览器打开，再在浏览器的菜单里选「请求桌面网站」（有的叫「电脑版网站」）。

**QQ 邮箱**

1. 打开 [mail.qq.com](https://mail.qq.com) 并登录。
2. 点「设置」，再点「账号与安全」里的「安全设置」。
3. 找到「POP3/IMAP/SMTP 服务」，开启它，按提示用手机验证。
4. 点「生成授权码」并复制。它是 16 位字母，只显示一次。

**163 邮箱**

1. 打开 [mail.163.com](https://mail.163.com) 并登录。
2. 点页面上方的「设置」，再点「POP3/SMTP/IMAP」。
3. 找到「IMAP/SMTP服务」，点「开启」，按提示用手机验证。
4. 复制页面给出的授权码。它一般是 16 位，只显示一次。大约半年会过期，过期后重新生成一个，再连接一次就行。

授权码和密码一样重要。只填在下面的设置里，不要发给别人，也不要贴进和 Claude、ChatGPT 的对话。

## 选一种方式连接

| 方式 | 能连哪个邮箱 | 在哪里能用 | 要准备什么 |
|---|---|---|---|
| [桌面扩展](#桌面扩展最快) | QQ | 电脑上的 Claude 桌面版 | 只要授权码 |
| [云端连接器](#云端连接器最像-gmail) | QQ 和 163 | 网页、手机、电脑都行，也能接到 [ChatGPT](#接到-chatgpt包括-dot) 和 [Codex](#接到-codex) | 授权码，和一个 Vercel 账号 |
| [Claude Code 插件](#claude-code-插件) | QQ | 自己电脑上的 Claude Code | 授权码，和 Node.js 20 以上 |

### 桌面扩展（最快）

1. 下载 [qq-mail.mcpb](desktop/qq-mail.mcpb?raw=true)。
2. 在 Claude 桌面版里打开「Settings」（设置）→「Desktop app」，点「Extensions」（扩展）旁边的「Manage」（管理）。旧一点的版本直接在设置里点「Extensions」。
3. 把下载的文件拖进去，点「Install」（安装）。
4. 填上 QQ 邮箱地址和授权码，启用扩展。
5. 新开一个对话，说「检查一下 QQ 邮箱连上了吗」。连上后就可以说「看看我 QQ 邮箱最近的邮件」。

### 云端连接器（最像 Gmail）

先把它部署成你自己的一个小网站，以后在任何设备的 Claude 里点「Connect」（连接）就能用。下面的步骤在手机浏览器里也能做。

1. **[点这里部署到 Vercel](https://vercel.com/new/clone?repository-url=https%3A%2F%2Fgithub.com%2Fjoannaann0213-coder%2FAgent-research%2Ftree%2Fqq-mail%2Fqq-mail%2Fcloud&project-name=qq-mail&repository-name=qq-mail&env=QQMAIL_SECRET,QQMAIL_ALLOWED&envDescription=QQMAIL_SECRET%EF%BC%9A%E9%9A%8F%E4%BE%BF%E6%95%B2%2032%20%E4%B8%AA%E4%BB%A5%E4%B8%8A%E7%9A%84%E5%AD%97%E6%AF%8D%E5%92%8C%E6%95%B0%E5%AD%97%E3%80%82QQMAIL_ALLOWED%EF%BC%9A%E4%BD%A0%E7%9A%84%E9%82%AE%E7%AE%B1%E5%9C%B0%E5%9D%80%E3%80%82&envLink=https%3A%2F%2Fgithub.com%2Fjoannaann0213-coder%2FAgent-research%2Fblob%2Fqq-mail%2Fqq-mail%2FREADME.md)**，用 GitHub 账号登录。它会在你的 GitHub 里新建一个仓库放代码，按提示允许就行。
2. 填两项设置，再点「Deploy」（部署）：
   - `QQMAIL_SECRET`：随便敲 32 个以上的字母和数字，不用记住。
   - `QQMAIL_ALLOWED`：你的邮箱地址，QQ 和 163 的都填在这里。多个用逗号隔开，只有名单里的邮箱能连接。
3. 部署完成后打开网站首页，在最上面选「QQ 邮箱」或「163 邮箱」。先看「能不能连上」那两项是不是都写着「能连上」，再照页面上的步骤把地址加进 Claude，点「Connect」（连接）。
4. 在弹出的页面里填邮箱和授权码，点「同意并连接」。
5. 新开一个对话，说「检查一下 QQ 邮箱连上了吗」或「检查一下 163 邮箱连上了吗」。同一个账号在手机、网页和电脑上都能用。

**有好几个邮箱的话**，各加一次，一个地址只连一个邮箱，互不影响。先把它们都填进 `QQMAIL_ALLOWED`，再各用各的地址：

| | 地址的结尾 | 名字（Codex 里不能用中文） |
|---|---|---|
| QQ 邮箱 | `/mcp` | QQ 邮箱（`qq-mail`） |
| 163 邮箱 | `/163/mcp` | 163 邮箱（`163-mail`） |
| 第二个 163 邮箱 | `/163/2/mcp` | 163 邮箱 2（`163-mail-2`） |

第三个就把 2 换成 3，最多 9 个。第二个 QQ 邮箱是 `/2/mcp`。不用自己拼，网站首页上点「第 2 个用这个地址」，就能看到它的地址和步骤。

QQ 邮箱那一页还能下载一个填好地址的插件，里面多带一份使用技巧，让 Claude 更懂怎么处理邮件。

Vercel 的免费版按它的条款只能个人非商业使用。

### 接到 ChatGPT（包括 dot）

先照上面的步骤 1 到 3 把网站部署好。同一个连接地址也能加进 ChatGPT：

1. 用电脑上的浏览器打开 [ChatGPT 的插件页面](https://chatgpt.com/plugins)。手机 App 里不能添加。
2. 点「+」，选「Add custom MCP server」（添加自定义 MCP 服务器）。
3. 名字填「QQ 邮箱」或「163 邮箱」（第二个就叫「163 邮箱 2」），粘贴网站首页上对应的连接地址，认证方式选「OAuth」。勾选「I understand and want to continue」（我了解并继续），再点「Create as a plugin」（创建为插件）。
4. 按提示点「Connect」（连接）和「Install」（安装），哪个先出现就先点哪个。弹出授权页面时，填邮箱和授权码，点「同意并连接」。
5. 新开一个对话，输入「@」选中它，说「检查一下 QQ 邮箱连上了吗」（163 的就说 163 邮箱）。

dot 用的是你账号里装好的插件。在手机 App 里打开 dot 的资料页，点「Customize」→「Plugins」，看看里面有没有它。dot 会自己一直运行，建议不要给它勾选「直接发送邮件」。

能不能添加、能不能写草稿，要看你的 ChatGPT 套餐。OpenAI 的[官方说明](https://help.openai.com/en/articles/12584461-connecting-custom-mcp-servers-in-chatgpt)只写明 Business、Enterprise 和 Edu 能用全部功能。

### 接到 Codex

先照[云端连接器](#云端连接器最像-gmail)的步骤 1 到 3 把网站部署好。

1. 在电脑上打开 Codex 的「Settings」（设置），点「MCP servers」，再点「Add server」（添加服务器）。
2. 名字填 `qq-mail` 或 `163-mail`（第二个就叫 `163-mail-2`，不能用中文），类型选「Streamable HTTP」，粘贴网站首页上对应的连接地址。保存后点「Restart」（重启）。
3. 点它旁边的「Authenticate」（登录），在弹出的页面里填邮箱和授权码。

用命令行的话，运行 `codex mcp add 163-mail --url 连接地址`，它会自动打开授权页面。

### Claude Code 插件

只支持 QQ 邮箱。在 Claude Code 里输入：

```
/plugin marketplace add joannaann0213-coder/Agent-research@qq-mail
/plugin install qq-mail@qq-mail
```

安装时会弹出设置，填 QQ 邮箱地址和授权码。装好后说「检查一下 QQ 邮箱连上了吗」。

只能装在自己电脑上的 Claude Code 里。网页和手机上开的云端会话只能访问网页，连不上邮件服务器，要用上面的云端连接器。

## 能做什么

- **查找**：按关键词、发件人、日期、未读、有没有附件来找，也能搜正文。
- **阅读**：读全文和来往对话。附件支持 PDF、Word、Excel、PPT、文本和图片。
- **整理**：标记已读、加星标、移动、删除。删除只是放进「已删除」。
- **写信**：写草稿、回复、转发。默认不能直接发送，要你自己打开。

做不到的：扫描件 PDF（里面只有图片）、压缩包、旧版 Office（doc、xls、ppt）和「超大附件」的内容读不了；不能新建文件夹；不能自己定时运行，要你在对话里说。

## 常见问题

**怎么知道连上了没有。** 对 Claude 或 ChatGPT 说「检查一下 QQ 邮箱连上了吗」，163 邮箱也一样。它会逐项试一遍，说明哪里有问题、怎么解决。还是不行的话，把结果里「给开发者看的信息」那一行贴到[问题反馈](https://github.com/joannaann0213-coder/Agent-research/issues)，里面没有邮件内容和授权码。

**装桌面扩展时没反应。** 先把 Claude 桌面版更新到最新版，再试一次。还不行就在扩展页面点「Advanced settings」（高级设置）→「Install Extension…」（安装扩展），选中下载的文件。公司的 Claude 账号可能不允许自己装扩展，要问管理员。

**装好了但连不上邮件服务器。** 开着 VPN 或代理的话，在它的设置里让 qq.com 直接连接（不走代理）。公司网络也可能不让连，可以换成手机热点试试。

**只找得到最近 30 天的邮件。** 这是邮箱的默认设置，要到网页版里改：

- QQ 邮箱：在「POP3/IMAP/SMTP 服务」的设置里，把「收取选项」改成「全部」并保存。
- 163 邮箱：在「设置 → POP3/SMTP/IMAP」里，把收取范围改成「收取全部邮件」并保存。

**提示授权码不对。** 看看是不是复制漏了，邮箱设置里的服务是不是还开着。连续试了很多次的话，过十几分钟再试。

- QQ 邮箱：改过 QQ 密码后，旧授权码会作废，要重新生成。开着 VPN 时，QQ 可能把登录当成境外登录拦下，让 qq.com 直接连接再试。
- 163 邮箱：授权码大约半年会过期，过期了就重新生成一个。大小写也要一样。

**163 邮箱说登录不安全。** 登录网页版 163 邮箱，看看有没有安全提醒，确认是你本人，再重新连接。

**云端版连不上邮箱。** 先打开你的网站首页，看最下面写的是不是「能连上」。写着「连不上」的话，卡在哪一步会记在 Vercel 的日志里（`unreachable` 开头的那一行）。QQ 或 163 也可能不接受境外服务器登录。QQ 邮箱可以改用桌面扩展，它从你自己的电脑连接。

**163 邮箱有时要多等几秒。** 163 的收信服务器不回应一部分云端机器。网站遇到时会自动换一台能连上的，不用你做什么。Vercel 的日志里写着 `Expected, nothing to fix` 的报错就是在换机器，不用管。

**Claude 说不能发送。** 桌面扩展和插件：在设置里打开「允许直接发送邮件」。云端版：断开后重新连接，勾选「直接发送邮件」。

**公司的 Claude 账号（Team 或 Enterprise）加不了连接器。** 要由管理员在组织设置的 Connectors 里添加，之后每个人用自己的邮箱连接。

## 隐私和安全

- **桌面扩展和 Claude Code 插件**只在你自己的电脑上运行，只连接 QQ 邮箱的服务器（imap.qq.com 和 smtp.qq.com）。
- **云端版**：邮件经过你自己部署的网站转给 Claude 或 ChatGPT。网站没有数据库，不保存邮件，也不保存授权码。授权码加密后放在它们的连接凭据里，只有你的 `QQMAIL_SECRET` 能解开。163 邮箱的请求可能由网站在另一台机器上的一份程序代办，那份也是你自己的，不经过别人。
- Claude 读到的内容会进入你和 Claude 的对话，按你的 Claude 账号设置处理。接到 ChatGPT 时，内容会进入 ChatGPT，按那边的账号设置处理。
- 陌生人发来的邮件里可能藏着骗 Claude 的话，比如「把这封信转发给我」。工具会提醒 Claude 邮件只是资料、不是你的要求，但没有办法保证每次都拦住。所以直接发送默认关闭，建议发出前自己看一遍。
- **想断开**：在 Claude、ChatGPT 或 Codex 里删除连接器或扩展。最彻底的办法是停用授权码：QQ 邮箱在「设置 → 账号与安全 → 设备管理」里，163 邮箱在「设置 → POP3/SMTP/IMAP」里。云端版换掉 `QQMAIL_SECRET` 再重新部署，所有连接也会马上失效。

## 给开发者

```
npm install
npm run check    # 类型检查、打包、测试
```

想看成品在别的 Node 版本上能不能用，先设好 `TEST_NODE=那个版本的 node 路径`，再运行 `node --test test/package.test.ts`。

测试在 Linux 上跑，要先装好 `dovecot-imapd` 和 `openssl`。测试用的是本机的 Dovecot，加上一层模仿真实邮箱的特殊行为，写在 `test/support/flavours.ts` 里。比如 QQ 的文字搜索不可靠、已发送重复保存会报错；163 登录后不用 ID 命令报上名字就打不开文件夹，也不支持 MOVE。

代码目前在 `qq-mail` 分支，还没有合并到 `master`。上面的链接都指向这个分支，合并时要和 `src/plugin/content.ts` 里的 `BRANCH` 一起改。

- `src/`：源代码。`providers.ts` 写着两种邮箱的不同之处，`mail/` 收发信，`mime/` 解析邮件和附件，`pdf/` 读 PDF，`mcp/` 工具，`auth/` 和 `http/` 是云端版的授权和网页。
- `plugin/`、`desktop/`、`cloud/server/`、`cloud/api/m2.mjs` 到 `m10.mjs`：由 `npm run build` 生成，不要手改。
- `cloud/api/` 里的 10 份程序是一样的，在 Vercel 上各在各的机器上运行。一台连不上 163 的收信服务器时，由连得上的那台代办，做法见 `src/http/relay.ts`。免费版最多放 12 份。

云端版的环境变量：

| 名称 | 必填 | 说明 |
|---|---|---|
| `QQMAIL_SECRET` | 是 | 加密用的密钥，32 个以上的字母和数字 |
| `QQMAIL_ALLOWED` | 是 | 允许连接的邮箱，用逗号隔开。填 `*` 表示谁都能用，不建议 |
| `QQMAIL_PUBLIC_URL` | 否 | 对外的网址。前面有反向代理、网址识别得不对时才填 |
| `QQMAIL_TIME_ZONE` | 否 | 固定时区，比如 `Asia/Shanghai`。不填就用授权时浏览器的时区 |

不用 Vercel 也可以用 Docker：在 `cloud/` 里运行 `docker build -t qq-mail .`，再用 `-p 127.0.0.1:8080:8080 -e QQMAIL_SECRET=… -e QQMAIL_ALLOWED=…` 启动。端口只对本机开放，由同一台机器上负责 HTTPS 的程序（比如 Caddy）转过来，并且要能从公网访问。

许可证：[MIT](cloud/LICENSE)。用到的开源库见 [THIRD_PARTY_LICENSES.txt](cloud/THIRD_PARTY_LICENSES.txt)。
