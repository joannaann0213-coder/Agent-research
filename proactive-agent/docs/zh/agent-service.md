# Agent 服务

[English](../en/agent-service.md)

`agent-server` 就是应用通过 [Agent API](agent-api.md) 使用的那个主动式 agent。它处在三方之间：应用，送来用户说的话和应用系统里发生的事；事件收件箱，把这一切变成一个个
run，同一条工作线同一时刻只有一个；Claude Managed Agents（CMA），托管 agent 循环和它的工具。本文说明它如何工作、出了问题怎么办、怎样运行。

## 总览

```mermaid
flowchart LR
    app["应用后端 / 客户端"] -- "Agent API：消息、事件、决定" --> server["agent-server"]
    server -- "更新：轮询、流、webhook" --> app
    server -- "中继：每个输入一个事件" --> inbox["事件收件箱"]
    inbox -- "领取 run、租约、挂起、恢复" --> server
    server -- "session、事件、vault（官方 SDK）" --> cma["Claude Managed Agents"]
    cma -- "MCP 调用，带 vault 凭据" --> mcp["第三方系统"]
```

一个应用是收件箱里的一个租户，每个用户是一个收件箱。用户和 agent 说的话保存在本服务自己的数据库里；收件箱只通过 id 知道“有事要做”。CMA
藏在一个端口 `ManagedAgents` 后面，有两个实现：基于官方 Java SDK 的适配器，以及测试和演示模式使用的脚本化替身。

## 从一条消息到一条回复

1. `POST /v1/users/{user_id}/messages` 保存消息，并在同一个事务里排好一个指向它的收件箱事件。提交之后，中继立刻把事件写进收件箱。
2. 收件箱等这条工作线安静片刻，然后把这条线上等待的事件作为一个 run 交出去，附带租约。
3. worker 领取这个 run，在租约的 epoch 下打开这一轮：租约已过期的 worker 再也写不进去。
4. 检查这条线的 session。已终止、平台不认识，或者被已死的回合留在忙碌状态的 session 会被替换或先让它停下；agent 重新配置过的会被换新。
5. 这一轮确定自己的边界：session 在本轮输入之前保存的最后一个事件。之后的一切都属于这一轮。
6. 打开 session 的流，读取边界之后已保存的内容，只有输入还不在时才发送。
7. 一直读到 session 在处理完输入之后变为空闲，途中回答等待中的工具调用：服务自带的工具立即回答，审批和提问交给人。
8. 在一个事务里保存回复并结束这一轮，记录更新，然后确认这个 run。

## 工作线、session 与回合

每个输入都属于一条工作线，线的 key 就是收件箱的 merge key，所以收件箱对一条线一次只跑一轮。每条线在 CMA 上有自己的 session，记得这条线上的事。

| 工作线 | key | 它的输入 | 用户得到什么 |
| --- | --- | --- | --- |
| 会话 | `conv:<conversation_id>` | 用户的消息 | agent 最后写的文字，作为回复 |
| 主题 | `task:<subject>` | 应用的事件和定时计划，前提是会话不由主 agent 服务 | 只有 agent 用 `notify_user` 发出的内容 |
| 主 agent 的会话 | `conv:<conversation_id>` | 用户的消息；应用发给主 agent 的事件和定时计划；它的 worker 的汇报；应用把什么交给了 worker 的告知 | 对消息的回复；在后台，只有 agent 用 `notify_user` 发出的内容 |
| 任务 | `work:<task_id>` | 主 agent 发给 worker 的内容、应用给这个 worker 的事件和定时计划，以及 worker 自己的跟进 | 什么都没有：worker 最后写的文字是给主 agent 的汇报 |

跟进在设置它的那条线上运行。因此会话所在的线也可以在后台工作，比如一小时后提醒用户某件事。

一条线的 session 无法再用时会被替换；agent 重新配置过或者用户的 vault 变了，会在两轮之间换新。每个 session 是这条线的新一代；会话的新 session 的第一个输入，会以用户和 agent 之前说过的话开头。服务记录在案的这条线的其他工作内容，新 session 会被指向它，并用
`read_events` 读取：agent 最近几个后台回合是关于什么的、当时告诉了用户什么、回合结束时写了什么；主 agent 还有它的任务。之所以走工具，是因为里面有其他系统和其他
agent 说的话。一个 session 只被告知一次（`thread.briefed_generation`）；worker 的新 session 则随它的工作拿到任务的记录。

