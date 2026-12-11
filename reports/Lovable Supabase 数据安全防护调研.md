# Lovable 提供护栏，数据安全仍须自己把关

截至 2026 年 12 月 11 日，结论很明确：**Lovable 对 Supabase 数据库的防护是一套“安全默认值 + 自动检查 + AI 修复”的护栏，而不是平台担保**；应用数据会不会泄露，最终取决于 AI 代写的行级安全（Row Level Security，RLS）策略和服务端代码是否写对，而 Lovable 在文档、合同条款和历次事件回应中都把这份“正确性”划给了应用所有者。其设计原理是把授权下沉到数据库：每个项目在内置后端（built-in backend，又称 Cloud）上有一个独立的、基于 Supabase 的数据库，浏览器拿着设计上就公开的 publishable key 直连，能读写什么完全由库内的授权（grants）和 RLS 策略决定，服务端代码则使用绕过 RLS 的 `service_role`，必须自己校验调用者。围绕这一架构，Lovable 提供约三十项功能（自动检查与高级检查、发布拦截、密钥托管、终端用户登录、私有存储桶、草稿环境、每日备份等），几乎全部对所有套餐开放，但真正能“拦住”风险的开关大多默认关闭或默认放行，套餐差别主要体现在治理与取证能力上。实战记录表明这不是理论风险：CVE-2025-48757（1,645 个样本项目中 170 个暴露）、2026 年 2 月一款 EdTech 应用泄露 18,697 条用户记录、2026 年 11 月的研究称 34,545 个使用 Supabase 的 Lovable 项目中有 24,664 个无需登录即返回数据【仅搜索摘要】，平台自身在 2026 年 2 月至 4 月也出现过持续 76 天的权限回归。我们的判断是可以采用，但要按数据敏感度分级并自带验证：放真实用户数据至少选 Business 套餐（才有 DPA 和默认不参与模型训练），需要审计留痕则选 Enterprise；上线前逐项改掉报告末尾配置表里列出的默认值，用两个测试账号加公开密钥绕开界面直接测每一张表；证件号、银行账号、支付卡、健康和生物特征数据在标准条款下禁止放入；文档没有回答的 16 个问题要向 Lovable 取得书面答复。另需留意，多数功能上线不足一年、不少不足三个月，本报告的产品事实都带日期，建议三个月后复核。

> 阅读说明：本报告依据四份调研笔记撰写，全部资料读取于 2026 年 12 月 11 日，没有登录或操作任何 Lovable 账号。成稿后另对 13 处关键事实回到原始页面做了抽查（Lovable 更新日志、文档、事故复盘、MCP 仓库和 Supabase 公告），均与笔记吻合；并为 Crissy Field 研究补充检索了其他二手报道。标注含义如下。【仅搜索摘要】：只见到搜索结果摘要，未读到原文。【二手来源】：转述而非一手材料。【利益相关】：来源方是 Lovable 的竞争对手或出售安全服务。【非官方、未核实】：第三方流传的 Lovable agent 提示词副本。【一手观察，未调用工具】：本次调研会话中直接看到的 Lovable MCP 连接器工具描述，工具本身没有被调用。【推断】：根据材料作出的推论，不是官方陈述。英文引号内的文字是来源原文。

## 设计原理：浏览器持公开密钥直连数据库，库内的授权与 RLS 是唯一的闸门

### 每个项目一个独立后端，但官方对“隔离”有三种说法

