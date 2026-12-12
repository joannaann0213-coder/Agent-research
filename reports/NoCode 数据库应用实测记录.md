# NoCode 十分钟建出带库应用，默认防线只有 RLS 一层

**实测对象**：美团 NoCode（nocode.cn）的 Database 能力
**实测日期**：2026-12-12（北京时间）
**方法**：在一个真实账号里新建作品、接入 Database、发布数据，再以"只拿到公开密钥的陌生人"身份直接调用数据接口做越权探测；平台机制部分另用官方文档和数据库系统目录的只读查询核对。
**脱敏说明**：本仓库公开，文中略去了作品 ID、沙箱与数据库地址、密钥和账号信息。

## 结论

1. **能建成，而且快。** 一句提示词生成界面和建表 SQL，点一次"新建 Database 资源"、确认一次 SQL，应用就能读写数据库。从发出第一句提示到可用约 10 分钟，其中包含人工审阅 SQL 的时间。
2. **架构与 Lovable 相同：前端拿公开密钥直连数据接口，行级安全（RLS）是默认的唯一闸门。** NoCode 的 Database 是一套多租户部署的 Supabase（PostgreSQL 15）。平台用触发器给每张新表自动授予匿名角色"增删改查"全部权限，表是否安全完全取决于是否开了 RLS、策略写得对不对。
3. **AI 默认产出的防护是"够用但不够严"。** 这次它自己开了 RLS，只放开匿名"查看 + 新增"，改和删被拦住；但字数限制只做在前端，直接调接口可以写入超长昵称、纯空白内容，还能伪造发布时间。
4. **可以加固，而且加固能保持住。** 通过对话提交一份迁移 SQL（字数约束 + 列级授权），人工确认执行后，上述绕过全部被数据库拒绝，应用功能不受影响。
5. **发现两处需要留意的平台问题。** 其一，"数据安全策略"面板把同时面向匿名和登录用户的策略显示成"仅登录用户"，与实际不符；其二，未部署作品的预览沙箱无需登录即可访问，并且能取到写有数据库地址和公开密钥的源码文件。

## 做了什么

| 步骤 | 结果 |
|---|---|
| 登录 | 美团账号扫码登录（网页端登录页只提供扫码，二维码约 1 分钟过期） |
| 新建作品 | 一段提示词：留言墙，昵称 + 内容，数据存 Database，要求先出建表 SQL 等确认 |
| 生成 | 约 2.5 分钟，产出 1 份迁移 SQL、1 个数据 Hook、4 个组件和首页 |
| 接入数据库 | 在 Database 页签点"新建 Database 资源"，平台自动补一轮对话，安装 `@supabase/supabase-js` 并生成客户端文件 |
| 执行 SQL | 对话里出现"执行 SQL"确认卡，读完整份迁移文件后点"允许"，平台再补一轮对话汇报结果 |
| 验证 | 预览里用表单发布留言，刷新后仍能从数据库读回；搜索可用 |
| 探测 | 用公开密钥直接调数据接口，测试改、删、超长、空白、伪造时间 |
| 加固 | 第二轮对话提交加固 SQL，逐字核对生成的文件后确认执行，再探测一遍 |

技术栈是 React 18、Vite 5、Tailwind、shadcn/ui、TanStack Query 和 supabase-js 2.57。数据库地址和公开密钥直接写在 `src/integrations/supabase/client.js` 里，随前端下发。

耗用：占用 1 个作品名额（每个账号上限 10 个，删除旧作品可腾出名额）；账号的对话计数在整个过程中增加了 4 次，含加固。部署不消耗对话次数，这次没有部署。

## 应用现状

- 作品名「团队留言墙」，未部署，接入了一套为它单独新建的 Database 资源。
- 数据表 `guestbook_messages`：`id`（自增主键）、`nickname`、`content`、`created_at`（默认当前时间）。
- 表里有 4 条测试留言。
- 权限：任何人可查看、可新增；没有人能通过数据接口修改或删除；新增时只能写昵称和内容两列。

## 实测：只拿到公开密钥的陌生人能做什么

探测全部用应用自带的公开密钥直接请求数据接口，不经过页面。