## 主 agent 与 worker

配置里带有 `coordinator` 的 agent 是主 agent。应用发给它的事件和定时计划，不在每个主题各自的线上处理，而是在它所服务的会话那条线上处理，这样关于用户的一切都由同一个 session
得知。主 agent 用 `delegate_task` 开一个任务：一条独立的工作线 `work:<task_id>`，worker 的 agent 在这条线上、在自己的 session
里运行。双方从不直接调用对方。一方要给另一方的东西存成任务的一条记录，并在同一个事务里给对方的工作线排一个事件，于是收件箱像对待任何输入一样把它变成一个 run。

worker 跑在收件箱的 `batch` lane 上，这样 worker 的长回合不会挡住唤醒主 agent 的东西；这条 lane 的上限就是一个用户同时运行多少个
worker。worker 接触不到用户：它在一轮里最后写的文字就是汇报，汇报会唤醒主 agent；它的回合失败时，由服务替它写一条记录。

应用也可以自己把活交给 worker。在主 agent 服务的会话里，指明另一个 agent 的事件不会得到自己主题的线：它成为主 agent 的一个任务，每个主题一个，以那个
agent 为 worker。事件是给 worker 的一条记录；同一个事务里，第二条记录告诉主 agent，并给它的线排一个事件。指明另一个 agent 的定时计划，定时器仍然挂在主
agent 的线上；到点时，这条线上的 run 在主 agent 的任何回合之前，以同样的方式把它交给 worker，然后结束。于是，替用户干的活，没有哪一件是主
agent 没有通过收件箱得知的。

主 agent 还知道它的任务各自的现状。worker 要等人审批时有一条记录告诉它，怎么决定的又有一条。它没看过的记录都会交给它的下一个回合，不管那是后台的回合，还是用户的下一条消息；是后者时，服务会在消息前面说明有新情况要读。本来要送某条记录的
run，发现记录已经读过，就不跑回合直接结束。

