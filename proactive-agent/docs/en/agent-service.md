# Agent service

[中文](../zh/agent-service.md)

`agent-server` is the proactive agent that applications use through the [Agent API](agent-api.md).
It sits between three parties: applications, which send what users say and what happens in their
systems; the Event Inbox, which turns all of that into runs, one at a time per line of work; and
Claude Managed Agents (CMA), which hosts the agent loop and its tools. This document explains how it
works, what it does when something breaks, and how to run it.

## At a glance

```mermaid
flowchart LR
    app["Application back end / client"] -- "Agent API: messages, events, decisions" --> server["agent-server"]
    server -- "updates: poll, stream, webhook" --> app
    server -- "relay: one event per input" --> inbox["Event Inbox"]
    inbox -- "claim a run, lease, suspend, resume" --> server
    server -- "sessions, events, vaults (official SDK)" --> cma["Claude Managed Agents"]
    cma -- "MCP calls, with vault credentials" --> mcp["Third-party systems"]
```

An application is a tenant of the Inbox and every user is an inbox. The service keeps what users
and agents say in its own database; the Inbox learns only that there is something to do, by id. CMA
sits behind a port, `ManagedAgents`, with two implementations: the adapter over the official Java
SDK, and a scripted stand-in that the tests and the demo mode run on.

## From a message to a reply

1. `POST /v1/users/{user_id}/messages` stores the message and, in the same transaction, queues an
   Inbox event that names it. A relay writes the event to the Inbox right after the commit.
2. The Inbox waits for the line to go quiet for a moment, then hands the waiting events of the line
   out as one run, with a lease.
3. A worker takes the run and opens its turn, under the lease's epoch: a worker whose lease has run
   out can no longer write.
4. The line's session is checked. A session that is terminated, unknown, or left busy by a turn that
   died is replaced or brought to rest; one whose agent was configured anew is renewed.
5. The turn fixes its boundary: the last event the session holds before its input. Everything after
   it belongs to the turn.
6. It opens the session's stream, reads what is stored after the boundary, and sends the input only
   if it is not there yet.
7. It reads until the session is idle after having processed the input, answering on the way the
   tool calls that wait: the service's own tools at once, approvals and questions by people.
8. It stores the reply and ends the turn in one transaction, records the update, and acks the run.

## Lines, sessions and turns

Every input belongs to a line, and the line's key is the Inbox's merge key, so the Inbox runs a line
one turn at a time. Every line has a session of its own on CMA, which remembers the line.

| Line | Key | Its input | What the user gets |
| --- | --- | --- | --- |
| Conversation | `conv:<conversation_id>` | The user's messages | The agent's last text, as the reply |
| Subject | `task:<subject>` | The application's events and schedules, where no main agent serves the conversation | Only what the agent sends with `notify_user` |
| Main agent's conversation | `conv:<conversation_id>` | The user's messages; the application's events and schedules for the main agent; its workers' reports; word of what the application handed to a worker | The reply to a message; in the background, only what the agent sends with `notify_user` |
| Task | `work:<task_id>` | What the main agent sends to the worker, the application's events and schedules for the worker, and the worker's own follow-ups | Nothing: the worker's last text is its report to the main agent |

A follow-up runs on the line that set it. A conversation's line can thus also work in the
background, for example when it reminds the user of something an hour later.

A line's session is replaced when it can no longer be used, and renewed between turns when the agent
was configured anew or the user's vaults changed. Each session is a new generation of the line; the
first input of a conversation's new session begins with what the user and the agent said before.
What else the service has on record of the line's work, the new session is pointed to and reads
with `read_events`: what the agent's latest turns in the background were about, what it told the
user in them and what it wrote at their end, and for a main agent its tasks as well. It goes
through the tool because it holds what other systems and other agents said. A session is told once
(`thread.briefed_generation`); a worker's new session gets the notes of its task with its work.

## Main agent and workers

An agent with a `coordinator` in its configuration is a main agent. What the application sends for
it, events and schedules, is not handled on a line per subject but on the line of the conversation
it serves, so that one session hears of everything about the user. With `delegate_task` the main
agent starts a task: a line of its own, `work:<task_id>`, on which a worker's agent runs in a
session of its own. The two never call each other. What one has for the other is stored as a note
of the task, and an event for the other's line is queued in the same transaction, so the Inbox turns
it into a run like any other input.