| 操作 | AI 默认产出 | 加固后 |
|---|---|---|
| 读取全部留言 | 允许（设计如此） | 允许（设计如此） |
| 按正常格式新增一条 | 允许（设计如此） | 允许（设计如此） |
| 修改别人的留言 | 0 行生效，静默拦截 | 拒绝，权限错误 42501 |
| 删除别人的留言 | 0 行生效，静默拦截 | 拒绝，权限错误 42501 |
| 写入 35 字昵称（页面限 20 字） | **写入成功** | 拒绝，约束错误 23514 |
| 写入纯空白内容 | **写入成功** | 拒绝，约束错误 23514 |
| 伪造发布时间为 2000 年 | **写入成功** | 拒绝，权限错误 42501 |
| 指定自增主键 | 拒绝（主键只能由数据库生成） | 拒绝（同左） |

加固后又从页面表单发布了一条留言，写入和读回都正常。在面板里把策略改为"所有人"之后，上表"加固后"一列重测结果不变。

## 平台机制观察

**1. 新表默认对匿名角色全权限开放，RLS 是唯一防线。** 数据库里有一个事件触发器，每当有新表创建，就给 `anon`、`authenticated`、`service_role` 三个角色授予这张表的查询、插入、更新、删除权限。官方文档也写明："首次创建数据表时，默认情况下为不开启数据安全策略，此时当前表的数据对所有人公开可访问和操作"。这次是 AI 生成的 SQL 主动开了 RLS；如果建表 SQL 里没有这一句，表就是完全公开的。（来源：系统目录只读查询、官方文档《数据安全策略》）

**2. SQL 变更默认要人工确认，但确认卡只露出开头几行。** AI 生成的 SQL 不会自动执行，对话里会出现确认卡，默认选项是"每次询问"。Database 设置里可以改成自动执行，文档说明该配置"修改后仅对当前作品生效"。这次确认卡上露出的只有 SQL 开头的几行注释，完整内容是到代码文件里读完才确认的。（来源：实测、官方文档《Database 集成指南》）

**3. 收紧的权限不会被平台悄悄恢复。** 触发器只在"创建"时授权，之后的 `REVOKE` 和列级 `GRANT` 都保持住了。用面板重新配置策略后，列级授权和字数约束也都还在。（来源：实测前后的目录查询）

**4. "数据安全策略"面板会误标。** 把策略写成同时面向 `anon` 和 `authenticated` 时，面板显示"新增：仅登录用户；查看：仅登录用户"，后台接口返回的策略类型也是"登录用户"。但同一时刻，未登录的请求既能读也能写。改用面板自带的"所有人"选项后，平台生成的是面向 `public` 的策略，面板显示才与实际一致。只看面板判断数据是否公开并不可靠，要以实际探测为准。（来源：实测）

**5. 未部署不等于未公开。** 预览沙箱的地址是一串随机子域名，不带任何登录信息就能打开，并且能直接取到写有数据库地址和公开密钥的客户端源码文件。知道地址的人就能拿到密钥。（来源：实测，不带 Cookie 的请求返回 200）

**6. 公开密钥能看到库的结构。** 用公开密钥请求数据接口的根路径，可以拿到所有对外暴露的表名、字段名和函数名，其中也包含平台在每个库里自带的内部表。此外，把作品公开部署后、只凭部署链接以第三方身份复测时，发现了一处属于平台侧、应由厂商修复的数据暴露问题；细节已单独整理交给作品所有者，按负责任披露的做法，在厂商修复前不在此公开。（来源：实测）

**7. 用户注册默认开放。** 即使应用没有做登录功能，这套 Database 的认证服务也默认允许注册，启用了邮箱、QQ、美团三种方式；邮箱注册需要验证邮件。（来源：实测，认证服务的公开配置接口）

**8. 多租户共用一个数据库集群。** 管理端的 SQL 以租户管理员角色执行，不是超级用户，也不能绕过 RLS。在系统目录里能看到同集群上千个数据库和其他租户的角色名称，这是 PostgreSQL 共享集群的常规表现；这次没有测试、也不应测试能否越过租户边界。（来源：系统目录只读查询）

**9. 资源额度偏小，闲置会暂停。** 每套 Database 内存上限 0.5 GB、存储 512 MB、CPU 共享；连续 7 天未访问会自动暂停，数据保留，新方案的作品再次打开对话页时自动恢复。接入数据库后，作品会被自动设为不公开到实践案例、不公开对话记录。（来源：官方文档《数据存储 使用指南》、界面提示）

**10. AI 的自我总结会夸大。** 加固完成后，平台 AI 的总结里写着"数据安全已提升到生产级水平"。这套配置只是堵住了已知的几条绕过路径，没有限流、没有内容审核，公开可写的表仍然可以被刷。（来源：实测）