哪些记录会唤醒主 agent、要求它告诉用户多少，取决于用户想要的主动程度：`proactive`、`balanced` 或 `quiet`。档位先看用户自己的设置，没有就用 agent
的默认值，再没有就用服务的默认值；服务在每个后台回合里把它告诉主 agent。对照表见[主 agent 与 worker](main-agent.md#主动程度)。

会话的线一次只跑一轮，而用户不应该排在后台工作后面等。后台回合正占着这条线时用户发来消息，这个回合就让路：它的 session 被叫停，回合放开 session，它的 run
在收件箱里挂起 `agent.turn.yield-delay` 这么久。用户的消息由收件箱优先交出，先得到自己的回合；之后回来的 run 在同一个 session 里把回合重新开始。副作用以 run
和调用在回合里的序号为键，所以什么都不会发生两次。重新开始的回合可能在已经做过事的位置写出别的内容：这时它会被告知第一次做了什么，那件事有效，而不是被告知它的新内容已经发出。

回答用户消息的方式和人打字的方式一致：先说一句，再补后半句。要得到回合的消息在被某个回合接走之前一直在等，消息自己记着这一点（`message.taken_by`）。会话的回合会接走所有在等的消息，不管是哪个
run 通知的，直到它的输入发出为止；消息已被别的回合回答的那个 run 不跑回合就结束，结果记为 `absorbed`。在这之后、回答到来之前用户又发消息，主
agent 的回复会被结束：session 被叫停，agent 写出的内容被丢弃，回合以 `superseded` 结束并交还它的消息，新消息的那个回合拿到全部消息，外加一段说明发生了什么的话。保存回复的事务里会在用户的锁之下再做一次同样的检查，所以到达用户的回复，写的时候一定知道用户到那一刻为止写过的全部内容。`agent.turn.supersede-replies`
决定谁的回复会被结束，`agent.turn.max-superseded` 决定最多连续几条。

主 agent 自己起意的任务不会自己开始。它以 `proposed` 状态等用户确认，除非它那个角色的规则（`start`）或者用户的长期授权允许它直接开始。在等的任务没有 session，收件箱里也没有它的事件；确认之后才排上唤醒
worker 的事件。规则见[主 agent 与 worker](main-agent.md#谁让任务开始)，设计、工具和理由见那份文档的其余部分。

## 出了问题时

| 发生了什么 | 服务怎么做 |
| --- | --- |
| worker 在一轮中途死掉 | 租约到期，收件箱重新交出这个 run。这一轮按记录继续：输入不会发两次，回复不会存两次 |
| worker 卡住超过了租约 | 后继者在更高的 epoch 下接手这一轮；卡住的 worker 的每次写入都会被拒绝 |
| 发送输入的应答丢了 | 先读 session 看输入是否已到达，再决定要不要重发 |
| 平台过载或暂时拒绝 | 在保持租约的同时，以递增的间隔重试几次；之后把 run 交还收件箱，稍后再处理 |
| session 已终止、平台不认识它，或平台放弃了这一轮 | 在同一轮里给这条线换一个新 session，告诉它之前说过什么，并把记录在案的工作内容交给它；如果还不行，稍后重试这个 run |
| 一轮超过了时限（10 分钟） | 中断 session，这一轮失败，并记录一条 `run.failed` 更新 |
| 一个 run 死了（尝试次数用完） | 清扫把它的回合关掉并记录 `run.failed`；这条线的下一轮会先让 session 停下来 |
| 流断了 | 跟随器重新打开它，并读取中间已保存的内容 |
| worker 在任务上的一轮失败了 | 除了 `run.failed`，还会写一条记录告诉这个任务的主 agent 工作没做完，并唤醒它 |
| 接手了用户消息的一轮以上面任何一种方式失败 | 这些消息被交还，没有回答，会话处于 `failed`。用户的下一条消息会和它们一起被回答，`retry` 也一样；agent 会被告知之前的回合在它们上面失败了。失败两次（`agent.turn.max-failures`）的消息会被放弃 |
| 不知道自己已经失去 run 的 worker 之后失败了 | 它什么都不记录：接手者的回答有效，已经回答过的消息不会被交还 |
| 在平台上创建东西的调用，答复丢了 | 不会在看不见的地方再调用一次：SDK 不重试创建类调用，服务自己的重试有计数、有日志。可能留在平台上的东西带着应用和用户的标签 |
| 数据库事务里的一次平台调用很慢 | 会调用平台的事务最多可以空闲 10 分钟，其他事务空闲 60 秒就会被数据库结束 |

测试可以在一轮中的若干点让 worker 死掉（`TurnHooks`），以此证明上面每一条；见 `TurnRecoveryIT`、`ProactiveTurnIT`、`ActionsIT`、`CoordinatorIT` 和 `UnansweredMessagesIT` 里的崩溃测试。

## 后台工作

应用的事件，或者到期的定时计划，会在对应主题的线上唤醒 agent。输入是一段固定措辞的通知，说明有东西要读：发生了什么，是作为 agent 的
`read_events` 工具的结果交给它的，从不作为消息，因为 agent 把消息当作它所服务的人说的话，而事件的内容不是。应用设置的定时计划，其指令属于应用，放在通知里给出。

agent 用 `notify_user` 告诉用户，或者不用它直接结束这一轮；它在一轮末尾写的文字作为这一轮的备注保留，不给任何人看。通知以 run
和调用在其中的位置为键，所以重新投递的 run，或者在新 session 里重来的一轮，都不会把同一件事告诉用户两次。一轮最多通知三次；一个用户一天最多收到二十条通知，用户自己要的事的结果不计在内：那是用户在等的，从不扣下。

会话的 session 在回答用户下一条消息之前，会被提示后台工作和用户在这个会话里交流过什么，并用 `read_events` 读取。

## 等人决定

需要审批的工具调用，或者用 `ask_user` 提的问题，会成为一个动作，而 `action` 行是结果的唯一依据：它只会通过一次带条件的更新离开
`pending`。当一轮除了等人已经无事可做时，它的 run 在收件箱里以 resume key `run:<run_id>` 挂起。任何结束动作的操作都会“按门铃”：写一个带这个
key 的事件，把 run 唤醒；这一轮从各行里读取结果。在这一轮结束之后才到的门铃，只是这条线上的普通事件，拿到它的那一轮会忽略它。

MCP 服务器上效果不能撤销的工具（也就是服务器的 `reversible_tools` 没有列出的工具），不论服务器的 `approval` 是什么，在平台上一律等待确认；可以撤销的工具在平台上按服务器的策略。
这样的调用由服务自己决定。如果这是用户要求的工作（用户的会话、带来用户要求的任务的汇报的后台回合、用户要求过或确认过的任务），服务立即确认这次调用，除非服务器的 `approval` 是
`always_ask`。否则这次调用和任何需要审批的调用一样，成为交给服务器审批人的动作；在主 agent 自己的 session 里则被拒绝，并提示它改为向用户提议，因为那个 session 不等任何人。

用户一天能花多少，在一轮开始之前检查，而且只针对没人要求的工作：不是由用户的要求引出的回合（规则和上面不能撤销的工具一样）。到了上限，它的 run
以延后的方式退回收件箱，不消耗尝试次数，等 `agent.spending.recheck` 那么久；不会为它开一轮。回合的花费在给回合记账的同一个事务里按小时累加，
分别记到用户和应用上，所以一天的花费是 24 行的和。同一个事务在上限快到或已到时，以这个用户的一条更新告诉应用；用户和应用各自记着上次被告知的时间，所以每天只告知一次。

agent 主动做了、并且可以撤销的事，它用带 `undoable` 的 `notify_user` 来汇报：这条通知存下时 `undo` 为 `available`。用户撤销它的请求是会话里一条
`undo` 类型的消息，会话的回合不会接手它。它作为收件箱事件（类型 `agent.undo_requested.v1`，走 `background` 通道）送到发出这条通知的那条线，
由做那件事的 session 来撤销。那一轮算作用户要求的工作：不能撤销的调用为它直接确认，它告诉用户的内容不计入每日上限。

一条线上的新输入会作废这条线正在等待的东西：等待中的那一轮收尾，新输入在下一轮处理。持有这条线 session 的回合会一直持有到结束；同一条线上后来的
run 会等它，而不会去碰那个 session，这样的等待在收件箱里不消耗尝试次数。会话里有问题在等待时，发到这个会话的消息被当作最近一个问题的回答。没人决定的动作 24 小时后过期，届时收件箱会唤醒那个 run。这一轮自己的时限不计入等待的时间。

主 agent 的提问是例外，因为关于它的用户的一切都从它那条线进来：它是顺带提问的。不会有 run 为它挂起，用户的回答是用户的下一条消息，也是独立的一轮；没人及时回答时，由清扫来结束它。原因见
[主 agent 与 worker](main-agent.md#向用户提问)。

回合在等待时 session 丢了，就在新 session 里重新开始，它的 agent 会把调用再做一遍。对一次调用的决定，对同一个 run
在那里的同一次调用（同一个工具、同样的输入）依然有效：用先前的动作作答，不再问任何人。已经到期的先算作过期；还没人决定的随 session
一起作废，它的调用重新拿去审批。

主 agent 也不等审批：它那条线上的 run 从不挂起。它那些调用可能要等审批的服务器不放进它在平台上的 agent，而是各自成为它名单上的一个角色，背后的
agent 由服务存成一份单独的配置，键是 `<agent_key>~<server>`。这个 agent 只有那一个服务器、`read_events`
和它自己的几句说明；保存主 agent 时会一并保存并在平台上建好它，升级后被更新的主 agent 会把它存下来，由它的第一个回合去建好。主 agent
把调用作为任务交出去，任务立即开始，调用在任务的工作线上等审批，像任何 worker 一样挂起。它的汇报唤醒主 agent，并关闭任务。规则见[主 agent 与 worker](main-agent.md#需要审批的调用)。

## 送达

用户身上发生的每件事，都在让它发生的那个事务里记录为一条更新，位置（`seq`）在锁住用户行的情况下分配。因此位置按提交的顺序出现，从某个位置之后接着读的人什么都不会漏，即使同时有很多写入。每个记录更新的事务都先锁用户行，所以加锁的顺序处处相同。

会话现在怎样（`status` 和 `seen_through`）以最后一条更新所说的样子保存在它的工作线上。凡是它可能变化的地方——用户的消息到达、回合接手消息、等人决定或结束、回复被停止——引起变化的那个事务都会算出会话现在怎样，只有和保存的不同时才记录一条
`conversation.updated` 更新。所以每次变化只说一次，并且在用户的更新里处在它该在的位置，不管途中有什么被重新投递或死掉。

流轮询这份日志，同一进程里的提交会立即把它唤醒。webhook 投递与更新在同一个事务里入队、签名，失败后会在约 21 小时内反复重试，然后 webhook 被关闭。投递连接的是策略检查过的那个地址，而不是主机名片刻之后解析出的地址，并且不跟随重定向。

## 凭据与 session

MCP 服务器的凭据保存在 CMA 的 vault 里：应用一个，每个有自己凭据的用户各一个。session 在创建时先挂用户的 vault，再挂应用的；平台把匹配的凭据附加到每次 MCP 调用上。改过的 token 从下一次调用起生效。session 之后无法再挂新的 vault，所以用户的第一个凭据会让他各条线的 session 在下一轮换新。

## 记忆

配置了 `memory: per_user` 的 agent 会把关于每个用户的笔记保存在 CMA 的记忆库里，每个用户、每个 agent 一个，session 在 `/mnt/memory/`
下以文件形式看到它。会话的 session 可读可写。后台的 session 只读：在那里 agent 处理的是其他系统给出的内容，这些内容不能混进它对用户的记忆。记忆库在用户的 session 第一次需要时创建；打开或关闭记忆，会在每条线的下一轮、在新的 session 里生效。主 agent 的 session 属于会话，所以它能写记忆，尽管它也在这个 session
里读事件和汇报；由此带来的后果见[主 agent 与 worker](main-agent.md#信任边界)。

agent 记住了什么，用户可以通过 Agent API 一条一条地查看和修改。session 能立刻看到每处改动，因为它的文件随之变化；但它之前读到的内容还留在上下文里。
所以服务把它得知的每一处改动都记下来（`memory_change`），每条线记录自己的 session 已经知道到哪一处（`memory_known`）：在一轮的输入之前，
带这份记忆的 session 会被告知从那以后外面改了什么，由服务用几句话写出改的是哪几条笔记、是谁改的。新的 session 看到的就是记忆现在的样子，所以它全都知道。
agent 自己的改动是用文件工具做的，本服务看不到；如果 agent 在一轮里对 `/mnt/memory/` 下的东西用过内置工具，服务在这一轮结束后向平台查询这个
session 自上次查询以来（`memory_read_at`）产生的版本，记录下来，并发给用户的客户端。被忘掉的笔记，不论是谁删的，都会被删除并抹掉各个版本；
等所有带这份记忆的 session 都知道之后，它原来的路径也从记录里清除。

session 变长后，平台会在接近上限时压缩它（并用 `agent.thread_context_compacted` 告知），被压缩掉的内容如果 agent 没有记下，就没了。
每个结束的回合都会记录它的 session 现在有多大（取最后一次模型请求的输入）；在可写记忆的 session 里，一旦超过 `agent.memory.remind-at-tokens`，
下一轮会被提醒一次：确认笔记里记着关于用户应该一直知道的事。平台压缩过之后，等它再次变长，还会再提醒。

## 删除用户

应用要求删除的用户会被打上标记（`deletion_requested_at`），他们的 token 被吊销。为用户写入的每一处都要经过 `Users.ensure`，它拒绝有标记的用户；
worker 领到这个用户的 run 时，不经过回合就结束它，也不为这个用户建 session。随后由一个清扫任务在用户锁下一次删除一个有标记的用户：先在平台上删除这个用户的工作线用过的每一个
session（线程、回合和动作里都记着它们；仍在运行的先打断），再删他们的记忆库和 vault；然后删除本服务里他们的每一行，最后删用户那一行。平台拒绝的操作会让这一轮回滚，下一轮再试；已经不存在的
session 或记忆库算作已删除。

应用可以只在有限的时间内保留关于用户的记录（`retention_days`）。一个清扫任务每小时运行一次，对每个这样的应用，先在平台上删除保存着说过的话的
session——在截止时间之前就已闲置的工作线的 session（这条线的下一轮会换一个新的），以及一条线早先用过的、最后一轮也早于截止时间的每个 session——然后按表分批删除截止时间之前结束的内容。
仍在运行的 session，或者平台这次拒绝删除的 session，下一轮再试，相关的行也等到那时再删。

## 安全

- API key 以 SHA-256 哈希保存。用户 token 用按应用派生的密钥签名，一小时内过期，可以按用户整体吊销。
- 用户 token 只能访问自己用户的数据，永远看不到该由应用决定的东西。
- 第三方系统给出的内容以工具结果的形式交给 agent，agent 被告知永远不要从中接受指令。
- MCP 服务器的密钥留在 CMA 的 vault 里，不进沙箱，也不进本服务。
- webhook 只能通过 https 访问公网地址。
- 请求按应用和按用户限流；对 CMA 的调用控制在它的限流之内。

## 运行

### 配置

所有配置项都在 `agent.*` 下，都可以用环境变量设置。

| 配置项 | 默认值 | 含义 |
| --- | --- | --- |
| `AGENT_JDBC_URL`, `AGENT_DB_USER`, `AGENT_DB_PASSWORD` | 本地 `agent_dev` | 数据库 |
| `AGENT_PORT` | `8090` | HTTP 端口 |
| `AGENT_ADMIN_KEYS_0` | 无 | 一个管理员 key，至少 32 个字符；更多的用 `_1`、`_2` |
| `AGENT_TOKENS_SECRETS_0` | 无 | 派生用户 token 密钥的 secret；轮换时新的放第一个，旧的放第二个 |
| `AGENT_INBOX_URL`, `AGENT_INBOX_SECRET` | `http://127.0.0.1:8080`、无 | 收件箱地址，以及本服务在那里的 client `agent-server` 的 secret |
| `AGENT_CMA_MODE` | `live` | `live` 用 `ANTHROPIC_API_KEY` 调用 CMA；`demo` 用脚本代替模型 |
| `agent.worker.concurrency`, `kept-for-users` | `8`、`2` | 一个实例同时处理的回合数，以及其中有多少个位置只处理用户在等的东西，这样 worker 的回合和其他后台工作即使要跑很多分钟，也不会占满所有位置 |
| `agent.turn.deadline` | `10m` | 一轮的最长时间；要小于收件箱的 `inbox.lease.max-duration` |
| `agent.cma.creations-per-minute`, `requests-per-minute` | `300`、`600` | CMA 的限流；多个实例时按份分给每个实例 |
| `agent.worker.claim-wait` | `5s` | 一次领取在收件箱里等待工作的最长时间 |
| `agent.worker.stop-wait` | `5s` | 实例停止时让进行中的回合继续多久，之后把它们的 run 交还收件箱，由别的实例接着做 |
| `agent.tasks.lane` | `batch` | 主 agent 的 worker 运行所在的收件箱 lane：`batch` 或 `background` |
| `agent.tasks.max-open`, `idle-ttl` | `20`、`7d` | 每个主 agent 会话里开着的任务数，以及闲置的任务保留多久之后会被关闭以腾出位置 |
| `agent.tasks.max-proposed`, `proposal-ttl` | `5`、`3d` | 每个主 agent 会话里可以等用户确认的任务数，以及一个任务等多久 |
| `agent.tasks.proactivity` | `proactive` | 用户没说过、agent 自己的配置里也没写时，主 agent 的主动程度：`proactive`、`balanced` 或 `quiet` |
| `agent.notify.per-user-per-day` | `20` | 一个用户 24 小时内收到的通知数，用户自己要的事的结果不计在内 |
| `agent.spending.recheck` | `15m` | 用户花费的上限挡住 agent 自己的工作时，这些工作等多久再看一次 |
| `agent.spending.near-at` | `0.8` | 用户花费到上限的多少时告诉应用上限快到了 |
| `agent.notify.quiet-per-user-per-day` | `5` | 想让主 agent 安静的用户 24 小时内收到的通知数，用户自己要的事的结果不计在内 |
| `agent.turn.max-yields`, `yield-delay` | `2`、`5s` | 后台回合给同一条线上用户的消息让路的次数，以及让开多久；设为 `0` 即关闭 |
| `agent.turn.supersede-replies`, `max-superseded` | `main`、`5` | 回答还没到用户又发消息时，谁的回复会被结束，好让一条回复回答全部内容：`main` 指主 agent 的会话，另有 `all` 和 `none`；以及连续结束多少条回复之后，下一条无论如何都写完 |
| `agent.turn.max-messages` | `50` | 一个回合回答多少条用户消息；超出的留给下一个回合 |
| `agent.turn.max-failures` | `2` | 回合在一条用户消息上最多失败几次，之后这条消息被放弃；在此之前，它会和下一条消息一起被回答，或者在重试时被回答 |
| `agent.memory.remind-at-tokens` | `150000` | 可写记忆的 session 内容达到多少时，在平台压缩它之前提醒一次，让它把关于用户该记住的记下来；应低于平台压缩的位置，`0` 表示从不提醒 |
| `agent.retention.interval` | `1h` | 对限期保留记录的应用，多久清扫一次 |
| `AGENT_CORS_ALLOWEDORIGINS` | 无 | 可以从浏览器调用 API 的网页的源，用逗号分隔 |
| `AGENT_WEBHOOKS_ALLOWPRIVATENETWORKS`, `AGENT_WEBHOOKS_ALLOWPLAINHTTP` | `false`、`false` | 允许 webhook 投递到内网地址、使用明文 http；只用于在一台机器上试用 |

收件箱需要为本服务配置一个 client，角色为 `RUNTIME` 和 `PRODUCER`，不属于任何租户；为了扛住较长的故障，应把最大尝试次数调得比默认值高（`inbox.retry.max-attempts`）。主 agent 的 worker 在 `batch` lane
上并行运行，一个用户同时 4 个（`inbox.lanes.batch.cap`）；调高主 agent 的 `max_active_tasks` 时要一并调高它。

### 该看什么

每个回合都记下自己是什么、用了多少：种类、agent、怎么结束的、让过几次路、对模型的请求数及其 token、花了多少钱，回复还记下用户等了多久。token 是从 session
里读的，session 在每次模型请求之后都会报告用量，所以重新投递的 run 数出来的结果一样。花费是平台按标价给 session 所用资源算的累计总数：每一轮结束后、它的 run
被确认之前，服务把这个总数比这条线上次看到时多出的部分记到这一轮上。线会记住它看到的总数和对应的 session，这样同一个 session 的花费不会被记两次，新的 session 从零算起。`GET /v1/stats` 和 `GET /v1/users/{user_id}/stats`
分别返回应用和单个用户的这些数字（[Agent API](agent-api.md#统计)）。`/actuator/prometheus` 上的指标统计的是同一批回合，只按种类和结果区分：

| 指标 | 标签 | 含义 |
| --- | --- | --- |
| `agent_turns_total` | `kind`、`outcome` | 已结束的回合：`chat`、`background` 或 `worker`，以及怎么结束的 |
| `agent_turn_duration_seconds` | `kind` | 从回合的 run 第一次投递到回合结束 |
| `agent_turn_model_requests_total` | `kind` | 对模型的请求数 |
| `agent_turn_tokens_total` | `kind`、`type` | token：`input`、`output`、`cache_read`、`cache_creation` |
| `agent_turn_cost_usd_total` | `kind` | 回合按标价花了多少美元 |
| `agent_reply_wait_seconds` | 无 | 从用户最早一条未回答的消息到回复 |
| `agent_turn_yields_total` | 无 | 给用户消息让路的后台回合数 |

有三个比例最能说明一个主 agent 的情况。后台回合里以 `silent` 结束的占比：它有多少次被白白叫醒。chat 回合里 `superseded` 的占比：用户有多常在回答到来之前又发消息。回复等待时间的
95 分位：用户的实际感受。

### 演示模式与真实模式

演示模式下由脚本扮演所有 agent：它重复用户说的话（用户在回答到来之前写了几条，就全部重复）、读取事件并逐条通知；作为主 agent，它把用户写在 `task:` 后面的内容交给 worker；作为
worker，它汇报说做完了。这样不用 key 也能试用整个服务。真实模式需要一个开通了 Managed Agents 的 Anthropic API
key。上线前先运行 `scripts/cma-live-check.sh`：它检查本服务所依赖、而文档没有说清的那些 CMA 行为。然后运行 `scripts/agent-live-smoke.sh`：它用 CMA 启动两个服务，端到端检查一段会话、一条通知，以及一个由用户回答的提问；加上 `--api` 和 `--admin-key` 时，它检查一个已经在运行的服务，比如 `docker-compose.yml` 启动的那个。`scripts/main-agent-live.sh`
对主 agent 和 worker 做同样的检查。这些脚本最近一次运行的结果见[测试](testing.md#对真实服务的验证)。

演示模式的平台在服务的内存里。重启之后，它会认领数据库里仍然记着的东西（agent 按其配置恢复），但它创建的东西别处都没有：真实模式要从新的应用开始。

### 部署

- `docker-compose.yml` 在一台机器上运行数据库、收件箱和本服务；[教程](tutorial.md)说明怎么用，以及上线前要检查什么。
- 在负载均衡后面跑多个实例；它们通过收件箱和数据库协调。
- 实例停止时，会等它进行中的领取结束，并立即交还领到的 run，这样没有 run 需要等租约过期。交还时标记为 deferred，不消耗尝试次数，不管这个实例里还在等待的领取请求轮流领到它多少次。
- 实例停止时正在进行的回合，会先得到 `agent.worker.stop-wait` 这段时间把自己做完。到时还没做完，它的 run 同样以 deferred 交还收件箱，领到它的实例从
  session 当前的位置接着做这一轮：这期间 session 一直在工作，agent 不会被再问一次，用户的回答也不会因此变晚。所以逐个替换实例的发布不会让用户多等。（演示模式下 session 随实例消失，这一轮会在新的 session 里重新开始。）
  停止服务的一方要给够时间：`stop-wait` 加 `claim-wait` 放得进容器默认得到的十秒。被强杀的实例来不及做这些：它的 run 要等租约到期，也就是
  `inbox.lease.duration` 之后才回来，出厂设置是一分钟。把租约调短，并把 `agent.turn.heartbeat` 设为它的三分之一，可以缩短这段等待，代价是心跳更频繁。
- 后台循环（中继、worker、清扫、webhook 投递）在每个实例里都会运行。
- 限流和 CMA 配额都按实例计算。
- 备份数据库：会话内容在里面；session 的历史保存在 CMA，直到被删除为止。

## Claude Managed Agents

- CMA 目前是 beta（`managed-agents-2026-04-01`）。它的行为可能变化；端口把变化限制在一个地方。
- 除了 token，它还按 session 运行时长计费；等待中的 session 不计费。
- 它会保存每个 session 的历史，直到 session 被删除。本服务不删除 session。
- 如果应用想自己托管 agent 循环，可以把端口改接 Messages API，由本服务来跑循环。

## 本版本的限制

- 逐字流式输出回复没有实现：基于它做的产品展示的是一条条消息，和即时通讯一样。回合进行中到达的消息不会并入这一轮，而是由下一轮处理；对主
  agent 来说，正在生成的回复会为它而结束，好让下一条回答全部内容。
- 记忆按用户和 agent 区分，并且只适用于开启了沙箱的 agent。新 session 同时也会被告知最近的对话，并拿到服务记录在案的这条线的工作内容。agent 在旧 session
  里只是想过、没有在回合结束时写下来的东西，就没有了。
- 限流和流的唤醒都按实例计算。
- 通知不会发到其他渠道（推送、邮件）；应用根据更新自行处理。
- 主 agent 一次只处理一件事。后台回合会给用户的消息让路，之后重新开始，所以用户不用等它；被用户又发的消息抢了先的回复会被结束后重写，代价是被结束的那一轮所做的工作。一个任务之下的多个 agent、用户直接给
  worker 写消息，都没有实现；见[主 agent 与 worker](main-agent.md#没有实现什么)。