Lovable 应用的后端有两种来源。一种是 Lovable 托管的内置后端（文档称 built-in backend 或 Cloud，市场材料称 Lovable Cloud，2025 年 9 月 29 日发布，更新日志条目日期为 10 月 6 日），提供 "a database, storage, authentication, realtime, and functions"，并且 "utilizes Supabase's open-source foundation" ([Lovable 文档：Cloud](https://docs.lovable.dev/features/cloud))；另一种是通过 OAuth 连接团队自己的 Supabase 项目。**二选一必须在建第一张表之前完成**：外部 Supabase 只能连接到 "projects that don't have a backend yet"，事后没有自动迁移，手工迁移也只有从内置后端迁往自有 Supabase 这一个方向，反向的官方说法是 "At the moment, migration from Supabase to the built-in backend is not supported." ([Lovable 文档：Connect to Supabase](https://docs.lovable.dev/integrations/supabase); [Lovable 文档：Cloud](https://docs.lovable.dev/features/cloud))。

关于隔离，当前文档的承诺是 "Every project on the built-in backend gets its own isolated database, and one project cannot read another project's database." ([Lovable 文档：Database](https://docs.lovable.dev/features/database))。2026 年 3 月 24 日的官方博客说得更强，称每个项目得到 "a completely separate Supabase project"，并强调 "This is not shared-database multi-tenancy with logical separation" ([Lovable 博客，2026-03-24](https://lovable.dev/blog/a-founders-guide-to-lovable-security))。安全营销页则把 Lovable 描述为 "a multi-tenant platform with logical isolation between workspaces and projects" ([Lovable Security 页面](https://lovable.dev/security))。三者并不直接矛盾，营销页讲的是 Lovable 平台本身（编辑器、工作区），博客和文档讲的是应用的后端，但措辞强度不同。**应以最新的文档为准：能确定的只有“每个项目一个独立数据库”**；“独立的 Supabase 项目”只出现在九个月前的博客里，文档也没有点名托管方。Supabase 一侧的材料补上了这一环：Supabase 称 "Every project created in Lovable Cloud is powered by Supabase behind the scenes."，其客户案例说建项目、建表建桶、写安全策略、部署函数 "All of it runs through the Supabase Management API." ([Supabase 博客，2025-09-29](https://supabase.com/blog/lovable-cloud-launch); [Supabase 客户案例，2026-07-09](https://supabase.com/customers/lovable))，Lovable 的服务条款也把 Supabase 列为 Lovable Cloud 的 Infrastructure Provider 示例 ([Lovable Terms](https://lovable.dev/terms))。因此“内置后端运行在 Supabase 托管平台上”是有旁证的【推断】，不是 Lovable 文档的明文承诺，值得向 Lovable 书面确认。区域方面，内置后端只有 Americas、Europe、Asia Pacific 三个大区，在启用后端时固定，之后不能更改 ([Lovable 文档：Cloud](https://docs.lovable.dev/features/cloud))。

### 请求路径：密钥是公开的“门牌”，授权与策略才是“门锁”

内置后端沿用 Supabase 的两层架构：浏览器不经过自写的后端，直接调用数据库的 Data API。Lovable 文档对此毫不讳言：应用页面使用 publishable key 读写数据库，"Anyone using your app can see the publishable key, and that is intended, because the key gives no privileged access."；带着这把密钥的请求以 `anon` 角色进入，登录后变为 `authenticated`；并且 "Your RLS policies protect your data, not the secrecy of the address, and the key works from anywhere, not only from your app." ([Lovable 文档：Database access](https://docs.lovable.dev/features/database-access))。换言之，**任何人都可以从前端代码里取出地址和密钥，绕开应用界面直接向数据库发请求**，他能拿到什么只取决于两道库内控制。Supabase 把这两道控制讲得很清楚："Grants control whether a role can access an object. RLS controls which rows the role can access. Use both controls for every exposed object."，以及 "A table in an exposed schema without RLS is readable and writable by any role with a grant on it." ([Supabase 文档：Securing your API](https://supabase.com/docs/guides/api/securing-your-api); [Supabase 文档：Row Level Security](https://supabase.com/docs/guides/database/postgres/row-level-security))。网络层帮不上忙：Supabase 的网络限制只作用于 Postgres 直连和连接池，"They don't apply to HTTPS APIs such as PostgREST, Storage, and Auth" ([Supabase 文档：Network restrictions](https://supabase.com/docs/guides/platform/network-restrictions))，所以 Data API 无法靠 IP 白名单收口。

服务端是另一条路径，也是另一类风险。服务端代码使用 `service_role`，文档写明 "Your RLS policies do not apply to `service_role` requests."。2026 年 5 月 13 日起新建的应用（Enterprise 为 6 月 22 日起）改用 TanStack Start，原来的 Edge Functions 换成运行在 Cloudflare Workers 上的服务端函数，并且 "Newer apps, which use TanStack Start, also have a server-only admin client that uses the service role and skips your policies."；同时 "Lovable does not offer a separate, restricted database login for server code." ([Lovable 文档：Database access](https://docs.lovable.dev/features/database-access); [Lovable 文档：Projects overview](https://docs.lovable.dev/features/projects/overview); [Lovable 博客，2026-06-01](https://lovable.dev/blog/building-apps-using-tanstack-start))。这些函数的地址本身是公开的："Anyone who knows the address of a server function or an edge function can send it a request, so each function has to check who sent the request." ([Lovable 文档：Edge functions](https://docs.lovable.dev/features/edge-functions))。Supabase 的警告与之呼应：平台默认会校验 JWT，但 "A handler that queries a shared table through `ctx.supabaseAdmin` without filtering by the caller's ID returns every user's rows." ([Supabase 文档：Securing Edge Functions](https://supabase.com/docs/guides/functions/auth))。**每一个使用管理员客户端的服务端函数，实际上都是一段由 AI 手写的授权层。** 这里有一处口径差异需要说明：2026 年 3 月的博客称 "Edge Functions are JWT-protected by default." ([Lovable 博客，2026-03-24](https://lovable.dev/blog/a-founders-guide-to-lovable-security))，而当前文档没有提到 `verify_jwt`、默认 CORS 或单函数限流，只把校验责任放在代码上；应以文档为准，把“默认已保护”视为未经证实。

密钥管理遵循同一原则：前端能看到的都当作公开。`VITE_*` 变量是公开值；`SUPABASE_URL`、`SUPABASE_SERVICE_ROLE_KEY`、`SUPABASE_DB_URL` 等保留机密由 Lovable 注入，项目机密加密存储、只写不可读、仅服务端可用 ([Lovable 文档：Secrets](https://docs.lovable.dev/features/secrets))。Supabase 一侧正在用新的 publishable 与 secret 密钥取代旧的 `anon` 与 `service_role` JWT 密钥，现行文档说旧密钥将在 2027 年初弃用（此前的公告说的是 2026 年底，以现行文档为准） ([Supabase 文档：API keys](https://supabase.com/docs/guides/getting-started/api-keys))；Lovable 写进应用的是哪一种密钥，调研中没有查明。

三条通往数据的路径可以概括如下，其中第三条在“责任与治理”一节展开。

```text
浏览器（publishable key，公开）──► Data API ──► 角色 anon / authenticated ──► 表授权 grants ──► RLS 策略 ──► 数据
服务端函数（service_role，机密）──► 管理员客户端 ──► 绕过 RLS ──► 数据      （必须在代码里校验调用者）
操作者（编辑器、agent、MCP 的 query_database）──► 很可能不受 RLS 约束【推断】──► 数据  （靠工作区权限与审计）
```

### 为什么这样设计，以及它的代价

把授权放进数据库是 Supabase 的核心设计，也是 Lovable 能让非技术用户“不写后端就有后端”的前提。Supabase 的说法是："Auto-generated does not mean exposed. When you use Postgres's Row Level Security (RLS), Supabase's APIs are secure by default. This means you write policies at the data layer, enforced by the database itself, not in brittle middleware code." ([Supabase 博客，2025-05-17](https://supabase.com/blog/simplify-backend-with-data-api))。好处是规则只写一处，无论请求来自应用、脚本还是第三方工具都由数据库强制执行。代价 Supabase 自己也承认：它说 RLS "it's not a silver bullet by any means"，失去了“藏起来”这层保护之后批量扫描变得更容易，而且 "security rules are just hard." ([Supabase 博客，2024-07-11](https://supabase.com/blog/hardening-supabase))。当写规则的是 AI 时问题更突出。Supabase 在 2026 年收紧默认授权时给出的理由是 "Today, agents, CLI scripts, and AI platforms create tables too, and many of those operations do not have a human reviewing the diff." ([Supabase 更新日志，2026-04-28](https://supabase.com/changelog/45329-breaking-change-tables-not-exposed-to-data-and-graphql-api-automatically))；它还观察到 "Vibe coders are not creating separate Production and Staging environments, they are developing on production databases." ([Supabase 博客，2025-09-16](https://supabase.com/blog/defense-in-depth-mcp))。

Lovable 在这套架构之上叠加了自己的设计取向，可以归纳为六点。**其一，三层模型**：前端不可信、服务端代码持有机密和特权、数据库用 RLS 兜底，文档称 "This separation is the foundation of Lovable's security model." ([Lovable 文档：Security best practices](https://docs.lovable.dev/tips-tricks/security-best-practices))。**其二，把安全嵌进生成流程**："Lovable's approach is to embed security directly into the generation pipeline."，即由 agent 在生成功能时一并写出登录、RLS 策略和机密处理，再由检查器事后查漏 ([Lovable 博客，2026-03-24](https://lovable.dev/blog/a-founders-guide-to-lovable-security); [Lovable 文档：Security](https://docs.lovable.dev/features/security))。**其三，所有套餐同一条技术基线**：安全负责人称 "That's the same for everyone, including free accounts, because every app should be secure, regardless of what someone pays." ([Lovable 博客，2026-11-10](https://lovable.dev/blog/find-it-fix-it-ship-it))，套餐区分的是跨项目治理，不是单个项目的防护。**其四，默认建议、配置后才强制**【推断】：几乎每一个能拦住高风险发布的机制（SQL 审批、发布拦截、自动修复、CAPTCHA、访问范围限制）都是可选项，默认关闭或放行；默认常开的主要是私有存储桶、拒绝破坏性迁移、HTTPS 和新项目的泄露密码检查。**其五，AI 检查 AI**【推断】：策略由 AI 写、由 AI 审、由 AI 修，独立环节只有基于规则的数据库与依赖检查、可选的第三方工具（Wiz、Aikido）以及团队自己加上的人工复核。**其六，最终责任在应用所有者**：同一篇博客的结语是 "We'll do the heavy lifting, but your app is yours, and so is the final call on what goes live."。

### “RLS 默认开启”不是平台保证：三处口径的冲突

关于 RLS 是否“默认开启”，材料之间存在冲突，不能任选其一。说法最强的是 2026 年 3 月 24 日的 Lovable 博客："Lovable enables RLS by default and includes a linter that catches missing RLS enablement after database migrations. But you still need to verify that your policies are correct" ([Lovable 博客，2026-03-24](https://lovable.dev/blog/a-founders-guide-to-lovable-security))。当前文档的措辞弱得多，只说 "Lovable sets up these rules automatically when it builds features that store user data"，以及 "Lovable sets up basic RLS policies automatically, but you should review and adjust them early in development." ([Lovable 文档：Database access](https://docs.lovable.dev/features/database-access); [Lovable 文档：Security best practices](https://docs.lovable.dev/tips-tricks/security-best-practices))；文档中找不到平台强制的 RLS 不变量、默认授权说明或策略测试工具。Supabase 自身的“默认开启”也只覆盖一种建表方式："Tables created through the Supabase Dashboard have RLS enabled by default. Enable RLS explicitly for tables created in the SQL Editor or through another tool" ([Supabase 文档：Row Level Security](https://supabase.com/docs/guides/database/postgres/row-level-security))，而 AI agent 恰恰是用 SQL 迁移建表的。

第三个变量是 Supabase 2026 年的默认授权变更："New tables in the public schema will no longer be exposed to the Data API automatically."。该变更 2026 年 4 月 28 日起可选，5 月 30 日起逐步成为新项目默认，并计划在 10 月 30 日应用到所有存量项目；但 "Existing tables are not affected in your project, they keep their current grants and stay reachable." ([Supabase 更新日志，2026-04-28](https://supabase.com/changelog/45329-breaking-change-tables-not-exposed-to-data-and-graphql-api-automatically))。10 月 30 日这一步是否真的落到了每个存量项目并未得到确认：Supabase 文档在 12 月 11 日仍写着 "Default privileges differ between projects, depending on when the project was created and its Data API settings." ([Supabase 文档：Securing your API](https://supabase.com/docs/guides/api/securing-your-api))，更新日志里也没有确认或推迟的条目；这一变更是否适用于 Lovable Cloud 的项目，Lovable 文档只字未提。**取舍结论：以较新的 Lovable 文档为准，把“RLS 默认开启”理解为“agent 通常会写、检查器会报缺失”，而不是“平台保证每张表都有且正确”；默认授权的实际状态必须逐项目查证**，方法见报告末尾“上线前要做的三件事”一节的验证清单。同一轮收紧里已经落地的还有两项：用 anon key 列出全部表结构的 OpenAPI 接口已关闭（新项目 2026 年 3 月 11 日，存量项目 4 月 8 日），GraphQL 改为默认不启用，这降低了被批量枚举的风险，但不改变存量表和过宽策略的状况 ([Supabase 更新日志，2026-02-17](https://supabase.com/changelog/42949-breaking-change-removing-access-to-openapi-spec-via-the-anon-key); [Supabase 更新日志，2026-01-26](https://supabase.com/changelog/42180-breaking-change-pg-graphql-no-longer-enabled-automatically-within-approx-3-weeks-from-today))。

### RLS 管不到的地方，恰好是 AI 最容易出错的地方

即使每张表都开了 RLS，仍有一组问题不在它的能力范围内。只判断“已登录”不等于授权，Lovable 文档自己写道 "If a policy checks only for `authenticated`, every signed-in user gets the same access to every row that policy covers." ([Lovable 文档：Database access](https://docs.lovable.dev/features/database-access))；在允许自助注册的应用里，这等于对全网开放，匿名登录的用户同样落在 `authenticated` 角色下，Supabase 的 lint 说明是 "Anonymous users share the same database role as permanent users, so existing security policies may unintentionally grant them access." ([Supabase 文档：Advisors lint 0012](https://supabase.com/docs/guides/observability/advisors?lint=0012_auth_allow_anonymous_sign_ins))。RLS 只过滤行、不过滤列，用户能更新“自己的那一行”，就能更新这一行里被授权的每一列，包括 `role` 或 `is_admin` 这样的列，所以角色应放在独立的表里 ([Supabase 文档：Column Level Security](https://supabase.com/docs/guides/database/postgres/column-level-security))。视图默认绕过 RLS ([Supabase agent skill](https://raw.githubusercontent.com/supabase/agent-skills/main/skills/supabase/SKILL.md))，`public` 模式下的 SECURITY DEFINER 函数会自动成为 `/rest/v1/rpc/<name>` 端点并默认可被 `anon` 调用 ([Supabase 文档：Advisors lint 0028](https://supabase.com/docs/guides/observability/advisors?lint=0028_anon_security_definer_function_executable))。Realtime 的删除事件不受 RLS 过滤，原文是 "`DELETE` events are the exception, because Realtime can't apply RLS to them." ([Supabase 文档：Postgres Changes](https://supabase.com/docs/guides/realtime/postgres-changes))；撤销权限也不是即时的，Lovable 文档承认 "An access token that Lovable issued before the sign-out or deletion can keep working until it expires." ([Lovable 文档：Authentication](https://docs.lovable.dev/features/authentication))。

### Agent 被如何要求写策略：官方未公开，流传的副本帮不上忙

Lovable 没有公开 agent 的安全指令，也没有文档化任何标准的角色或管理员模式（对约一百个文档与博客页面的检索未发现 `user_roles` 或 `has_role`）。网上流传的两份提示词副本属于【非官方、未核实】材料：它们来自第三方 GitHub 仓库，内嵌日期为 2025 年 4 月 25 日和 2025 年 9 月 16 日，距今 15 到 20 个月，Lovable 从未确认，可能不完整、被改动或已过时。就这两份副本而言，提示词正文里都没有关于编写 RLS 策略、角色表或输入校验的规则；较新的一份与安全沾边的只有一条不要使用 `VITE_*` 环境变量的提醒，较早的一份要求把第三方 API key 放进 Supabase 的函数机密；配套的工具清单里有 `secrets--add_secret` 和 `security--run_security_scan`，后者的描述是检测 "exposed data, missing RLS policies, and security misconfigurations" ([x1xhlol 仓库提示词副本，非官方](https://raw.githubusercontent.com/x1xhlol/system-prompts-and-models-of-ai-tools/main/Lovable/Agent%20Prompt.txt); [同仓库工具清单副本，非官方](https://raw.githubusercontent.com/x1xhlol/system-prompts-and-models-of-ai-tools/main/Lovable/Agent%20Tools.json); [CL4R1T4S 仓库副本，非官方](https://raw.githubusercontent.com/elder-plinius/CL4R1T4S/main/LOVABLE/Lovable_2.0.txt))。广为流传的“提示词强制要求 `user_roles` 表加 `has_role()` 函数”一说，没有找到逐字出处。

唯一一份针对 agent 产出的社区拆解更有参考价值，但它只是一则轶事：单一作者，以修复 AI 应用为业【利益相关】，在本地 Supabase 环境测试，测试日期 2026 年 11 月 8 日。作者写道 "To Lovable's credit, the export already had Row Level Security on every table, roles in a separate table, and a `has_role()` check. The problems were in the details."：用户可以更新自己 profile 的每一列，`has_role()` 是 SECURITY DEFINER 且未登录者也能调用，RLS 是唯一屏障；作者自己设计的九项越权请求里，Lovable 生成的版本挡住了五项 ([lovable-app-rescue README，非官方](https://raw.githubusercontent.com/ParishSynthMind/lovable-app-rescue/main/README.md))。这些问题与 Supabase 文档列出的陷阱一一对应。**由于指令无法核实，复核只能以产出为对象：读生成的迁移和策略，而不是相信“agent 会写对”。**

## 功能盘点：约三十项功能几乎全套餐可用，但能拦住发布的开关默认关闭

截至 2026 年 12 月 11 日，Lovable 文档中与项目数据安全直接相关的功能约三十项，分布在数据访问、检查与发现、机密与连接器、终端用户登录、存储与服务端代码、发布与运维六个方面。下表列出对决策最重要的二十二项，日期取自官方更新日志 ([Lovable 更新日志](https://docs.lovable.dev/changelog))。读这张表时最该看的是“默认状态”一列：单个项目的技术防护在 Free 和 Enterprise 上基本相同，差别在于默认值是否被改过。

| 功能 | 作用与主要局限 | 默认状态 | 套餐 | 引入或最近变更 | 来源 |
|---|---|---|---|---|---|
| RLS 策略代写与 Policies 视图 | agent 在生成存储用户数据的功能时写策略；Policies 视图只读，且 "is not a full report"，只显示策略、不显示其下的授权 | 自动生成，正确性不保证 | 全部 | 更新日志无日期 | [Database access](https://docs.lovable.dev/features/database-access) |
| Agent permissions | 控制 agent 能否启用后端、读库、改数据、用 SQL 迁移改结构与策略；选 Ask each time 时先展示 SQL 再执行 | Read database、Modify database、Change data 均为 Always allow；仅破坏性迁移为 Never allow | 全部（按账号设置） | 2026-03-16 改为默认自动批准；2026-09-21 设置页 | [Cloud](https://docs.lovable.dev/features/cloud) |
| 迁移安全 | Drizzle 迁移文件带 SHA-256 记录、原子执行、拒绝删除或改名改类型、扩展白名单；经 Git 同步进来的迁移文件在下次结构变更时执行，不另行审批 | 自动 | 内置后端 | 2026-10-07；2026-10-13 | [Database](https://docs.lovable.dev/features/database) |
| Automatic checks（自动检查） | 数秒完成：未设行级规则的表、"a rule that lets everyone in"、泄露密码保护未开、存储规则、无登录的 MCP 服务、依赖漏洞（依赖清单自 2026-11-01 起可导出为 SBOM）；不读应用代码 | 打开发布对话框及相关内容变更时自动运行；不拦截发布 | 全部，免费 | 2025-04-25 首发；现名自 2026-11-23 | [Security](https://docs.lovable.dev/features/security) |
| Advanced checks（高级检查） | AI 通读全部代码，覆盖登录与账号、访问权限、隐私数据、密钥与密码、用户输入、应用动作、支付七类；通常 3 至 13 分钟；只检查主版本，代码改动后结果标记为过期 | 手动触发；定时运行仅 Enterprise | 全部，按需免费 | 2025-06-04 首发；现名自 2026-11-23 | [Security](https://docs.lovable.dev/features/security)；[Security view](https://docs.lovable.dev/features/security-view) |
| Fix 与 Auto-fix | AI 按发现逐项修复；10 次免费修复额度（每次用后 24 小时恢复），之后扣 credits；Auto-fix 每次构建请求最多处理三个最新的严重数据库发现和有漏洞的依赖，从不处理高级检查的发现 | Auto-fix 关闭，需手动开启 | 全部 | 2026-06-01 | [Security](https://docs.lovable.dev/features/security) |
| Block publishing with critical issues | 存在严重发现时硬性拦截所有发布渠道（对话框、聊天、Slack、API、MCP）；按各项检查的最近一次结果判断，即使结果已过期；被忽略的发现不计入 | 关闭（Lovable 新建的 Enterprise 工作区除外） | 全部 | 2026-04-02；覆盖全部渠道 2026-11-18 | [Privacy & security settings](https://docs.lovable.dev/features/privacy-and-security-settings) |
| 发布前 Review security findings 对话框 | 内置后端项目有严重发现时弹出，可点 "Publish anyway" 继续 | 开启，但可绕过 | 全部 | 2026-11-12 | [Publish](https://docs.lovable.dev/features/publish) |
| 第三方扫描：Wiz、Aikido | Wiz 做 SCA 与 SAST，需自有 Wiz 账号；Aikido 做运行时 AI 渗透测试，由 Aikido 计费（2026-03-24 发布时每次 100 美元），耗时数小时 | 需自行连接 | 全部（Aikido 自 2026-06-22） | Wiz 2026-05；Aikido 2026-03-24 | [Wiz](https://docs.lovable.dev/integrations/wiz)；[Aikido](https://docs.lovable.dev/integrations/aikido) |
| Project secrets 与聊天密钥检测 | 机密加密、只写、仅服务端可用，每项目最多 100 个，预览、草稿、线上共用一套值；粘贴进聊天的密钥被识别并存为机密 | 自动 | 全部 | 2025-06-04；2026-06-26 | [Secrets](https://docs.lovable.dev/features/secrets) |
| Connector gateway | 第三方凭证保存在 Lovable，保存后 "not workspace members, not workspace admins, and not Lovable" 能读回；每连接器每项目每分钟 1,000 次；请求日志保留 6 个月 | 自动 | 全部 | 未注明 | [Integration security](https://docs.lovable.dev/integrations/security) |
| 终端用户登录 | 邮箱密码、手机、Google、Microsoft、Apple、Sign in with Lovable、SAML 2.0、OIDC；无内置 MFA，无会话时长设置 | 泄露密码（HIBP）检查与“改密码须提供当前密码”在新项目默认开启；最小密码长度下限为 6 位，默认值文档未写明 | 登录方式未标明套餐限制；工作区策略 App login methods 为 Business 及以上 | 2026-02 至 2026-12 陆续上线 | [Authentication](https://docs.lovable.dev/features/authentication)；[Email auth](https://docs.lovable.dev/features/email-auth) |
| CAPTCHA | 用 hCaptcha 或 Cloudflare Turnstile 保护注册、登录、重置密码；不覆盖社交登录和 OIDC | 关闭 | 未标明限制 | 2026-12-07 | [CAPTCHA](https://docs.lovable.dev/features/captcha) |
| 私有存储桶与 Block public storage buckets | 新建桶默认私有；工作区开关禁止公开桶；Storage 视图生成的签名链接一小时过期 | 开启 | 全部 | 2025-11-26 | [Storage](https://docs.lovable.dev/features/storage) |
| 托管传输安全 | 自动证书、"TLS 1.2 or newer"、强制 HTTP 跳转 HTTPS、自动滥用防护；不可配置，文档未说明安全响应头、WAF、DDoS | 自动 | 全部 | 未注明 | [Hosting](https://docs.lovable.dev/features/hosting) |
| Website access（已发布应用的访问范围） | Public、Invite only、Workspace、Custom；靠 Lovable 账号登录来强制，撤销最长滞后一小时 | Public | Invite only 全部（Free 与 Pro 每项目 10 人）；Workspace 与 Custom 为 Business 及以上 | 2025-11-05；2026-10-08 | [Website access](https://docs.lovable.dev/features/website-access) |
| Trust center | 在 `/.well-known/trust.html` 公布 Lovable 观察到的正面事实；"informational, not a certification" | 关闭，需手动开启 | 全部 | 2026-08-07；2026-08-17 改为手动开启 | [Trust center](https://docs.lovable.dev/features/trust-center) |
| Drafts（草稿）与独立后端 | 草稿可带示例数据的独立后端；自有 Supabase 项目或建立失败时回退到线上后端，且 "No banner appears"；机密与连接器始终用线上值 | 仅内置后端可得到独立后端 | 全部 | 2026-09-09；2026-11-16 | [Drafts](https://docs.lovable.dev/features/drafts) |
| 备份、恢复、导出 | 每日一次，保留约 14 天；任何有编辑权限者可恢复且不可撤销；导出包含用户账号与密码哈希；不含存储文件，无时间点恢复 | 自动 | 未标明限制 | 2026-05-18；2026-07-03 | [Database backups](https://docs.lovable.dev/features/database-backups) |
| 数据库密码轮换 | 通过聊天请求并确认；publishable key 与 service-role key 的轮换未文档化 | 按需 | 内置后端 | 2026-09-30 | [Database access](https://docs.lovable.dev/features/database-access) |
| 日志与审计 | 运行日志界面范围 5 天，且 "they do not prove who made a particular database change"；工作区审计日志含 "Database query executed" 等事件，保留 13 周 | 日志自动记录 | 日志全部；审计日志仅 Enterprise | 未注明 | [Logs](https://docs.lovable.dev/features/logs)；[Audit logs](https://docs.lovable.dev/features/audit-logs) |
| Security center、定时扫描、Sensitive data scanning | 跨项目发现总览；定时高级检查（每项目每次 1 credit）；对聊天、内置数据库和存储的 PII 抽样扫描（每表约前 200 行） | 需配置 | Security center 为 Business 及以上；后两项仅 Enterprise | 2026-01-16；2026-06-01；2026-05-27 | [Security center](https://docs.lovable.dev/features/security-center)；[Sensitive data scanning](https://docs.lovable.dev/features/sensitive-data-scanning) |

### 检查器擅长查“有没有”，不擅长查“对不对”

两级检查的分工决定了它们的盲区。自动检查是规则和配置层面的：表有没有行级规则、有没有 "a rule that lets everyone in"、桶是否公开、依赖有没有已知漏洞。高级检查是 AI 通读代码，文档说它会 "check whether your server code follows the same ownership rules as your database"，并检查管理员操作是否 "check the user's role, not just that they signed in"，同时明确 "The automatic checks don't cover these." ([Lovable 文档：Security](https://docs.lovable.dev/features/security); [Lovable 文档：Security view](https://docs.lovable.dev/features/security-view))。也就是说，**最常见也最致命的“归属关系写错”只有手动触发的高级检查才会去看，而它是 AI 审 AI 的产物**。两者都是静态的，Lovable 自己在介绍渗透测试时写道 "Most security tools available to builders today — including Lovable's own Security Scanner — do static analysis." ([Lovable 博客，2026-03-24](https://lovable.dev/blog/announcing-pentesting))；真正对运行中的应用发请求的只有收费的 Aikido 渗透测试。官方对检查能力的定位是克制的："Lovable's checks find common security problems, but they can't guarantee that your app is secure or replace a full security review. For apps that handle sensitive data or critical tasks, consider a review by a security professional." ([Lovable 文档：Security](https://docs.lovable.dev/features/security))，2026 年 12 月 8 日的博客更直白："Checks can miss things" ([Lovable 博客，2026-12-08](https://lovable.dev/blog/redesigned-security-view))。这不是 Lovable 一家的短板，Supabase 在 2026 年 4 月推出 RLS Tester 预览功能时也承认 "Verifying the correctness of your RLS policies set up has always been a gap" ([Supabase 更新日志，2026-04-24](https://supabase.com/changelog/45233-feature-preview-rls-tester))。

名称上的混乱需要澄清，因为不同时期的文章说的其实是同一个两级功能。2025 年 4 月首发时叫 Security Scan（Lovable 2.0 博客的日期是 4 月 24 日，更新日志条目是 4 月 25 日），6 月 4 日增加 Security review，8 月称 Security Checker 2.0；2026 年 6 月 1 日改称 Basic scan 与 Deep scan，9 月 23 日改称 Quick security scan 与 Deep security scan，**11 月 23 日起的现行名称是 Automatic checks 与 Advanced checks** ([Lovable 更新日志](https://docs.lovable.dev/changelog); [Lovable 博客，2025-08-18](https://lovable.dev/blog/lovable-security))。阅读旧博客、媒体报道或第三方教程时应按这条线索对应，功能范围以现行文档为准。

发布环节的强制力同样取决于配置。文档明说 "Findings don't block publishing by default." ([Lovable 文档：Publish](https://docs.lovable.dev/features/publish))；2026 年 11 月 12 日起，内置后端项目有严重发现时会弹出对话框，但可以点 "Publish anyway"。唯一的硬闸是工作区开关 Block publishing with critical issues，它默认关闭，而且 "The block uses the latest results of each check, even when they are outdated"，把某条发现标为忽略就不再计入；文档还提醒 "Passing the block does not prove that your app is secure. Test your app's access rules before publishing."，并建议 "We recommend enabling this on every workspace." ([Lovable 文档：Privacy & security settings](https://docs.lovable.dev/features/privacy-and-security-settings))。还有两处官方口径不一致：2026 年 11 月 10 日的博客承诺当月推出 "Scheduled scans on all paid plans" ([Lovable 博客，2026-11-10](https://lovable.dev/blog/find-it-fix-it-ship-it))，而 12 月 11 日的文档仍写定时扫描仅限 Enterprise；2026 年 5 月至 6 月宣布的 Security memory 在现行文档中找不到。两处都应以文档为准，并当面向 Lovable 确认。

### 默认值决定了真实的安全水位

第一组关键默认值在 agent 一侧。Modify database（"Make schema and policy changes via SQL migrations"）和 Change data 默认都是 Always allow，2026 年 3 月 16 日的更新日志写明 "Cloud tools now auto-approve by default" ([Lovable 文档：Cloud](https://docs.lovable.dev/features/cloud); [Lovable 更新日志](https://docs.lovable.dev/changelog))。这意味着默认情况下 agent 修改表结构、改写 RLS 策略、改动线上数据都不需要人确认；该设置按账号生效，文档中没有工作区级别强制 SQL 审批的办法。Git 同步还留有一个旁路：文档提醒 "A merged pull request is a code review, not an approval to change your database." ([Lovable 文档：Database](https://docs.lovable.dev/features/database))。相比之下，文档对自有 Supabase 的描述是 "Schema changes run as reviewed migrations: Lovable writes the SQL, shows it to you, and asks for your approval in the project chat before running it." ([Lovable 文档：Connect to Supabase](https://docs.lovable.dev/integrations/supabase))。

第二组在终端用户认证一侧。文档强调 "Sign-in identifies a person but does not limit what they can see." ([Lovable 文档：Authentication](https://docs.lovable.dev/features/authentication))，登录只解决“是谁”，不解决“能看什么”。最小密码长度的下限是 6 位（默认值文档没有写明），文档自己建议 "A minimum of 8 is recommended" ([Lovable 文档：Email auth](https://docs.lovable.dev/features/email-auth))；CAPTCHA 于 2026 年 12 月 7 日才上线且默认关闭；没有文档化的内置 MFA，只能通过 SAML 或 OIDC 的身份提供方实现；"Lovable does not offer settings to limit how long a session lasts"；SAML 的域名设置是 "Domains route, they do not enforce" ([Lovable 文档：SAML SSO](https://docs.lovable.dev/features/saml-sso))。Disable sign-up、Enable anonymous users 和邮箱自动确认这三项的默认值文档没有说明，需要在项目里逐一确认。

第三组在发布与运维一侧。已发布应用默认对所有人开放，"By default, anyone with the link can visit your published app, on every plan."，并且 "A published app has no password." ([Lovable 文档：Website access](https://docs.lovable.dev/features/website-access))。Website access 是否同时拦住后端 Data API，文档没有说明；鉴于文档说密钥 "works from anywhere, not only from your app"，可以【推断】它只挡页面、不挡 API，内部应用不能靠它保护数据。预览与线上 "share the same backend and data"，在编辑器里改数据就是改生产库："Edits apply directly to your project's database, the same database your published app uses." ([Lovable 文档：Database](https://docs.lovable.dev/features/database))。2026 年 2 月 5 日推出的 Test and Live environments（Beta）已在 "As of March 24, 2026" 对新项目撤回，现行的替代是 11 月 16 日起带独立后端的草稿，但它在若干情况下会静默回退到线上后端，接受草稿时结构变更立即生效且不做备份 ([Lovable 文档：Drafts](https://docs.lovable.dev/features/drafts))。回滚代码不会回滚数据、存储设置和策略 ([Lovable 文档：History](https://docs.lovable.dev/features/projects/history))；后端在 "after about 7 days without activity" 以及 credits 归零时自动暂停 ([Lovable 文档：Pause or remove a database](https://docs.lovable.dev/features/database-pause-remove))。

托管层的保护在文档与宣传材料之间也有落差。文档只承诺自动 HTTPS、"TLS 1.2 or newer" 和自动滥用防护；WAF、网络隔离和限流（"a web application firewall, network isolation, encrypted storage, and adaptive rate limiting by IP, user, and workspace."）只出现在营销页，AES-256 与 TLS 1.3 只出现在博客 ([Lovable 文档：Hosting](https://docs.lovable.dev/features/hosting); [Lovable Security 页面](https://lovable.dev/security); [Lovable 博客，2026-03-24](https://lovable.dev/blog/a-founders-guide-to-lovable-security))，都不是可配置、可验证的功能。平台级“虚拟补丁”确有其事（见下一节的 TanStack 案例），但范围限于 Lovable 托管："If you host your app elsewhere, Lovable's hosting protections do not cover that deployment." ([Lovable 博客，2026-09-30](https://lovable.dev/blog/how-lovable-protects-your-app-from-a-tanstack-start-vulnerability))。密钥方面，有文档的轮换只有三项：数据库密码、`LOVABLE_API_KEY`、以及 JWT 签名密钥从 HS256 到 ES256 的单向迁移；publishable key 和 service-role key 如何轮换没有文档。Remix 出来的项目要 "treat a remix as a live app rather than an isolated test environment" ([Lovable 文档：Remix](https://docs.lovable.dev/features/projects/remix))，多个 Lovable 项目共用一个 Supabase 项目会 "overwrite each other's secrets, including `LOVABLE_API_KEY`" ([Lovable 文档：Connect to Supabase](https://docs.lovable.dev/integrations/supabase))。

## 实战记录：应用层反复栽在同一类访问规则错误上，平台自身也出过一次 76 天的权限回归

2025 年 3 月到 2026 年 12 月之间有据可查的公开事件可以分成两类：应用层事件（Lovable 生成的应用把自己用户的数据暴露出去）和平台层事件（Lovable 自身的缺陷）。下表按时间列出，并标明每一条资料的可信度。

| 时间 | 事件 | 层级 | 关键数字 | 资料可信度 | Lovable 的回应 |
|---|---|---|---|---|---|
| 2025-03 至 2025-05 | CVE-2025-48757：生成应用的 RLS 不足 | 应用层 | 1,645 个展示项目中 170 个（约 10.3%）、303 个端点暴露；官方 CVSS 3.1 评分 9.3 | CVE 记录与发现者原文均已全文阅读；发现者是竞争对手 Replit 的员工【利益相关】 | CVE 被标为 "disputed"；2025-04-24 上线 Security Scan；无修复版本 |
| 2026-02 | Discover 页面展示的一款 EdTech 应用 | 应用层 | 16 个漏洞（6 个严重）；18,697 条用户记录，含 4,538 个学生账号 | 媒体全文（The Register） | CISO 表示是否采纳扫描建议由用户决定 |
| 2026-02-03 至 2026-04-20 | 公开项目的聊天记录与源代码可被任意 Lovable 用户读取 | 平台层 | 暴露窗口 76 天；首份有效报告 57 天未升级；媒体称 "48 days"；受影响数量未公布 | Lovable 事后复盘（一手）与媒体全文 | 先称 "We did not suffer a data breach."，当天稍晚承认是 2 月的回归所致，两天后发布复盘并致歉 |
| 2026-05-07 | RedAccess 多平台扫描 | 应用层 | Lovable、Base44、Replit、Netlify 合计约 38 万个可公开访问的资产，约 5,000 个含敏感企业数据 | 【仅搜索摘要】（Axios） | 称配置 "is ultimately the creator's responsibility" |
| 2026-09-14 至 2026-10-13 | CVE-2026-102989：TanStack Start 反射型 XSS，CVSS 9.3 | 框架层 | 由 Lovable 自己的团队发现 | Lovable 博客与 CVE 记录（一手） | 在托管层部署防火墙规则，随后公开披露 |
| 2026-11-02 | Crissy Field 与 Handelsblatt 的研究 | 应用层 | 159,041 个项目中 34,545 个使用 Supabase，其中 24,664 个无需登录即返回记录，7,403 个暴露含邮箱的表 | 【仅搜索摘要】加一篇【二手来源】；多家二手报道的数字一致，原报告未读到 | 据转述称这是 Supabase 配置的普遍问题而非平台缺陷【二手来源】；也有报道称未见公开回应 |

### CVE-2025-48757：没有“修复版本”的漏洞，争议的是责任而不是事实

发现者是 Replit 的 Matt Palmer 和 Kody Low。Replit 是 Lovable 的直接竞争对手，评估动机时必须记住这一点【利益相关】，但事实部分有官方 CVE 记录佐证。2025 年 3 月 20 日，他们在 Lovable 生成的站点 Linkable 上发现改一下查询就能读出整张 `users` 表；次日对 Lovable 展示页上的项目做了扫描，结果是 "303 endpoints across 170 projects (approximately 10.3% of the 1645 analyzed) with inadequate RLS settings" ([Palmer 声明，2025-05-29](https://mattpalmer.io/posts/statement-on-CVE-2025-48757/))。这次扫描只访问了首页、只测了未登录读取，所以 10.3% 是 2025 年初一个样本的下限，不能当作今天的失败率。根因描述正是“设计原理”一节所讲的架构本身："Lovable creates frontend applications that make direct REST API calls against the database from the client, using a public and unprivileged anon key, while relying exclusively on RLS to ensure the privacy and integrity of the contents of the database." ([Palmer CVE 说明，2025-05-29](https://mattpalmer.io/posts/CVE-2025-48757/))。5 月 24 日他们还确认了写入：去掉授权头后，插入一条 `"payment_status": "paid"` 的记录被接受，等于绕过了支付环节。

官方 CVE 记录的描述是 "An insufficient database Row-Level Security policy in Lovable through 2025-04-15 allows remote unauthenticated attackers to read or write to arbitrary database tables of generated sites."，归类 CWE-863，CVSS 3.1 评分 9.3（Critical），同时带有 "disputed" 标签，理由原文是 "NOTE: this is disputed by the Supplier because each individual customer of the Lovable platform accepts a responsibility over protecting the data of their application." ([CVE 记录](https://raw.githubusercontent.com/CVEProject/cvelistV5/main/cves/2025/48xxx/CVE-2025-48757.json))。评分上有三个数字：官方记录 9.3，Palmer 文章印的是 8.26，他邮件里的向量按公式算出来是 8.6；应以官方记录为准，三者都在高危或严重区间。**这条争议标签争的是责任归属而不是事实**：Lovable 并未否认数据可读，只是主张保护数据是客户的责任。Lovable 的回应是在 2025 年 4 月 24 日随 Lovable 2.0 推出 Security Scan，但发现者指出它 "merely checks for the existence of any RLS policy, not its correctness or alignment with application logic"；CVE 文章写明 "Fixed Versions: None"，也就是说每个应用都要逐一自查 ([Palmer 声明](https://mattpalmer.io/posts/statement-on-CVE-2025-48757/); [Palmer CVE 说明](https://mattpalmer.io/posts/CVE-2025-48757/))。

### 2026 年 2 月的 EdTech 应用：被官方展示的应用，判断条件写反了

The Register 2026 年 2 月 27 日报道，研究者 Taimur Khan 在一款托管于 Lovable、出现在 Discover 展示页（浏览量超过 10 万）的 EdTech 应用里找到 16 个漏洞，其中 6 个严重，共暴露 18,697 条用户记录，包括 4,538 个学生账号。问题出在 AI 写的 Supabase RPC 访问控制上，逻辑被写反了，"essentially blocking authenticated users and allowing access to unauthenticated users"；研究者通过客服渠道报告后，工单 "closed without response" ([The Register，2026-02-27](https://www.theregister.com/2026/02/27/lovable_app_vulnerabilities))。Lovable CISO 的回应把责任放在应用创建者一侧："Any project built with Lovable includes a free security scan before publishing ... Ultimately, it is at the discretion of the user to implement these recommendations. In this case, that implementation did not happen."，并指出 "the vulnerable database is not hosted by Lovable"（该应用用的是创建者自己的 Supabase 项目）。这起事件有两点对采用方很重要。第一，写反的判断条件是业务逻辑错误，“有没有 RLS”这类检查未必能发现。第二，Lovable 的漏洞披露计划只接收针对 Lovable 自身产品的报告，滥用举报表单里也没有“第三方举报某个客户应用正在泄露数据”这一类别 ([Lovable security-issues 页面](https://lovable.dev/security-issues); [Lovable abuse 页面](https://lovable.dev/abuse))。**如果你的应用出了问题，外部研究者很可能找不到门路通知你。**

### 2026 年 4 月的平台事件：76 天、57 天和 48 天分别指什么

这是唯一一起得到确认的平台层事件，受影响的不是应用数据库本身，而是 Lovable 编辑器里的项目数据。Lovable 4 月 22 日的复盘写道："Private projects and Lovable Cloud were never impacted. Between February 3, 2026 and April 20, 2026 public project chat history and source code could potentially be accessed by any Lovable user provided they had a project link."；原因是 "In February 2026, backend regressions re-enabled public access to chat history and source code on public projects."；并承认 "Multiple researchers reported this issue through our Responsible Disclosure Programs on HackerOne — the first on February 22, 2026. All reports were closed without being escalated to our internal security team." ([Lovable 复盘，2026-04-22](https://lovable.dev/blog/our-response-to-the-april-2026-incident))。

关于持续时间，资料中有三个数字，它们量的是不同的区间。按 Lovable 自己给出的日期，**暴露窗口是 2 月 3 日至 4 月 20 日，共 76 天**；从 2 月 22 日第一份有效报告算起，报告被搁置了 57 天；媒体广泛引用的 "48 days" 出自研究者 @weezerOSINT，他的 HackerOne 报告提交于 3 月 3 日，被标为重复，到 4 月 20 日公开时正好 48 天 ([The Register，2026-04-20](https://www.theregister.com/2026/04/20/lovable_denies_data_leak/))。窗口长度应以 Lovable 的复盘为准，48 天只是其中一位研究者的等待时间。复盘里所说的 "We shipped a fix within two hours" 是从问题被公开那一刻算起的。

影响范围也有分歧。研究者称源代码、数据库凭证、AI 聊天记录和客户数据都能被任何免费账号读取；Lovable 只承认聊天记录和源代码，且没有公布受影响项目的数量，OECD 事件库中“超过 24,000 个项目”的数字属于【仅搜索摘要】且未经证实 ([The Register，2026-04-20](https://www.theregister.com/2026/04/20/lovable_denies_data_leak/); [OECD.AI 事件条目](https://oecd.ai/en/incidents/2026-04-20-b869))。合理的解读【推断】是：通往数据库内容的路径是间接的，取决于源代码和聊天记录里是否留有凭证或被粘贴进去的个人数据；代码里含 service-role key 的项目等于整库暴露，只含公开密钥且 RLS 正确的项目不受这条路径影响。至于 Lovable Cloud 项目未受影响，目前只有 Lovable 自己的陈述。

Lovable 的应对先抑后扬。4 月 20 日的第一份声明是 "To be clear: We did not suffer a data breach."，并称公开项目的代码可见是有意设计；两天后的复盘承认 "Our first public response was dismissive and failed to acknowledge the real concern." ([The Register，2026-04-20](https://www.theregister.com/2026/04/20/lovable_denies_data_leak/); [Lovable 复盘，2026-04-22](https://lovable.dev/blog/our-response-to-the-april-2026-incident))。修复措施包括撤销回归、把历史上所有公开项目改为私有、移除“公开”可见性、重建 HackerOne 分诊流程。但复盘中承诺的“核查 2 月 3 日至 4 月 20 日期间哪些公开项目被他人查看过”，截至 2026 年 12 月 11 日没有找到公布的结果。此后没有发现新的平台层事件，不过这只是公开报道层面的弱证据。

与这起事件相关的两组日期在资料中并不一致，这里一并厘清。先看“公开”可见性被移除的日期：文档页写 "Starting April 22, 2026: You can no longer create public projects. Public project visibility has been completely removed."，更新日志的条目日期则是 4 月 24 日（"Public project visibility has been removed. All public projects have been updated to *workspace* visibility"）。两者都是 Lovable 的一手资料，4 月 22 日应理解为生效日（与复盘同日），4 月 24 日是更新日志的发布日 ([Lovable 文档：Project visibility](https://docs.lovable.dev/features/project-visibility); [Lovable 更新日志](https://docs.lovable.dev/changelog))。再看项目“默认私有”的日期，它其实分两步：文档写 "Starting November 6, 2025: New projects default to workspace visibility for all plans"，更新日志在 2025 年 12 月 10 日再把此前默认值仍为公开的工作区统一改掉；复盘里写的是带星号的 "November 2025*"（星号注明此前对外沟通中的日期有误），The Register 写的是 "In December 2025"。应以 Lovable 的文档和更新日志为准：新项目自 2025 年 11 月 6 日起默认私有，存量工作区的默认值在 12 月 10 日改完，而已经存在的公开项目直到 2026 年 4 月才被强制转为私有，这正是它们会被这次回归波及的原因。

### 2026 年 11 月的 Crissy Field 研究：数字惊人，但我们没有读到原文

这项研究由德国安全公司 Crissy Field 与《商报》（Handelsblatt）合作，2026 年 11 月 2 日发表。**需要先说明证据等级：本报告依据的只是搜索结果摘要和一篇全文读到的二手文章，原始报告、Handelsblatt 和 Cybernews 的报道都没有读到。** 在这个前提下，被多方复述的漏斗是：从 Common Crawl 网页存档取得 159,041 个 Lovable 项目，时间范围是 2025 年 12 月至 2026 年 9 月（二手来源对它的描述不一，有的说是这段时间“发布”的项目，有的说是这段时间“在线”的项目），其中 34,545 个使用 Supabase（占 21.7%），这当中 24,664 个的数据库无需登录即返回记录（占 71.4%），7,403 个项目暴露了含邮箱地址的表（共 10,560 张表，占返回记录项目的 30%，占使用 Supabase 项目的 21.4%）；被点名的例子包括一千多条护照记录，以及一个论坛的 20 多万条聊天消息和 8 万份用户资料【仅搜索摘要】 ([vibegraveyard.ai 摘要](https://vibegraveyard.ai/story/crissy-field-lovable-apps-supabase-exposure-study/); [Cybernews 报道](https://cybernews.com/security/lovable-ai-apps-expose-personal-information/); [dev.to 二手文章，2026-12-08](https://dev.to/lucagennaro/lovable-supabase-after-the-crissy-field-study-rls-on-is-not-rls-right-2enn))。几条限定同样重要：样本来自网页存档，不代表全部 Lovable 应用；“返回了记录”是上限指标，目录或内容类的表本来就可能公开，含邮箱的表才是更站得住的个人数据暴露指标；内置后端的项目是否计入不明。成稿后的补充检索（2026 年 12 月 11 日）显示，多家二手报道复述了同一组数字，并补充了三点【仅搜索摘要】：研究方只发了只读请求，用的是页面本来就交给每个浏览器的公开密钥；另一个流传的数字“约 4,000 个”是研究方按 85% 置信度阈值标出的更窄子集，与上述漏斗并不冲突；研究方自己提醒，这不是 Lovable 或 Supabase 基础设施被攻破，30% 的命中率也不能当作全部 Lovable 应用的确认泄露率 ([Techzine 报道](https://www.techzine.eu/news/security/145550/thousands-of-lovable-apps-are-leaking-personal-data/); [Daily Security Review 报道](https://dailysecurityreview.com/cyber-security/24664-lovable-built-apps-leak-passports-and-chat-messages/); [FourWeekMBA 报道](https://fourweekmba.com/ai-lovable-study-30-of-checked-apps-left-email-records-open/))。Lovable 在 11 月 14 日的答复，据二手转述，是把 RLS 不足或未配置称为 Supabase 部署中的已知普遍问题而非平台缺陷，并指向内置扫描；但各家二手报道在这一点上并不一致，也有报道称没有看到 Lovable 的公开回应，这段答复只能当作未经证实的转述。

这项研究的意义在于时间：样本取自 2025 年 12 月至 2026 年 9 月，那时 Security Scan、Supabase Security Advisor 集成和 Security Checker 2.0 都已存在。如果样本确实是这段时间新发布的项目，结论就是**可以被忽略的建议式扫描没有在规模上阻止暴露**【推断】；如果样本只是这段时间仍然在线的项目，其中会混有更早建成的老应用，这个推断要打折扣，但至少说明存量应用没有被追溯修复。Lovable 安全负责人在研究发表八天后的博客里写道 "The most common issue we see in Lovable apps is data access rules that are too open" ([Lovable 博客，2026-11-10](https://lovable.dev/blog/find-it-fix-it-ship-it))，随后在 11 月 18 日让发布拦截覆盖所有发布渠道，11 月 23 日重做了检查功能。

### 其余证据：这是一类问题，不是 Lovable 独有，但也没有可信的失败率

2026 年 5 月 RedAccess 的多平台扫描【仅搜索摘要】和 9 月 UpGuard 关于约 16,000 个暴露的 Supabase 数据库的报告（并非只针对 Lovable）说明，这是“浏览器直连数据库加 AI 写规则”这一类架构的通病 ([Axios，2026-05-07](https://www.axios.com/2026/05/07/loveable-replit-vibe-coding-privacy); [TechCrunch，2026-09-25](https://techcrunch.com/2026/09/25/some-supabase-customers-are-publicly-exposing-reams-of-peoples-data-to-the-web/))；The Next Web 的评语是 "Lovable is not uniquely insecure. It is representatively insecure." ([The Next Web，2026-04-21](https://thenextweb.com/news/lovable-vibe-coding-security-crisis-exposed))。正面的例子也有一个：2026 年 9 月 14 日 Lovable 自己的团队发现了 TanStack Start 的反射型 XSS（CVE-2026-102989，CVSS 9.3），先在托管层部署防火墙规则，9 月 30 日发博客说明，并称 "We have not found evidence of exploitation in the logs we have reviewed." ([Lovable 博客，2026-09-30](https://lovable.dev/blog/how-lovable-protects-your-app-from-a-tanstack-start-vulnerability); [CVE 记录](https://raw.githubusercontent.com/CVEProject/cvelistV5/main/cves/2026/102xxx/CVE-2026-102989.json))。

独立评估方面，**没有任何一项严谨的基准能说明 Lovable 生成的应用有多大比例存在访问控制问题**。Escape 在 2025 年 10 月发布了对 5,600 多个 vibe-coded 应用（约 4,000 个为 Lovable）的扫描结果，报告 2,000 多个漏洞、400 多个泄露的密钥和 175 处个人数据暴露，但它自己的落地页写的是 1.4K 个应用，口径不一【利益相关】 ([Escape 方法说明](https://escape.tech/blog/methodology-how-we-discovered-vulnerabilities-apps-built-with-vibe-coding/); [Escape 报告落地页](https://escape.tech/state-of-security-of-vibe-coded-apps))。Wiz 在 2025 年 9 月归纳了四类问题：把认证逻辑放在浏览器、密钥写进前端、数据库表对全网敞开、内部应用被公开发布 ([Wiz，2025-09-18](https://www.wiz.io/blog/common-security-risks-in-vibe-coded-apps))。其余从业者的小样本扫描给出的比例从 7% 到约 80% 不等，样本小、口径各异，多数作者出售审计服务【利益相关】；其中用同一工具跨平台比较时，Lovable 的结果持平或略好于对手，例如 Kolega 的统计是每个应用平均 14.1 个发现，Replit 为 26.1，Manus 为 29.9 ([Kolega，dev.to](https://dev.to/muhammad_hasan/we-built-24-apps-with-ai-three-platforms-561-vulnerabilities-gp7))。2026 年 12 月 8 日的一则单例测试中，一个明确要求租户隔离的新应用通过了 25 项隔离检查中的 24 项 ([kurosworks，dev.to](https://dev.to/kurosworks/a-lovable-app-passed-24-of-25-isolation-checks-the-one-it-missed-wasnt-a-leak-yet-4d4))。这说明新生成的简单应用起点不差，风险更多来自多轮“修一下”的迭代，以及后加的支付、邀请、角色和服务端代码。

把这些案例放在一起，反复出现的是同一组十类问题：缺失 RLS；RLS 过宽或只判断角色不判断归属；写入路径无保护；只在前端做授权；RPC、SECURITY DEFINER 函数或使用 `service_role` 的函数逻辑有误；密钥出现在前端包、仓库、聊天或表里；存储桶与文件引用；缺少限流与邮箱验证；内部应用被公开发布；敏感个人数据放在薄弱的控制之后。通过用户可改的角色列提权是专家预期的变体，但在读到的资料中没有公开案例。过程上的诱因是迭代式重新生成，一位从业者的说法是 "a regenerated migration can add a new USING (true) without telling you."【二手来源】【利益相关】 ([dev.to，2026-12-08](https://dev.to/lucagennaro/lovable-supabase-after-the-crissy-field-study-rls-on-is-not-rls-right-2enn))。

还有一处检测盲区值得单独指出。Lovable 2025 年 6 月称已把 Supabase 的 Security Advisor 集成进来，但现行自动检查的规则清单没有文档 ([Lovable 博客，2025-06-09](https://lovable.dev/blog/secure-vibe-coding))。而 Supabase 的 lint 0024 在文档与开源代码之间互相矛盾：文档把 SELECT 上的 `USING (true)` 列为可检出，开源 lint 的说明却写着 "SELECT policies with `USING (true)` are intentionally excluded as this pattern is often used deliberately for public read access." ([Supabase 文档：Advisors lint 0024](https://supabase.com/docs/guides/observability/advisors?lint=0024_permissive_rls_policy); [splinter 源码](https://raw.githubusercontent.com/supabase/splinter/main/lints/0024_rls_policy_always_true.sql))。如果线上实现与开源代码一致，一条 `for select using (true)` 的策略放在个人数据表上可能不会产生任何告警。这一点没有在托管环境或 Lovable 的检查里验证过，建议在测试项目里故意放一条这样的策略，看 Lovable 的检查是否报出。

披露与响应的模式同样需要纳入判断：三起有记录的事件里，第一份报告都被忽略、否认或关闭；Lovable 的 HackerOne 计划只覆盖自身产品，页面上没有写明赏金金额 ([Lovable security-issues 页面](https://lovable.dev/security-issues))。可比的例子是 Base44：Wiz 报告其认证绕过后不到 24 小时即修复 ([Wiz，2025-07-29](https://www.wiz.io/blog/critical-vulnerability-base44))。换一家构建平台并不能消除这类风险，能消除它的是让浏览器不再直接访问数据库的架构【推断】。

## 责任与治理：合同把应用安全划给客户，套餐决定你能拿到多少凭证与管控

### 责任边界：平台负责“提供控制”，你负责“控制是否正确”

Lovable 没有发布正式的责任共担矩阵，但各处表述高度一致。文档写 "You are still responsible for your app's security." ([Lovable 文档：Security](https://docs.lovable.dev/features/security))；2026 年 10 月 15 日的博客写 "Lovable provides platform protections and app security checks. You decide what data to use, who can access it, and what the app should let them do." ([Lovable 博客，2026-10-15](https://lovable.dev/blog/financial-services-marketing-data-access-and-security))。服务条款更直接："You are responsible for your Customer Data and for the applications and projects you build"；关于 AI 产出，"AI Output may contain errors, inaccuracies, or other issues and should not be relied upon without independent review and testing. You are solely responsible for reviewing, validating, and using any AI Output"；服务按现状提供，"WE DO NOT GUARANTEE THAT THE SERVICES WILL BE UNINTERRUPTED, SECURE, ERROR-FREE"；赔偿上限是索赔前 12 个月已付的费用，客户数据丢失被排除在外，"EXCEPT TO THE EXTENT CAUSED BY OUR GROSS NEGLIGENCE OR WILLFUL MISCONDUCT" ([Lovable Terms，2026-08-28 更新](https://lovable.dev/terms))。DPA 第 3 条让客户确认 "it is responsible for certain configurations and design decisions for the services and is responsible for implementing those configurations and design decisions in a secure manner"；第 6 条的泄露通知时限是 "without undue delay after confirming"，没有小时数，且由客户导致的泄露不在此列；第 13 条要求客户就其 "instructions or configurations" 引起的索赔承担赔偿 ([Lovable DPA，2025-11-06 更新](https://lovable.dev/data-processing-agreement))。Supabase 一层的立场相同："Supabase places very few guard-rails around your database." ([Supabase 文档：Shared responsibility model](https://supabase.com/docs/guides/deployment/shared-responsibility-model))。把 2025 年 CVE 上的争议标签、2026 年 2 月 CISO 的表态和 11 月对 Crissy Field 研究的答复连起来看，Lovable 的立场始终如一：访问规则是否正确是构建者的事。**采用方应当按“应用出了事，Lovable 不会替你通知用户，也不会替你修”来做预案**【推断】。

有一条硬约束必须在立项时就确认。文档 FAQ 对“能否存放健康、支付卡或政府证件数据”的回答是 "Not under the standard terms. Lovable's Terms of Service do not allow protected health information, payment card data, financial account numbers, government identifiers, or biometric data through Lovable, including in the apps you build"，并写明 "Lovable is not HIPAA-compliant and does not sign Business Associate Agreements" ([Lovable 文档：FAQ](https://docs.lovable.dev/introduction/faq))；2026 年 10 月的博客补充说，DPA 第 3.8 条禁止提供这类数据，而且 "Access controls and EU inference do not override those restrictions." ([Lovable 博客，2026-10-15](https://lovable.dev/blog/financial-services-marketing-data-access-and-security))。实名证件号、银行卡号这类字段是否落入禁区，需要向销售取得书面确认后再建表。应用内部的审计轨迹也要自己设计，同一篇博客的说法是 "Workspace audit logs are not a complete archive of everything your app's users do."。

### 合规凭证：文档说“持有”，博客说“对齐”，报告要在 NDA 下自己看

Lovable 的合规措辞在官方材料之间并不一致。文档 FAQ（2026 年 12 月 11 日读取）写 "Lovable holds SOC 2 Type II, ISO 27001:2022, and AIUC-1 certifications." ([Lovable 文档：FAQ](https://docs.lovable.dev/introduction/faq))；2026 年 3 月 24 日的博客写的是 "Lovable is ISO 27001:2022 certified and SOC 2 Type II aligned, with security controls aligned to the SOC 2 Trust Services Criteria" ([Lovable 博客，2026-03-24](https://lovable.dev/blog/a-founders-guide-to-lovable-security))；2025 年 8 月 18 日的博客则是 "As of August 13, 2025, Lovable is officially SOC 2 Type 2 compliant." ([Lovable 博客，2025-08-18](https://lovable.dev/blog/lovable-security))；安全营销页的 FAQ 最弱，只说 "Lovable supports SOC 2 and GDPR requirements and provides security documentation and data protection agreements for enterprise review." ([Lovable Security 页面](https://lovable.dev/security))。夹在中间的还有一条外部报道：TechCrunch 2026 年 4 月 23 日称 Lovable 曾是合规服务商 Delve 的客户（Delve 因举报人指控其合规证据造假而陷入争议），Lovable 表示已在 2025 年底弃用该公司，并且 "has already re-completed one security certification, and is in process of redoing others" ([TechCrunch，2026-04-23](https://techcrunch.com/2026/04/23/another-customer-of-troubled-startup-delve-suffered-a-big-security-incident/))。这条报道恰好可以解释 3 月博客为什么用了 “aligned”，但这只是【推断】。**取舍结论：文档是最新的官方表述，可以作为“Lovable 现在声称持有”的依据；但认证的实际状态、审计机构和审计期间，只能以 NDA 下取得的报告原件为准。** AIUC-1 是 2026 年 7 月 22 日取得的，附带每季度的第三方红队测试 ([Lovable 博客，2026-07-22](https://lovable.dev/blog/aiuc-1))。

能公开读到的凭证细节很少。DPA 第 5 条承诺 "Lovable shall maintain SOC 2 Type II and ISO 27001 accreditations for the duration of the term of the Agreement."，报告须在申请、批准并接受保密义务后提供 ([Lovable DPA](https://lovable.dev/data-processing-agreement))。SOC 2 的范围是“安全、可用性、保密性”三项这一点属于【仅搜索摘要】，因为 trust.lovable.dev 在本次调研中无法读取。没有公开的内容包括：审计机构与审计期间；Lovable Cloud 即 Supabase 这一层是在审计范围内还是被作为下游服务机构剔除；ISO 证书范围；具名的次级处理者清单；平台渗透测试报告。DPA 没有技术与组织措施附件，也没有客户审计条款。次级处理者清单的获取方式官方自相矛盾：安全营销页说 "A current list of subprocessors is available upon request"，文档、DPA 和次级处理者页面则都指向 trust 门户。更重要的是 Lovable 自己强调的边界："Lovable's SOC 2, ISO 27001, GDPR, and AIUC-1 commitments cover the platform, not the apps you build."，以及 "For personal data inside your app, you are typically the controller and Lovable is your processor." ([Lovable 博客，2026-10-21](https://lovable.dev/blog/lovable-compliance-and-your-app))。

### 数据流向：训练默认值、模型留存与区域

AI 训练的默认值按套餐分叉。文档写明 "As of September 9, 2026, customer data from Free and Pro plans may be used to train" Lovable 的模型，除非每位用户各自在 Account settings → Preferences → AI model training 里关掉 "Use my Lovable content for model training"；退出只对之后生效，原文是 "Opting out takes effect going forward"。Business 与 Enterprise 默认排除在训练之外 ([Lovable 文档：Manage training data and privacy](https://docs.lovable.dev/features/business/data-opt-out))。所有套餐都适用的承诺是 "Your apps' end-user data and your account and billing details are not used for training" ([Lovable 文档：FAQ](https://docs.lovable.dev/introduction/faq))，但这个承诺是按数据所在位置定义的：粘贴进提示词、作为文件上传或硬编码进项目的客户样本数据属于客户数据，在 Free 与 Pro 上会进入训练范围。DPA 第 9 条还单列了 Service Data，Lovable 可将其用于训练自有模型，客户无权退出。

模型留存方面，营销页写 "Contracts restrict our AI providers from training on or retaining customer data." ([Lovable Security 页面](https://lovable.dev/security))，但文档披露了例外：Enterprise 的 Extended-retention models 设置原本默认关闭，而 "From December 17, 2026, extended-retention models are enabled by default in Enterprise workspaces."，除非管理员选择 Keep it off；开启后模型提供方可保留提示词与输出最多 30 天，被安全系统标记的内容最长 2 年 ([Lovable 文档：Privacy & security settings](https://docs.lovable.dev/features/privacy-and-security-settings))。这一默认值变更将在本报告日期的六天之后生效，Enterprise 客户应立即确认该设置的取值。文档同时列出 Claude 系列、GPT-6.1 Terra、Gemini Omni 1.1 Flash 等 "are not zero-data-retention models: their provider stores requests." ([Lovable 文档：AI features](https://docs.lovable.dev/features/ai))。营销页与文档不一致时以文档为准。另一个容易忽略的默认值是 AI app context：应用内 AI 调用的完整请求与响应保留 180 天，在 Free 与 Pro 上默认开启，在 Business 与 Enterprise 上默认关闭 ([Lovable 文档：AI features](https://docs.lovable.dev/features/ai))。

区域是存储位置的控制，不是处理位置的保证。三个大区里，Europe 的定义是 "Europe, Middle East, and Africa"，Asia Pacific 没有写明城市；国家级区域只对 Enterprise 按申请开放；仅覆盖模型请求、不覆盖存储的 EU inference 也是 Enterprise 专属（2026 年 10 月 1 日起） ([Lovable 文档：Privacy & security settings](https://docs.lovable.dev/features/privacy-and-security-settings); [Lovable 文档：EU inference](https://docs.lovable.dev/features/eu-inference))。服务条款的兜底是 "Unless we expressly agree otherwise in writing, we do not guarantee that data transmitted through the Platform or the AI Gateway will be processed or stored in any particular country or region." ([Lovable Terms](https://lovable.dev/terms))。此外，agent 默认可以读取并修改生产行，它读到的内容会随提示词进入第三方模型提供方。

### 谁能碰到生产数据：编辑者、agent，以及任何接入 MCP 的 AI 客户端

RLS 只约束应用用户和匿名访问者，不约束项目的操作者。Editor 角色默认就可以发布和管理项目设置；任何有编辑权限的人都能在编辑器里浏览、修改、导出线上数据（"Anyone with edit access to the project can read the whole table."），运行 SQL editor、恢复备份、接受草稿 ([Lovable 文档：Database](https://docs.lovable.dev/features/database); [Lovable 文档：Collaboration](https://docs.lovable.dev/features/collaboration))。项目访问与已发布应用的访问是两套独立设置：在 Free 与 Pro 上项目对整个工作区可见，Restricted 仅 Business 及以上可用。

更宽的口子是 Lovable MCP server，它自 2026 年 6 月 3 日起对包括 Free 在内的所有套餐开放。文档对工具的描述是 "`query_database` | Run an SQL query against the project's live database. The query can read data, change data, and change the database's structure"，并提醒 "A connected client acts as you across all your workspaces and projects, not only one project." ([Lovable 文档：Lovable MCP server](https://docs.lovable.dev/integrations/lovable-mcp-server))。Lovable 自己的开源仓库说得更干脆："`query_database` has full read, write and schema permissions." ([lovablelabs/mcp：commands/db.md](https://raw.githubusercontent.com/lovablelabs/mcp/main/commands/db.md))。【一手观察，未调用工具】在本次调研会话可用的 Lovable MCP 连接器里（2026 年 12 月 11 日），工具描述与文档吻合：`query_database` 的说明是 "Execute a SQL query against a project's cloud PostgreSQL database… Supports SELECT, INSERT, UPDATE, DELETE, and DDL statements… write operations (INSERT, UPDATE, DELETE, DROP) modify production data permanently"，并注明如果 "the database is not managed by Lovable, this tool can't query the project's database"；数据库相关的工具名只有 `get_database_status`、`enable_database` 和 `query_database`；`set_project_visibility` 的说明则写着 "This sets editor access only: who can open the published app is set separately."。这些工具在调研中没有被调用，因此角色校验、限额和确认步骤的实际行为都未经测试。

这条通道的控制相当粗。OAuth scope 只有 `offline`、`projects:read`、`projects:write`、`workspaces:read`、`workspaces:write`，没有数据库专用的 scope；写操作前的确认只存在于 AI 客户端一侧，仓库 README 的原话是要让这些确认 "enforced rather than only promised" 就得在客户端里把工具设为每次询问 ([lovablelabs/mcp README](https://raw.githubusercontent.com/lovablelabs/mcp/main/README.md))。仓库还提到经此写入的行 "have no signed-in author"，更新日志里出现 "service-role attribution" 字样，由此【推断】RLS 对这条路径不起作用。管理开关只有工作区设置 Third-party MCP clients：Free 与 Pro 上 "always enabled. It cannot be disabled."，Business 默认开启、管理员可关；Enterprise 的默认值官方自相矛盾，设置参考页写新建的 Enterprise 工作区为 enabled，Enterprise 概览页和仓库 README 都写默认 disabled，必须在自己的工作区里实际查看 ([Lovable 文档：Privacy & security settings](https://docs.lovable.dev/features/privacy-and-security-settings); [Lovable 文档：Lovable for Enterprise](https://docs.lovable.dev/introduction/lovable-for-enterprise))。只有 Enterprise 的审计日志里有 "Database query executed" 事件，它能否区分 MCP 来源、是否记录 SQL 文本都没有文档；提示词审查钩子也看不到这条通道，文档写明经 API 或 MCP 发送的消息 "are not checked" ([Lovable 文档：Events & hooks](https://docs.lovable.dev/api-reference/events-and-hooks))。**实际的生产数据边界因此是：每一个有编辑权限的人，加上代表他们行动的每一个 AI 客户端和 API key**【推断】；一个被提示词注入的外部 agent 理论上可以跨该用户的所有工作区读走或毁掉数据。连接自有 Supabase 的项目不在这些数据库工具的范围内，这是把生产库放在自有 Supabase 的一个实际理由。

工作区层面还有几个偏宽的默认值：SSO 会话时长在选定之前是 Indefinite，验证域名后自动加入的默认角色是 editor，External project collaborators 默认 Allow all ([Lovable 文档：SSO](https://docs.lovable.dev/features/business/sso); [Lovable 文档：Workspace identity](https://docs.lovable.dev/features/workspace-identity); [Lovable 文档：Privacy & security settings](https://docs.lovable.dev/features/privacy-and-security-settings))。

### 套餐差异：Business 是处理个人数据的合同底线，Enterprise 才有审计证据

| 能力 | Free 与 Pro | Business（每月 50 美元起） | Enterprise（合同价） |
|---|---|---|---|
| 单项目技术防护（RLS 代写、两级检查、Fix、机密托管、私有桶、发布拦截开关、Git 同步） | 有 | 有 | 有 |
| Data Processing Agreement | 无 | 有；降级后即失效 | 有，可申请定制 DPA |
| AI 模型训练 | 默认可用于训练，须逐账号退出 | 默认排除 | 默认排除 |
| 项目访问设为 Restricted、工作区只读 | 无，项目对整个工作区可见 | 有 | 有 |
| 已发布应用的访问范围 | Public 或 Invite only（每项目 10 人） | 加 Workspace、Custom、默认访问范围、预览链接密码与有效期 | 加发布审批等工作区策略、App levels、禁用预览链接 |
| SSO、已验证域名、群组 | 无 | 有 | 有，另加 SCIM、强制 2FA、域锁定 |
| 跨项目安全总览（Security center） | 无 | 有 | 有，另加定时扫描、敏感数据扫描 |
| 审计日志与 SIEM 导出 | 无 | 无 | 有，保留 13 周 |
| Third-party MCP clients 开关 | 恒开，不可关闭 | 默认开，管理员可关 | 管理员可关；默认值文档矛盾 |
| API key、IP 白名单、Events & hooks | 无 | 有 | 有 |
| 区域与推理位置 | 三个大区 | 加工作区默认区域 | 加国家级区域（按申请）、EU inference、模型留存设置 |
| 支持 | Free 为社区，Pro 为邮件 | 优先支持 | 专属支持与 Custom SLA（内容未公开） |

上表依据官方套餐页、设置参考页和 Enterprise 概览页整理 ([Lovable 文档：Plans](https://docs.lovable.dev/introduction/subscription-plans); [Lovable 文档：Privacy & security settings](https://docs.lovable.dev/features/privacy-and-security-settings); [Lovable 文档：Lovable for Enterprise](https://docs.lovable.dev/introduction/lovable-for-enterprise); [Lovable 定价页](https://lovable.dev/pricing))，Pro 每月 25 美元起。由此得出的分级判断【推断】是：**Business 是在合同上可以处理第三方个人数据的最低档**（DPA、默认不训练、SSO、Restricted 项目）；**Enterprise 是能提供证据和强制力的最低档**（审计日志、SIEM 导出、发布审批、SCIM、强制 2FA）。Business 完全没有审计日志，这意味着在 Business 上无法事后回答“谁在什么时候查询或导出了生产库”。Free 与 Pro 既没有 DPA，也无法阻止成员把带数据库读写能力的外部 AI 客户端接进来。

### 内置后端还是自有 Supabase：便利与可控的取舍

自有 Supabase 项目换来的是可验证的控制：Supabase 面板与直接 SQL、可选的时间点恢复（最坏情况下恢复点目标 2 分钟）、具体到城市的区域（新加坡、东京、首尔、孟买、悉尼、法兰克福等）、Supabase 自己的 Security Advisor 和平台审计日志（Team 与 Enterprise 计划），以及不依赖 Lovable credits 的数据库可用性 ([Supabase 文档：Database backups](https://supabase.com/docs/guides/platform/backups); [Supabase 文档：Available regions](https://supabase.com/docs/guides/platform/regions); [Lovable 文档：Connect to Supabase](https://docs.lovable.dev/integrations/supabase))。失去的是 Lovable 编辑器内的后端视图、Lovable 托管的备份、托管的 Google 登录与应用用户的 SAML、CAPTCHA 设置、敏感数据扫描和草稿的独立后端。安全上有两点要注意。其一，Supabase 的网络限制同样不覆盖 HTTPS Data API，所以无论哪种后端，RLS 都是主要控制。其二，与 Supabase 的连接是组织级 OAuth 授权，Lovable 没有公布所请求的 scope，被连接组织里的每个项目都会对工作区的每位编辑者可用，稳妥的做法是为 Lovable 单独建一个 Supabase 组织【推断】。即使用了自有 Supabase 并启用其 HIPAA 附加项，Lovable 仍不签 BAA、条款仍禁止 PHI。

### 备份、可用性与可迁移性

内置后端每天备份一次、保留约 14 天，没有时间点恢复和按需备份，存储文件不在备份之内；DPA 第 3 条写明客户 "is solely responsible" 的事项包括 "Backing up Customer Personal Data" ([Lovable 文档：Database backups](https://docs.lovable.dev/features/database-backups); [Lovable DPA](https://lovable.dev/data-processing-agreement))。导出是一个 `pg_restore` 归档，每 24 小时一次、上限 500 GB，内含用户账号和密码哈希，应当按敏感资产保管。内置后端 "does not give you a direct database connection"。可用性与额度绑定：工作区 credits 用完时使用内置后端的应用会暂停，团队密集构建可能间接影响生产 ([Lovable 文档：Credits and usage](https://docs.lovable.dev/introduction/credits-and-usage))。标准条款里没有可用性承诺，Enterprise 的 Custom SLA 内容未公开，Enterprise 产品条款中严重问题的响应目标是约 12 个工作小时 ([Lovable Product Terms](https://lovable.dev/product-terms))。共享域名还有信誉风险：Proofpoint 称自 2025 年 2 月起每月在邮件威胁数据中标记出数以万计的 Lovable 链接【仅搜索摘要】 ([Proofpoint，2025-08](https://www.proofpoint.com/us/blog/threat-insight/cybercriminals-abuse-ai-website-creation-app-phishing))，服务条款自己也建议 "You should not rely on the permanent availability of any particular subdomain and should use custom domains for mission-critical applications." ([Lovable Terms](https://lovable.dev/terms))。代码归客户所有，Git 同步在所有套餐可用，这是最可靠的退出通道。

### 中国团队特有的未知项

官方文件对中国大陆只字未提，下面每一点都是待确认事项而不是结论。内置后端没有中国大陆或香港区域，最近的选项是未写明城市的 Asia Pacific；隐私政策和 DPA 列出的法律与跨境机制不包含中国《个人信息保护法》；界面语言不含中文；账号风控把通过 VPN、代理或 Tor 登录列为欺诈信号，而且 "Lovable does not share which signals triggered a denial" ([Lovable 文档：Create an account](https://docs.lovable.dev/introduction/create-an-account); [Lovable Privacy Policy](https://lovable.dev/privacy))。已发布应用共用 IP，文档承认 "Lovable can't lift a block that an internet provider applies." ([Lovable 文档：Hosting](https://docs.lovable.dev/features/hosting))。第三方网站关于大陆可用性的说法互相矛盾且属于【仅搜索摘要】。按文档的沉默来【推断】：使用内置后端意味着中国用户的个人数据存储在境外，并由境外模型提供方处理提示词，跨境合规工作完全落在应用运营方；这不是法律意见，需要本地律师判断。

## 上线前要做的三件事：定下 12 项配置、亲手做 11 项验证、把 16 个问题问到书面答复

前四节的发现可以收敛成三张表。第一张是把默认值改成适合真实数据的配置基线；第二张是不依赖 Lovable 检查器的独立验证；第三张是文档没有回答、需要 Lovable 书面答复的问题。三张表都以 2026 年 12 月 11 日的文档为准，设置名称保留英文以便在界面中查找。

### 配置：把“默认建议”改成“默认强制”

| 配置项 | 默认值 | 建议 | 所需套餐 | 依据 |
|---|---|---|---|---|
| 后端选型 | 内置后端 | 建第一张表之前决定。需要时间点恢复、具体城市的区域、Supabase 面板直查，或希望生产库不在 Lovable MCP 数据库工具的范围内，就选自有 Supabase，并为 Lovable 单独建一个 Supabase 组织 | 全部 | [Connect to Supabase](https://docs.lovable.dev/integrations/supabase) |
| 后端区域 | 个人默认为 "Closest to me"，启用后不可更改 | 启用后端之前明确选定区域 | 全部；国家级区域仅 Enterprise | [Cloud](https://docs.lovable.dev/features/cloud) |
| Agent permissions：Modify database、Change data、Read database | Always allow | 承载真实数据的项目改为 Ask each time。该设置按账号生效，每位有编辑权限的成员都要各自修改 | 全部 | [Cloud](https://docs.lovable.dev/features/cloud) |
| Block publishing with critical issues | 关闭 | 开启，并约定不得用“忽略”来绕过 | 全部 | [Privacy & security settings](https://docs.lovable.dev/features/privacy-and-security-settings) |
| Advanced checks | 手动触发 | 每次发布前运行，并确认结果没有被标为过期；Enterprise 开启定时扫描 | 全部；定时仅 Enterprise | [Security](https://docs.lovable.dev/features/security) |
| Website access | Public | 内部应用设为 Invite only 或 Workspace，同时记住它不保护后端 API | Invite only 全部；Workspace 为 Business 及以上 | [Website access](https://docs.lovable.dev/features/website-access) |
| 终端用户认证 | 最小密码长度下限 6 位（默认值未写明）；CAPTCHA 关闭；无内置 MFA | 密码至少 8 位；开启 CAPTCHA 与邮箱确认；核对 Disable sign-up 与 Enable anonymous users 的实际值；需要 MFA 时走 SAML 或 OIDC 身份提供方 | 内置后端 | [Email auth](https://docs.lovable.dev/features/email-auth)；[CAPTCHA](https://docs.lovable.dev/features/captcha) |
| Block public storage buckets | 开启 | 保持开启；用户上传的文件一律放私有桶，用短时效签名链接分发 | 全部 | [Storage](https://docs.lovable.dev/features/storage) |
| Third-party MCP clients | Free 与 Pro 恒开；Business 默认开 | 不需要就关闭；需要时在 AI 客户端里把 `query_database` 等工具设为每次询问 | 关闭需 Business 及以上 | [Privacy & security settings](https://docs.lovable.dev/features/privacy-and-security-settings) |
| AI 训练与模型留存 | Free 与 Pro 默认可用于训练；Enterprise 自 2026-12-17 起默认启用留存模型；AI app context 在 Free 与 Pro 默认开启 | 使用 Business 及以上；Enterprise 管理员确认 Extended-retention models 的取值；不把真实客户数据粘贴进提示词或上传为文件 | 视套餐 | [Manage training data](https://docs.lovable.dev/features/business/data-opt-out)；[Privacy & security settings](https://docs.lovable.dev/features/privacy-and-security-settings) |
| 工作区成员与身份 | Editor 可发布；SSO 会话为 Indefinite；外部协作者 Allow all；域名自动加入的角色为 editor | 生产项目只保留必要的编辑者；设定 SSO 会话时长；收紧外部协作者与自动加入角色；Enterprise 强制 2FA | Business 及以上 | [Workspace identity](https://docs.lovable.dev/features/workspace-identity)；[Privacy & security settings](https://docs.lovable.dev/features/privacy-and-security-settings) |
| 生产工作区与额度 | credits 用尽时内置后端暂停 | 生产应用放在独立工作区，并设置用量上限或自动充值 | 全部 | [Credits and usage](https://docs.lovable.dev/introduction/credits-and-usage) |

### 验证：用两个账号和一把公开密钥，绕开界面测每一张表

Supabase 文档给出的“仅所有者可访问”标准写法是下面这组语句，可以作为逐表对照的参照物 ([Supabase 文档：Row Level Security](https://supabase.com/docs/guides/database/postgres/row-level-security))。它同时体现了三条规则：先收回再按需授权；每个操作一条策略并写明角色；UPDATE 同时需要 USING 和 WITH CHECK。同一份文档对测试的态度很明确，要求对每张表、每种操作、`anon` 与 `authenticated` 两种角色分别断言允许和拒绝，因为 "Until the suite passes, you don't know whether the policies do what you intended."。

```sql
alter table profiles enable row level security;

revoke all on table profiles from anon, authenticated;
grant select, insert, update, delete on table profiles to authenticated;

create policy "Users can view their own profile."
on profiles for select
to authenticated
using ( (select auth.uid()) = user_id );

create policy "Users can create their own profile."
on profiles for insert
to authenticated
with check ( (select auth.uid()) = user_id );

create policy "Users can update their own profile."
on profiles for update
to authenticated
using ( (select auth.uid()) = user_id )       -- checks the existing row
with check ( (select auth.uid()) = user_id ); -- checks the resulting row

create policy "Users can delete their own profile."
on profiles for delete
to authenticated
using ( (select auth.uid()) = user_id );
```

| 验证项 | 做法 | 通过标准 |
|---|---|---|
| 表级 RLS 与授权 | 运行下方查询 1 和查询 3 | `public` 下没有未开启 RLS 的表；`anon` 只拥有确实需要的权限 |
| 策略内容 | 运行查询 2，逐条阅读 `qual` 与 `with_check` | 私有数据表上没有恒真条件，没有只写 `to authenticated` 而不含 `auth.uid()` 归属条件的策略；UPDATE 两个子句齐全 |
| 越权读取 | 注册测试账号 A 和 B，再加未登录状态，用前端里的地址和 publishable key 直接请求 Data API | A 读不到 B 的行；未登录读不到任何非公开数据。被 USING 过滤的请求不报错、只返回零行，所以要看返回的行数 |
| 越权写入与字段篡改 | 以 A 的身份修改 B 的行；修改自己行里的 `role`、订阅或支付状态等字段；插入伪造记录 | 全部被拒绝或影响零行 |
| 函数与视图 | 运行查询 4 和查询 5 | `anon` 与 `authenticated` 不能执行特权函数；视图带有 `security_invoker=true` |
| 服务端函数 | 不带登录态直接请求每个 edge function 或 server function 的地址；阅读代码，确认用令牌里的用户 ID 过滤 | 未授权请求被拒绝；使用管理员客户端的查询都带归属过滤 |
| 存储 | 未登录及以他人身份尝试列出和下载文件 | 只能访问自己的文件；没有公开桶 |
| 密钥 | 在前端构建产物、Git 仓库和聊天记录里搜索 service-role key 与第三方密钥 | 没有任何特权密钥出现在客户端或仓库 |
| 默认授权状态 | 运行查询 6；查看迁移文件里是否有显式的 `grant` 与 `enable row level security` | 清楚知道新建的表是否会自动授权给 `anon` 与 `authenticated` |
| 检查器盲区 | 在测试项目里故意放一条 `for select using (true)` 的策略和一张未开 RLS 的表，运行两级检查 | 弄清哪些问题会被报出、哪些不会 |
| 草稿与测试环境 | 确认草稿是否拿到了独立后端（回退时没有提示） | 破坏性测试不落在生产数据上 |

下面六条查询是本报告编写的示例，不是 Lovable 或 Supabase 文档的原文；它们只读取 PostgreSQL 系统目录，已在本地一个 PostgreSQL 16 测试实例上运行通过，但没有在 Lovable 环境里实测。内置后端没有直连，可在编辑器的 SQL editor 中运行；自有 Supabase 可在其 SQL Editor 中运行。每次让 agent 改过数据库之后都应重跑一遍，因为重新生成的迁移可能悄悄放宽策略。

```sql
-- 查询 1：public 模式下未开启 RLS 的表（期望结果为空）
select c.relname as table_name
from pg_class c
join pg_namespace n on n.oid = c.relnamespace
where n.nspname = 'public' and c.relkind in ('r', 'p') and not c.relrowsecurity
order by c.relname;

-- 查询 2：全部策略及其条件（逐条阅读 qual 与 with_check）
select tablename, policyname, roles, cmd, qual, with_check
from pg_policies
where schemaname = 'public'
order by tablename, cmd, policyname;

-- 查询 3：anon 与 authenticated 对每张表和视图的实际权限
select c.relname as object_name,
       has_table_privilege('anon', c.oid, 'select') as anon_select,
       has_table_privilege('anon', c.oid, 'insert') as anon_insert,
       has_table_privilege('anon', c.oid, 'update') as anon_update,
       has_table_privilege('anon', c.oid, 'delete') as anon_delete,
       has_table_privilege('authenticated', c.oid, 'select') as auth_select,
       has_table_privilege('authenticated', c.oid, 'insert') as auth_insert,
       has_table_privilege('authenticated', c.oid, 'update') as auth_update,
       has_table_privilege('authenticated', c.oid, 'delete') as auth_delete
from pg_class c
join pg_namespace n on n.oid = c.relnamespace
where n.nspname = 'public' and c.relkind in ('r', 'p', 'v', 'm')
order by c.relname;

-- 查询 4：public 模式下的 SECURITY DEFINER 函数，以及谁能执行
select p.proname as function_name,
       has_function_privilege('anon', p.oid, 'execute') as anon_can_execute,
       has_function_privilege('authenticated', p.oid, 'execute') as authenticated_can_execute
from pg_proc p
join pg_namespace n on n.oid = p.pronamespace
where n.nspname = 'public' and p.prosecdef
order by p.proname;

-- 查询 5：public 模式下的视图及其选项（应出现 security_invoker=true）
select c.relname as view_name, c.reloptions
from pg_class c
join pg_namespace n on n.oid = c.relnamespace
where n.nspname = 'public' and c.relkind = 'v'
order by c.relname;

-- 查询 6：新建对象的默认授权（default_acl 中出现 anon 或 authenticated，说明新表会自动授权）
select pg_get_userbyid(defaclrole) as owner_role,
       defaclnamespace::regnamespace as schema_name,
       defaclobjtype as object_type,
       defaclacl as default_acl
from pg_default_acl;
```

对最敏感的表还有一个结构性的做法：浏览器不需要直接访问的表，直接收回 `anon` 和 `authenticated` 的授权，只通过服务端函数读写。Supabase 给出的收口语句是 `revoke all on table public.your_table from anon, authenticated, service_role;`（按需保留服务端角色），并说明默认授权的变更只影响新对象，存量表要手工清理 ([Supabase 文档：Securing your API](https://supabase.com/docs/guides/api/securing-your-api))。这样做把“一条策略写错即公开”的单点故障去掉了，代价是每个服务端函数都要自己做授权。对处理敏感数据或关键业务的应用，Lovable 自己的建议也是请安全专业人员复核；可选的独立手段还有 Wiz 的代码扫描和 Aikido 的运行时渗透测试。

### 询问：文档没有回答、需要书面答复的 16 个问题

| 编号 | 向 Lovable 提出的问题 | 为什么重要 | 文档现状 |
|---|---|---|---|
| 1 | 内置后端的每个项目是否是独立的 Supabase 项目？由谁托管，在哪个云和城市？ | 隔离强度与数据驻留 | 文档只说独立数据库；独立 Supabase 项目的说法仅见于 2026 年 3 月的博客；未点名托管方 |
| 2 | Supabase 2026 年“新表不再自动授权”的变更是否已对 Lovable Cloud 项目生效？agent 生成的迁移是否总是包含显式 `GRANT` 与启用 RLS 的语句？是否存在平台强制的 RLS 不变量？ | 默认是否安全 | 未文档化 |
| 3 | Automatic checks 的完整规则清单是什么？能否检出 SELECT 上的恒真策略和只判断已登录的策略？ | 检查盲区 | 规则清单未文档化；Supabase 开源 lint 排除了 SELECT 上的 `USING (true)` |
| 4 | publishable key 与 service-role key 能否查看、导出和轮换？泄露后的处置流程是什么？应用里用的是新式密钥还是将于 2027 年初弃用的旧式密钥，迁移由谁负责？ | 密钥泄露应急与弃用影响 | 仅有数据库密码、`LOVABLE_API_KEY` 的轮换和 JWT 签名密钥迁移的文档 |
| 5 | Website access 是否同时限制后端 Data API？内置数据库能否设置网络限制或关闭 Data API？ | 内部应用的真实暴露面 | 未文档化 |
| 6 | Edge functions 与 server functions 的默认 JWT 校验、CORS 和限流是什么？ | 服务端暴露面 | 仅 2026 年 3 月的博客称默认受 JWT 保护 |
| 7 | MCP 的 `query_database` 需要什么项目角色和 scope？以哪个数据库角色执行？是否有服务端只读模式或审批？编辑器里的 agent permissions 对 MCP 调用是否生效？ | 生产数据的操作面 | 未文档化 |
| 8 | Enterprise 上 Third-party MCP clients 的默认值到底是开还是关？审计日志能否区分 MCP 来源并记录 SQL 文本？ | 管控与取证 | 两份官方文档互相矛盾；日志细节未文档化 |
| 9 | SOC 2 Type II 报告的审计机构、审计期间和范围是什么？Lovable Cloud 所依赖的 Supabase 层在范围内还是被剔除？2026 年 4 月所说“重做认证”的现状如何？ | 合规凭证 | 未公开，需在 NDA 下索取 |
| 10 | 完整的次级处理者清单及其所在地 | 数据流向 | 位于 trust 门户，本次调研无法读取 |
| 11 | Lovable 员工访问客户数据库的条件、审批与留痕 | 内部人风险 | DPA 附件称仅在客户批准时提供支持访问；应急流程未文档化 |
| 12 | 发现平台事件或某个已发布应用泄露数据时，是否通知应用所有者、多久通知？2026 年 4 月事件的访问核查结果是什么？ | 事件响应 | DPA 无小时数；核查结果未见公布 |
| 13 | Asia Pacific 区域的具体城市；Enterprise 的国家级区域能否选香港或新加坡 | 数据驻留 | 未文档化 |
| 14 | 中国相关：大陆网络可达性与是否接受中国大陆或香港客户及签约主体；是否提供《个人信息保护法》所需的标准合同或配合安全评估；实名证件号、手机支付标识是否属于禁止的敏感数据；支付方式、发票与中文支持；短信验证码是否支持大陆号码 | 合规与可用性 | 官方文件只字未提 |
| 15 | 是否有时间点恢复或按需备份？存储文件是否备份？Business 是否有任何可用性承诺？ | 业务连续性 | 文档为每日一次、约 14 天、无时间点恢复；Custom SLA 内容未公开 |
| 16 | 是否计划提供内置 MFA 与会话时长设置？Disable sign-up、Enable anonymous users 和邮箱自动确认的默认值是什么？定时扫描是否已扩展到所有付费套餐？ | 账号安全与持续检测 | 未文档化；2026 年 11 月博客的承诺与现行文档不一致 |

把配置、验证和询问合起来，可以按数据敏感度给出分级结论。不含真实个人数据的原型和内部工具，用 Free 或 Pro 即可，但要接受没有 DPA、内容默认可用于训练、无法关闭第三方 MCP 客户端这三点。含真实用户个人数据的应用，至少使用 Business，并完成上面的配置基线和独立验证；每次让 agent 改动数据库或服务端代码后重新验证。需要回答“谁动过生产数据”的场景使用 Enterprise，或者把生产库放在自有 Supabase 并启用其审计与时间点恢复。证件号、银行账号、支付卡、健康与生物特征数据，在取得 Lovable 的书面许可之前不要放进任何 Lovable 应用。

## 结论

这次调研最重要的发现不是某一个漏洞，而是一种不对称：这套技术栈里的每一层，无论是 Supabase 的 lint、Lovable 的自动检查还是发布拦截，都擅长发现“控制缺失”，却没有一层能判断“控制是否符合业务意图”，因为那份意图只存在于团队自己的头脑里。所以回报最高的投入不是更贵的套餐或再加一个扫描器，而是在写第一句提示词之前，先把每张表“谁能读写哪些行、哪些列”写成文字，再把它变成一套用两个账号反复执行的测试。有了这份人写的规格，“AI 检查 AI”才变成“AI 的产出接受人的规格检验”。这也是为什么风险会随应用的寿命上升：新生成的简单应用起点不差，问题多半出在第几十轮修改和后加的支付、角色、服务端函数上，安全验证必须是每次发布的例行动作，而不是上线前的一次性关卡。

第二个判断关乎走向。2026 年 5 月起新应用改用 TanStack Start，越来越多的逻辑从“数据库策略”转移到“持有管理员权限的服务端函数”，那里没有 RLS 兜底，也只有手动触发的 AI 检查会去看，下一批事故更可能出在这一层。同时，Lovable 在 2026 年 4 月事件之后的发布节奏（发布拦截、草稿独立后端、密码轮换、SBOM、CAPTCHA）显示它在快速补课，Supabase 也在收紧默认值，时间站在采用方一边；但三起事件中“先否认、后修复”的应对模式说明，监测和应急不能外包给平台。对准备采用的团队而言，合理的定位是把 Lovable 当作一个产出需要验收的高速构建工具：低敏感度数据可以放心用，真实个人数据要带着本报告的基线和测试用，受监管数据在标准条款下不该用；凡是文档里找不到的承诺，都应写进合同或至少落在书面答复里，并在三个月后对照更新日志复核一次。