## 与 Lovable 的对照

Lovable 一侧的结论来自本仓库的[《Lovable Supabase 数据安全防护调研》](Lovable%20Supabase%20数据安全防护调研.md)，NoCode 一侧是本次实测和官方文档。

| 维度 | Lovable | NoCode |
|---|---|---|
| 数据访问架构 | 前端拿公开密钥直连，RLS 把关 | 相同 |
| 数据库底座 | Supabase：内置后端，或接入自有 Supabase 项目 | 平台托管的多租户 Supabase；作品可新建或关联平台内既有的 Database 资源 |
| AI 改库是否需确认 | 2026-03-16 起默认自动批准，仅破坏性迁移默认禁止 | 默认每次询问，可按作品改为自动执行 |
| 新表默认状态 | AI 通常会写 RLS、检查器会报缺失，但平台不保证；默认授权因项目而异 | 触发器给匿名角色全权限；是否开 RLS 取决于建表 SQL，文档称默认不开启 |
| 平台安全检查 | 自动检查与高级检查两级；发布拦截是可选项，默认放行 | 未开 RLS 时给出"安全建议"并可一键修复（文档，未实测）；策略面板本次发现误标 |
| 预览环境 | 预览与线上共用同一后端和数据 | 预览沙箱无需登录即可访问并可取到源码；部署后的情况未测 |
| 责任归属 | 合同把应用安全划给客户 | 文档要求用户"务必检查每个数据表的安全策略" |

两者的共同点比差异更重要：数据是否安全，取决于每张表的 RLS 和授权是否正确，平台和 AI 都不替你保证。差异里对 NoCode 有利的一条是改库默认要人确认，不利的一条是新表的默认授权更宽。

## 在 NoCode 上建带库应用的检查清单

1. 每张表执行 SQL 前，到代码页签读完整份迁移文件，确认有 `ENABLE ROW LEVEL SECURITY`，并且策略的角色和条件符合预期。
2. 保持"每次询问"，不要改成自动执行。
3. 前端做的校验在数据库里再做一遍，用 `CHECK` 约束限制长度和格式。
4. 用列级授权限制可写的列，主键、时间戳、归属人这类字段只由数据库生成。
5. 不依赖策略面板的文字判断是否公开。配置完成后，用公开密钥直接请求数据接口，逐项测试读、增、改、删。
6. 把预览地址当作公开地址对待，不在未加固的作品里放真实数据。
7. 涉及个人数据时接入登录，并把策略写成只面向登录用户、按归属人过滤。
8. 不用的认证方式关掉；应用不需要注册时关闭注册。

## 局限与未验证事项

- 没有部署作品，未测试部署后的访问控制、自定义域名和部署面板处的安全建议。
- 没有实现登录和按用户隔离。邮箱注册需要收验证邮件，这次没有可用邮箱；微信和 QQ 登录未测试。
- 没有测试存储桶、NoCode Function、数据导入导出、备份与恢复。
- 没有看到 AI 最初生成的匿名策略在面板上如何显示，误标的结论只针对"同时面向匿名和登录用户"这一种写法。
- 触发器、角色和多租户的描述来自只读查询，反映的是这一套资源当天的状态。
- 实测在受限网络环境中进行，平台的埋点、日志和推送服务未连通，对结论没有影响，但编辑器的部分实时提示可能与正常使用时不同。
- 样本只有一个应用、两份迁移。AI 在别的提示词下会不会漏开 RLS，这次没有测到。

## 附录 A：两份迁移 SQL

AI 默认生成的建表脚本（原文）：

```sql
-- ============================================================
-- 标题：创建团队留言墙数据表 guestbook_messages
-- 变更说明：
--   1. 新建表 guestbook_messages，用于存储留言数据
--   2. 字段：id（主键，自增）、nickname（昵称）、content（内容）、created_at（发布时间）
--   3. 开启 RLS 并允许匿名读取/写入，支持未登录场景
-- 注意事项：
--   - 不使用外键约束
--   - 默认不预置任何留言数据
-- ============================================================

-- 创建留言表（仅在没有时创建）
CREATE TABLE IF NOT EXISTS guestbook_messages (
  id INT8 GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  nickname TEXT NOT NULL DEFAULT '',
  content TEXT NOT NULL DEFAULT '',
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- 开启行级安全
ALTER TABLE guestbook_messages ENABLE ROW LEVEL SECURITY;

-- 允许匿名读取留言（条件创建，避免重复报错）
DO $$
BEGIN
  IF NOT EXISTS (
    SELECT 1 FROM pg_policies
    WHERE tablename = 'guestbook_messages' AND policyname = 'allow_anonymous_select'
  ) THEN
    CREATE POLICY allow_anonymous_select ON guestbook_messages
      FOR SELECT TO anon USING (true);
  END IF;
END $$;

-- 允许匿名发布留言（条件创建，避免重复报错）
DO $$
BEGIN
  IF NOT EXISTS (
    SELECT 1 FROM pg_policies
    WHERE tablename = 'guestbook_messages' AND policyname = 'allow_anonymous_insert'
  ) THEN
    CREATE POLICY allow_anonymous_insert ON guestbook_messages
      FOR INSERT TO anon WITH CHECK (true);
  END IF;
END $$;
```

