# QQ 邮箱（Claude Code 插件）

在 Claude Code 里用自己的 QQ 邮箱：查信、读信、看附件、写草稿和回信。A Claude Code plugin that connects your own QQ Mail mailbox over IMAP and SMTP; everything runs on your computer.

## 安装

在 Claude Code 里输入：

```
/plugin marketplace add joannaann0213-coder/Agent-research@qq-mail
/plugin install qq-mail@qq-mail
```

安装时会弹出设置，填 QQ 邮箱地址和授权码。电脑上要先装好 Node.js 20 或更新的版本。装好后说「检查一下 QQ 邮箱连上了吗」。

只能装在自己电脑上的 Claude Code 里。网页和手机上开的云端会话只能访问网页，连不上邮件服务器，要用[云端连接器](https://github.com/joannaann0213-coder/Agent-research/blob/qq-mail/qq-mail/README.md#云端连接器最像-gmail)。

## 授权码怎么拿

1. 用电脑打开 [mail.qq.com](https://mail.qq.com) 并登录。
2. 点「设置」，再点「账号与安全」里的「安全设置」。
3. 找到「POP3/IMAP/SMTP 服务」，开启它，按提示用手机验证。
4. 点「生成授权码」并复制。它只显示一次，是 16 位字母，不是 QQ 密码。

## 安全

- 程序只在你自己的电脑上运行，只连接 QQ 邮箱的服务器。
- 授权码保存在 Claude Code 的凭据库里，不会写进普通设置文件。
- 默认不能直接发信，只能写草稿。要开放发送，在插件设置里打开「允许直接发送邮件」。
- 想断开时，卸载插件，或者到 QQ 邮箱停用这个授权码。

这是个人开发的开源工具，和腾讯、Anthropic 没有关系。源代码见 [github.com/joannaann0213-coder/Agent-research](https://github.com/joannaann0213-coder/Agent-research/tree/qq-mail/qq-mail)。