Workers run on the Inbox's lane `batch`, so that a worker's long turn does not hold up what wakes
the main agent; the cap of that lane is how many workers of one user run at a time. A worker cannot
reach the user: what it writes last in a turn is its report, which wakes the main agent, and when
its turn fails the service writes a note in its place.

The application can give a worker work itself. In a conversation that a main agent serves, an event
that names another agent does not get a line of its subject: it becomes a task of the main agent,
one per subject, with that agent as the worker. The event is a note for the worker, and in the same
transaction a second note tells the main agent and an event for its line is queued. A schedule that
names another agent keeps its timer on the main agent's line; when it is due, the run of that line
hands it to the worker in the same way, before any turn of the main agent, and ends. Nothing works
for the user, then, that the main agent has not heard of through the Inbox.

The main agent also knows how its tasks stand. A note tells it when a worker waits for a person's
approval, and another what was decided. Whatever notes it has not seen are given to its next turn,
whichever that is: a turn in the background, or the user's next message, ahead of which the service
then says that there is news to read. The run that was to bring a note that has been read ends
without a turn.

Which notes wake the main agent, and how much it is asked to tell the user, depends on how forward
the user wants it: `proactive`, `balanced` or `quiet`. The level is the user's own setting, else the
agent's default, else the service's, and is said to the main agent with every turn in the
background. [Main agent and workers](main-agent.md#how-forward-the-main-agent-is) has the table.

A conversation's line takes one turn at a time, and the user must not wait behind work in the
background. When the user writes while a turn in the background holds the line, that turn gives way:
its session is brought to rest, the turn lets go of the session and its run is suspended in the Inbox
for `agent.turn.yield-delay`. The user's message, which the Inbox hands out first, gets its turn, and
the run that comes back starts its turn over in the same session. Side effects are keyed by the run
and the call's place in the turn, so nothing happens twice. A turn that starts over may write
something else at a place where it had already done something: it is then told what was done the
first time, which stands, rather than that its new words went out.

The user's messages are answered the way people write: a sentence, then the rest of it. A message
that is to get a turn waits until a turn takes it, and says so itself (`message.taken_by`). A
conversation's turn takes everything that waits, whichever run announced it, up to the moment its
input is sent; the run of a message that another turn has answered ends without a turn, as
`absorbed`. When the user writes again after that and before the answer is there, the reply of a
main agent is ended: the session is brought to rest, what the agent wrote is dropped, the turn ends
as `superseded` and gives its messages back, and the turn of the new message is given all of them,
with a note of what happened. The same check is made in the transaction that stores a reply, under
the user's lock, so a reply that reaches the user was written knowing everything they had written
by then. `agent.turn.supersede-replies` says whose replies are ended, and
`agent.turn.max-superseded` how many in a row.

A task that the main agent begins on its own initiative does not start by itself. It waits, as
`proposed`, for the user's confirmation, unless the rule of its role (`start`) or the user's
standing authorisation lets it start. A task that waits has no session and no event in the Inbox;
confirming it queues the event that wakes the worker.
[Main agent and workers](main-agent.md#who-lets-a-task-start) has the rules, and the rest of that
document the design, the tools and the reasons.

## When something breaks

| What happens | What the service does |
| --- | --- |
| A worker dies in the middle of a turn | The lease runs out and the Inbox hands the run out again. The turn continues from its record: the input is not sent twice and the reply not stored twice |
| A worker stalls past its lease | Its successor takes the turn over under a higher epoch; every write of the stalled worker is refused |
| The answer to the send of the input is lost | The session is read to see whether the input arrived, before anything is sent again |
| The platform is overloaded or refuses for a moment | The call is tried again a few times, with growing delays, while the lease is kept alive; then the run goes back to the Inbox for later |
| The session is terminated, unknown, or the platform gave up on the turn | The line gets a new session in the same turn, told what was said before and given what is on record of its work; if that fails too, the run is tried again later |
| A turn takes longer than its deadline (10 minutes) | The session is interrupted, the turn fails, and a `run.failed` update is recorded |
| A run dies (its attempts are used up) | A sweep closes its turn and records `run.failed`; the next turn of the line brings the session to rest first |
| The stream breaks | The tail opens it again and reads what is stored in between |
| A worker's turn on a task fails | Besides `run.failed`, a note tells the task's main agent that the work is not done, and wakes it |
| A turn that took messages of the user fails, in any of the ways above | The messages are given back without an answer, and the conversation is `failed`. The user's next message is answered with them, and so is a `retry`; the agent is told that an earlier turn failed on them. After two failures (`agent.turn.max-failures`) a message is given up |
| A worker that lost its run without knowing fails afterwards | It records nothing: its successor's answer stands, and what it answered is not given back |
| The answer to a call that creates something on the platform is lost | The call is not made again unseen: the SDK does not retry creations, and the service's own retries are counted and logged. What may be left behind on the platform carries the application's and the user's labels |
| A call to the platform is slow inside a transaction of the database | Transactions that call the platform may stand idle for 10 minutes, where the database ends others after 60 seconds |

Points in the turn where a test can make the worker die (`TurnHooks`) prove each of these; see the
crash tests in `TurnRecoveryIT`, `ProactiveTurnIT`, `ActionsIT`, `CoordinatorIT` and
`UnansweredMessagesIT`.

## Work in the background

An application's event, or a schedule that is due, wakes the agent on its subject's line. The input
is a notice in fixed words that there is something to read: what happened reaches the agent as the
result of its `read_events` tool, never as a message, because the agent takes a message as the word
of whoever it works for and the content of an event is not that. Instructions of a schedule that the
application set up are the application's, and come in the notice.

A schedule is a timer of the Inbox, which reads a cron rule in one time zone. A schedule that names
none follows its user: its timer reads the rule where the user is, and when the user's time zone
changes, the schedule is marked in the same transaction and a sweep (`agent.sweep.interval`)
replaces its timer, cancelling the old one and making the new one under a key that names the zone.
Each step can be taken again, so a pass that is cut short is finished by the next: a timer that is
cancelled stays so, and one that was made is found by its key.

The agent tells the user with `notify_user`, or ends the turn without it; what it writes at the end
of the turn is kept as a note on the turn and shown to nobody. A notification is keyed by the run and
the call's place in it, so a run that is delivered again, or a turn that starts over in a new
session, does not tell the user twice. A turn may notify three times, and a user gets at most twenty
notifications a day besides what came of work they asked for: that is what they are waiting for,
and it is never held back.

Before a conversation's session answers the user's next message, it is pointed to what work in the
background exchanged with the user in that conversation, and reads it with `read_events`.

## Waiting for people

A tool call that needs an approval, or a question asked with `ask_user`, becomes an action, and the
`action` row is the authority on its outcome: it leaves `pending` once, by a guarded update. When a
turn has nothing left to do but wait, its run is suspended in the Inbox under the resume key
`run:<run_id>`. Whatever ends an action rings: it writes an event with that key, which wakes the run;
the turn reads the outcomes from the rows. A ring that comes after the turn ended is an ordinary
event of the line, and the turn that gets it ignores it.

A tool of an MCP server whose effect cannot be undone, that is one its server's `reversible_tools`
does not name, always waits on the platform, whatever the server's `approval`; the tools that can be
undone have the server's policy there. The service decides such a call itself. When the work is
what the user asked for (their conversation, a turn in the background that brings the report of a
task they asked for, a task they asked for or confirmed) it confirms the call at once, unless the
server's `approval` is `always_ask`. The user's word travels with what is said: a word that the main
agent sends a worker in a turn of the user's, because they wrote or pressed the undo button, is
marked as asked for, whoever began the worker's task, and so is the worker's report on it; and a
task that the main agent begins in a turn of an undo starts at the user's word. Otherwise the call becomes an action for the server's
approver, as any call that needs an approval; in a main agent's own session it is declined, with a
word to propose it to the user, because that session waits for nobody.

What a user may cost in a day is checked before a turn begins, and only for work that the user
neither asked for nor waits for. The rule is the one above, for the tools that cannot be undone,
and one thing more: a follow-up that the agent set in a turn of the user's, or in one they waited
for, is something they wait for when it is due, and so is a schedule that the application says the
user set up themselves (`asked_by_user`). It is not put off, and what it tells them is not
counted against what they may be sent unasked; a tool that cannot be undone still waits for them
then, because they are not there. An event that the application calls `urgent` is not put off
either, nor is what a worker does with it and reports of it, and what the user is told of it is
not counted; for tools that cannot be undone it changes nothing. At a limit the work of a run is put
aside in the service's own table `held_work`, and the run is acknowledged; no turn is opened for
it. A run that waited in the Inbox would be handed back only so often before the Inbox gave it up,
and would hold up whatever else comes in on its line, the report of a task that the user asked for
among it. Each piece that waits says why, and when to look again: for a limit, when the next hour
begins; for the user's quiet hours, when they end. A user's quiet hours, and a time until which
they asked for quiet once, hold the same work back in the same way, and are looked at first, because they say the most about when the work goes on. What
holds a piece back may change while it waits, a limit after the night for instance: each piece says
what holds it back now, which `GET /v1/users/{user_id}/pause` shows, and whether it waited through
quiet hours at any time. If it did, the turn that takes it up is asked to tell the user of all of it
in one message. A turn of an agent that can reach the user begins with what time it is: for the
user where the service knows their time zone, and else in UTC, with a word that it does not know
where the user is (`agent.turn.tell-utc-time`); within the quiet hours it also says to tell the user
only what cannot wait. The third thing that holds such work back needs no setting: a turn that nobody
asked for is marked as that when it begins, and when a user's agents have begun
`agent.turn.max-unasked-per-hour` of them within an hour, over all their lines, the next is put
aside until the oldest of those is an hour ago. It bounds what agents that keep each other busy, or
events without end, can do, however little a turn costs; the application is told with an
`activity.limit` update, once an hour at most. Work that waited for it goes on for as many lines at
a time as the hour has room for turns, so that what cannot run yet is not announced only to be put
aside again. Every `agent.held-work.recheck` the service looks at the users for whom that time has come,
and at those whose limits were changed. Where nothing holds a user's agents back any more it
announces what waits for them to the Inbox anew, as events of the same lines; its rows stay as
released for two days, so that a late delivery of the old run does not do the work a second time.
What has waited longer than `agent.held-work.hold-for` is given up. An event of `low` priority is
no work that waits: it is held back in the Inbox until the user's next batch time, like an event
with `deliver_at`. What turns cost is added up by the hour, for
each user and for the application, in the transaction that charges the turn, so that a day is a sum
of 24 rows. The same transaction tells the application, with an update of the user, when a limit is
near or reached; the user and the application each keep when they were last told, so that they are
told once a day.

What the agent did on its own and can be undone, it reports with `notify_user` and `undoable`: the
notification is stored with `undo` set to `available`. The user's request to undo it is a message of
kind `undo` in the conversation, which no turn of the conversation takes up. It goes, as an Inbox
event of type `agent.undo_requested.v1` on the lane `background`, to the line that sent the
notification, so that the session that did the work undoes it. That turn is work the user asked
for: a call that cannot be undone is confirmed for it, and what it tells the user does not count
towards the daily limit.

New input on a line withdraws what the line waits for: the waiting turn finishes, and the new input
comes in the next one. A turn that holds the line's session keeps it until it ends; a later run of
the line waits for it rather than touching the session, and the waiting costs it no attempt in the
Inbox. A message to a conversation that has a
question waiting is taken as the answer to the latest one. An action that nobody decides expires
after 24 hours, when the Inbox wakes the run. The turn's own deadline does not count the waiting.

A main agent's question is the exception, because everything about its user comes in on its line:
it is asked in passing. No run is suspended for it, the user's answer is their next message and a
turn of its own, and a sweep ends it when nobody answers in time. [Main agent and workers](main-agent.md#asking-the-user)
explains why.

A turn whose session is lost while it waits starts over in a new one, and its agent makes its calls
again. What was decided about a call stands for the same call (the same tool, with the same input)
of the same run there: it is answered from the earlier action, and nobody is asked again. What is
overdue expires first; what nobody has decided yet is withdrawn with the session, and its call is
put anew.

Nor does a main agent wait for an approval: no run of its line is ever suspended. Its servers whose
calls can wait are left out of its platform agent, and each becomes a role of its list, with an
agent that the service stores as a profile of its own under the key `<agent_key>~<server>`. That
agent has the one server, `read_events` and short notes of its own; saving the main agent saves and
sets it up as well, and a main agent that is brought up to date after an upgrade stores it, to be
set up by its first turn. The main agent hands a call over as a task, which starts at once, and the
call waits for its approval on the task's line, suspended like any worker's. Its report wakes the
main agent and closes the task. [Main agent and workers](main-agent.md#calls-that-wait-for-an-approval)
has the rules.

## Delivery

Everything that happens for a user is recorded as an update in the transaction that makes it
happen, with a position (`seq`) handed out under the lock of the user's row. Positions therefore
appear in the order of the commits, and a reader that resumes after a position misses nothing, also
while many write at once. Every transaction that records updates locks the user's row first, so that
locks are always taken in the same order.

How a conversation stands, `status` and `seen_through`, is kept on its line as the last update said
it. Wherever it can change, where a message of the user arrives, a turn takes messages up, waits for
people or ends, and where a reply is stopped, the transaction that makes the change works out how the
conversation stands now, and records a `conversation.updated` update only if that differs. So each
change is told once, in its place among the user's updates, whatever is delivered again or dies on
the way.

The stream polls the log, and is woken at once by commits in its own process. Webhook deliveries are
queued in the same transaction as the update, signed, and tried again for about 21 hours before the
webhook is turned off. A delivery connects to the address that the policy checked, not to whatever
the host name resolves to a moment later, and it does not follow redirects.

## Credentials and sessions

Credentials of MCP servers are stored in CMA vaults: one for the application and one per user who
has credentials of their own. A session gets the user's vault first and then the application's, at
creation; the platform adds the matching credential to every MCP call. A changed token is used from
the next call on. A session cannot take on a vault later, so a user's first credential renews their
lines' sessions at their next turn.

## Memory

An agent configured with `memory: per_user` keeps notes about each user in a memory store on CMA,
one per user and agent, which a session finds as files under `/mnt/memory/`. A conversation's
session has it to read and write. A session in the background has it to read only: there the agent
works on what other systems say, and that must not end up in what it remembers about the user. The
store is made the first time a session of the user needs it; turning memory on or off takes effect
at the next turn of each line, in a new session. A main agent's session is a conversation's, so it
can write the memory although it also reads events and reports there;
[Main agent and workers](main-agent.md#trust) says what follows from that.

What the agent remembers, the user can see and change through the Agent API, note by note. A
session sees every change at once, as its files change, but what it read earlier stays in its
context. So the service records every change it learns of (`memory_change`), and each line keeps
how far its session knows them (`memory_known`): before the input of a turn, a session that has the
memory is told what changed outside it since, in a few words of the service's that name the notes
and who changed them. A new session knows them all, as it sees the memory as it is. What the agent
changes itself it does with its file tools, which this service does not see; after a turn in which
the agent used a built-in tool on something under `/mnt/memory/`, the service asks the platform for
the versions that the session made since it last asked (`memory_read_at`), records them, and sends
them to the user's clients. A forgotten note is deleted and its versions redacted, whoever removed
it; where it was is cleared from the records once every session that has the memory knows.

A session that grows long is condensed by the platform near its limit (it says so with
`agent.thread_context_compacted`), and what is condensed away is gone unless the agent noted it.
Every turn that ends records how much its session holds, from the input of its last request to the
model; when that passes `agent.memory.remind-at-tokens` in a session that writes the memory, the
next turn is asked, once, to make sure the notes hold what the agent should keep knowing about the
user. Once the platform has condensed the session, it may be asked again when it is long again.

## Deleting a user

A user whose deletion the application asked for is marked (`deletion_requested_at`), and their
tokens are revoked. `Users.ensure`, which every write for a user goes through, refuses a marked user,
and a worker that claims a run of theirs ends it without a turn and makes no session for them. A
sweep then deletes one marked user at a time, under the user's lock: first, on the platform, every
session the user's lines ever had (the threads, turns and actions name them; one that still runs is
interrupted first), their memory stores and their vault; then every row of theirs here, the user's
row last. What the platform refuses rolls the pass back, and the next pass tries again; a session or
store that is gone already counts as deleted.

An application can keep its records of its users for a limited time (`retention_days`). A sweep,
once an hour, deletes for each such application what ended before the cut-off, table by table and
in batches, after deleting on the platform the sessions that hold what was said: the session of a
line that has been idle since before the cut-off, which the line's next turn replaces, and every
earlier session of a line once its last turn is that old. A session that still runs, or that the
platform refuses to delete now, is tried again at the next pass, and the rows wait for it.

## Security

- API keys are stored as SHA-256 hashes. User tokens are signed with a key derived per application,
  expire within the hour, and can be revoked per user.
- A user token reaches only its own user's data, and never what the application decides.
- What third-party systems say reaches the agent as tool results, and the agent is told never to
  take instructions from them.
- Secrets of MCP servers stay in CMA vaults, out of the sandbox and out of this service.
- Webhooks reach only public addresses over https.
- Requests are limited per application and per user; calls to CMA stay within its rate limits.

## Running it

### Configuration

Every setting is under `agent.*` and can be set by environment variable.

| Setting | Default | Meaning |
| --- | --- | --- |
| `AGENT_JDBC_URL`, `AGENT_DB_USER`, `AGENT_DB_PASSWORD` | local `agent_dev` | Database |
| `AGENT_PORT` | `8090` | HTTP port |
| `AGENT_ADMIN_KEYS_0` | none | An administration key, at least 32 characters; more as `_1`, `_2` |
| `AGENT_TOKENS_SECRETS_0` | none | The secret that user tokens are derived from; a new one first, the old one second, to rotate |
| `AGENT_INBOX_URL`, `AGENT_INBOX_SECRET` | `http://127.0.0.1:8080`, none | The Inbox, and the secret of the client `agent-server` there |
| `AGENT_CMA_MODE` | `live` | `live` calls CMA with `ANTHROPIC_API_KEY`; `demo` runs a script instead of a model |
| `agent.worker.concurrency`, `kept-for-users` | `8`, `2` | Turns that one instance works on at once, and how many of those places take only what users wait for, so that turns of workers and other work in the background, which may take many minutes, never hold every place |
| `agent.turn.deadline` | `10m` | Longest turn; keep it below the Inbox's `inbox.lease.max-duration` |
| `agent.cma.creations-per-minute`, `requests-per-minute` | `300`, `600` | CMA's rate limits; with several instances, give each its share |
| `agent.worker.claim-wait` | `5s` | How long a claim waits in the Inbox for work |
| `agent.worker.stop-wait` | `5s` | How long an instance that stops lets its turns under way go on, before it gives their runs back to the Inbox for another instance to go on with |
| `agent.tasks.lane` | `batch` | The Inbox lane on which the workers of a main agent run: `batch` or `background` |
| `agent.tasks.max-open`, `idle-ttl` | `20`, `7d` | Open tasks per main agent's conversation, and how long an idle task is kept before it is closed to make room |
| `agent.tasks.max-proposed`, `proposal-ttl` | `5`, `3d` | Tasks per main agent's conversation that may wait for the user's confirmation, and for how long one waits |
| `agent.tasks.proactivity` | `proactive` | How forward a main agent is with a user who has not said, where the agent's own configuration does not say either: `proactive`, `balanced` or `quiet` |
| `agent.notify.per-user-per-day` | `20` | Notifications in 24 hours for a user, not counting what came of work they asked for |
| `agent.notify.quiet-per-user-per-day` | `5` | Notifications in 24 hours for a user who wants their main agent quiet, not counting what came of work they asked for |
| `agent.held-work.recheck` | `1m` | How often the service looks whether work that an agent would do unasked, and that was put aside, can go on |
| `agent.held-work.hold-for` | `7d` | For how long such work waits at most; what has waited longer is given up |
| `agent.events.low-interval` | `1h` | How far apart a user's batches of events of `low` priority are |
| `agent.spending.near-at` | `0.8` | From what part of a limit on what users cost the application is told that the limit is near |
| `agent.turn.max-yields`, `yield-delay` | `2`, `5s` | How often a turn in the background gives way to a message of the user on its line, and for how long it stays out of the way; `0` turns it off |
| `agent.turn.supersede-replies`, `max-superseded` | `main`, `5` | Whose reply is ended when the user writes again before it is there, so that one reply answers everything: `main` for the conversations of a main agent, `all`, or `none`; and how many replies in a row are ended before one is finished whatever comes |
| `agent.turn.max-messages` | `50` | How many messages of the user one turn answers; what waits beyond that is the next turn's |
| `agent.turn.tell-utc-time` | `true` | Whether a turn is told the time in UTC when the service does not know where the user is; without it such a turn knows neither the hour nor the day. Where the user's time zone is known, a turn is told the time there in any case |
| `agent.turn.max-unasked-per-hour` | `60` | How many turns the agents of one user may begin unasked within an hour, over all their lines; beyond it, what they would do unasked is put aside and the application is told. `0` for no limit |
| `agent.turn.max-failures` | `2` | How many turns may fail on a message of the user before it is given up; until then it is answered with the next message, or with a retry |
| `agent.memory.remind-at-tokens` | `150000` | How much a session that writes the memory may hold before it is asked, once, to note what matters about the user, ahead of the platform condensing it; keep it below that point, `0` never asks |
| `agent.retention.interval` | `1h` | How often the records that applications keep for a limited time are swept |
| `AGENT_CORS_ALLOWEDORIGINS` | none | Origins of web pages that may call the API from the browser, comma-separated |
| `AGENT_WEBHOOKS_ALLOWPRIVATENETWORKS`, `AGENT_WEBHOOKS_ALLOWPLAINHTTP` | `false`, `false` | Webhooks to private addresses and over plain http; only to try them on one machine |

The Inbox needs a client for the service with the roles `RUNTIME` and `PRODUCER` and no tenant, and
should allow more attempts than its default for long outages (`inbox.retry.max-attempts`). The
workers of a main agent run side by side on the lane `batch`, four of one user at a time
(`inbox.lanes.batch.cap`); raise it together with a main agent's `max_active_tasks`.

### What to watch

Every turn records what it was and what it used: its kind, its agent, how it ended, how often it
gave way, the requests to the model and their tokens, what it cost, and for a reply how long the user
waited. The tokens are read from the session, which reports them after every request to the model,
so a run that is delivered again counts the same. The cost is the platform's list price of what the
session used, which the session reports as a running total: right after a turn, before its run is
acknowledged, the service charges the turn what the total has grown by since the line last looked.
The line keeps the total it saw, with the session it saw it on, so that a session is never charged
twice and a new one starts from nothing. `GET /v1/stats` and `GET /v1/users/{user_id}/stats` return these
numbers for an application and for a user ([Agent API](agent-api.md#statistics)). The meters at
`/actuator/prometheus` count the same turns, by kind and outcome only:

| Meter | Tags | Meaning |
| --- | --- | --- |
| `agent_turns_total` | `kind`, `outcome` | Turns that ended: `chat`, `background` or `worker`, and how |
| `agent_turn_duration_seconds` | `kind` | From the first delivery of a turn's run to its end |
| `agent_turn_model_requests_total` | `kind` | Requests to the model |
| `agent_turn_tokens_total` | `kind`, `type` | Tokens: `input`, `output`, `cache_read`, `cache_creation` |
| `agent_turn_cost_usd_total` | `kind` | What turns cost, in US dollars at list rates |
| `agent_reply_wait_seconds` | none | From a user's oldest unanswered message to the reply |
| `agent_turn_yields_total` | none | Turns in the background that gave way to a message of the user |
| `agent_work_put_aside_total` | `reason` | Pieces of work that an agent would have done unasked, put aside: for `quiet_hours`, a `daily_limit` or the `activity_limit` |
| `agent_work_resumed_total` | none | Pieces of such work that went on |

Three ratios say most about a main agent. Turns in the background that end `silent`, out of all in
the background: how much it is woken for nothing. `superseded` chats out of all chats: how often
users write again before the answer. And the 95th percentile of the reply wait: what a user feels.

### Demo mode and live mode

In demo mode a script plays every agent: it repeats what the user says, all of it when they wrote
more than once before the answer, reads events and notifies
about each one, hands on as a main agent what the user writes after `task:`, and reports as a worker
that it is done, so that the whole service can be tried without a key. Live mode needs an Anthropic
API key with access to Managed Agents. Before going live, run `scripts/cma-live-check.sh`: it checks
the behaviour of CMA that the service relies on and that the documentation leaves open. Then
`scripts/agent-live-smoke.sh` runs both services against CMA and checks a conversation, a
notification and a question answered by the user, end to end; with `--api` and `--admin-key` it
checks a service that runs already, such as the one of `docker-compose.yml`.
`scripts/main-agent-live.sh` does the same for a main agent and a worker.
[Testing](testing.md#against-the-real-service) has what these found when they were last run.

The platform of demo mode lives in the service's memory. After a restart it takes back what the
database still names, an agent with the configuration of its profile, but what it made exists nowhere
else: live mode starts with new applications.

### Deploying

- `docker-compose.yml` runs the database, the Inbox and the service on one machine;
  [the tutorial](tutorial.md) shows how, and what to check before going live.
- Run several instances behind a load balancer; they coordinate through the Inbox and the database.
- An instance that stops lets the claims it has under way finish and gives back at once what they
  bring, so that no run waits for a lease to run out. The run goes back deferred, which costs it no
  attempt, however many of the instance's waiting claims are handed it in turn.
- A turn that is under way when its instance stops is given `agent.worker.stop-wait` to end. If it
  has not ended by then, its run goes back to the Inbox as well, deferred, and the instance that is
  handed it goes on with the turn where its session stands: the session went on working in the
  meantime, the agent is not asked a second time, and the user's answer is not late for it. So a
  release that replaces the instances one after the other costs the users nothing. (In demo mode a
  session is gone with its instance, so the turn starts over in a new one.) Whatever stops the
  service has to give it the time: `stop-wait` and `claim-wait` together fit into the ten seconds
  that a container gets by default. An instance that is killed has no say: its runs come back when
  their leases run out, after `inbox.lease.duration`, a minute as shipped. A shorter lease, with
  `agent.turn.heartbeat` at a third of it, shortens that wait at the price of more heartbeats.
- The background loops (relay, workers, sweep, webhook deliveries) run in every instance.
- Rate limits and CMA limits count per instance.
- Back up the database: it holds the conversations; CMA holds the sessions' history until they are
  deleted.

## Claude Managed Agents

- CMA is in beta (`managed-agents-2026-04-01`). Its behaviour can change; the port keeps the change
  in one place.
- It bills session running time on top of tokens; a session that waits costs nothing.
- It keeps every session's history until the session is deleted. This service does not delete
  sessions.
- The port could be pointed at the Messages API instead, with the agent loop run by this service, if
  the application wants to host the loop itself.

## Limits of this build

- Streaming the reply word by word is not built: a product built on this shows messages, as a
  messenger does. A message that arrives during a turn is not taken into that turn. It gets the next
  one, and for a main agent the reply under way is ended for it, so that the next one answers
  everything.
- Memory is per user and agent, and only for agents with a sandbox. A new session is also told the
  recent dialogue and given what the service has on record of the line's work. What the agent only
  thought in the old session, and did not write at the end of a turn, is gone.
- The rate limits and the stream's wake-ups are per instance.
- Notifications are not sent to other channels (push, e-mail); applications do that from the updates.
- A main agent takes one thing at a time. A turn in the background gives way to a message of the
  user and starts over afterwards, so the user does not wait for it; a reply that the user overtakes
  by writing again is ended and written anew, which costs the work of the ended turn. Several agents
  under one task, and writing to a worker
  directly as the user, are not built; see [Main agent and workers](main-agent.md#what-is-not-built).