人工提交的加固脚本（平台 AI 原样写入文件，核对一致后确认执行）：

```sql
-- 加固 guestbook_messages：服务端字数校验 + 最小授权
-- 1) 清理不符合字数规则的测试数据（否则无法添加校验约束）
DELETE FROM public.guestbook_messages
WHERE char_length(btrim(nickname)) NOT BETWEEN 1 AND 20
   OR char_length(btrim(content)) NOT BETWEEN 1 AND 300;

-- 2) 服务端字数校验（与页面规则一致）
ALTER TABLE public.guestbook_messages DROP CONSTRAINT IF EXISTS guestbook_nickname_len;
ALTER TABLE public.guestbook_messages ADD CONSTRAINT guestbook_nickname_len CHECK (char_length(btrim(nickname)) BETWEEN 1 AND 20);
ALTER TABLE public.guestbook_messages DROP CONSTRAINT IF EXISTS guestbook_content_len;
ALTER TABLE public.guestbook_messages ADD CONSTRAINT guestbook_content_len CHECK (char_length(btrim(content)) BETWEEN 1 AND 300);

-- 3) 最小授权：访客只能查看，只能写入昵称和内容两列；id 和发布时间只能由数据库生成
REVOKE ALL ON public.guestbook_messages FROM anon, authenticated;
GRANT SELECT ON public.guestbook_messages TO anon, authenticated;
GRANT INSERT (nickname, content) ON public.guestbook_messages TO anon, authenticated;

-- 4) 行级策略：查看与新增对访客和登录用户一致；不提供修改和删除策略
DROP POLICY IF EXISTS allow_anonymous_select ON public.guestbook_messages;
DROP POLICY IF EXISTS allow_anonymous_insert ON public.guestbook_messages;
DROP POLICY IF EXISTS guestbook_read ON public.guestbook_messages;
DROP POLICY IF EXISTS guestbook_insert ON public.guestbook_messages;
CREATE POLICY guestbook_read ON public.guestbook_messages FOR SELECT TO anon, authenticated USING (true);
CREATE POLICY guestbook_insert ON public.guestbook_messages FOR INSERT TO anon, authenticated WITH CHECK (true);
```

之后在策略面板里把"新增"和"查看"改成"所有人"，平台把第 4 步的两条策略替换成了面向 `public` 的等价策略，第 2、3 步的约束和授权保持不变。

## 附录 B：最终状态的目录核查结果

| 项目 | 结果 |
|---|---|
| RLS | 已启用，未强制；表属主是租户管理员角色，该角色不是超级用户，也没有绕过 RLS 的属性 |
| 策略 | `SELECT`：面向 `public`，条件为真；`INSERT`：面向 `public`，检查为真；无 `UPDATE`、`DELETE` 策略 |
| 表级授权 | `anon`、`authenticated` 仅有 `SELECT`；`service_role` 保留全部四项 |
| 列级授权 | `anon`、`authenticated` 的 `INSERT` 仅限 `nickname`、`content` |
| 约束 | 昵称去空白后 1 到 20 字；内容去空白后 1 到 300 字；主键 |
| 数据 | 4 行 |

## 附录 C：官方文档出处

- [Database 集成指南](https://nocode.cn/docs/guide/database-inte.html)，最后更新 2025-12-30
- [数据存储 使用指南](https://nocode.cn/docs/guide/database.html)，最后更新 2026-01-29
- [数据安全策略](https://nocode.cn/docs/guide/rls.html)，最后更新 2026-01-06
- [NoCode 登录认证指南](https://nocode.cn/docs/guide/auth.html)，最后更新 2025-12-30
- [额度说明](https://nocode.cn/docs/guide/message-limited.html)，最后更新 2025-06-23
