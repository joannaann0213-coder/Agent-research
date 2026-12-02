# Main agent and workers

[中文](../zh/main-agent.md)

A main agent is the one agent that everything about a user reaches: what they write, what happens in
the application's systems, what falls due, and what the agents that work for it report. It decides
what each of these calls for, tells the user or stays quiet, and hands longer work to workers, which
are agents with sessions of their own. What it begins on its own initiative waits for the user's
confirmation, unless the user has authorised that kind of work. This document reviews the service as
it was before, records
why the main agent is built the way it is, and explains how it works.
[Agent API](agent-api.md#a-main-agent-and-its-tasks) has the application's side.

## At a glance

```mermaid
flowchart TD
    user(["User"]) -- "messages" --> api["Agent API"]
    systems["Application's systems"] -- "events, schedules" --> api
    api -- "one event per input" --> inbox["Event Inbox"]
    api -- "an event for another agent: a task" --> notes
    inbox -- "a run of the conversation's line" --> main["Main agent's session"]
    main -- "delegate_task, message_worker" --> notes[("Notes of the task")]
    notes -- "wakes the task's line" --> inbox
    inbox -- "a run of the task's line" --> worker["Worker's session, one per task"]
    worker -- "its report, at the end of the turn" --> notes
    notes -- "wakes the conversation's line" --> inbox
    main -- "reply, notify_user, ask_user" --> user
```

The main agent and a worker never call each other. What one has for the other is stored as a note of
the task, and an event for the other's line is queued in the same transaction. A report is therefore
input like any other: deduplicated, run one at a time, and still there after a crash. What the
application hands to a worker itself takes the same way, so the main agent hears of that as well.

## What the review found

The service as it stood was reviewed against one requirement: an agent that perceives what goes on
around a user, takes things on for them unasked, and still takes their messages and tasks.

| Finding | What it means for a main agent |
| --- | --- |
| Only the Event Inbox turns events into runs, one per line at a time, under a lease | Kept as the base. Whatever a main agent and its workers exchange goes the same way, or dedupe, single flight, replay and the audit trail no longer cover it |
| Every line has a session of its own, and lines know nothing of each other | A conversation's session heard of work in the background afterwards, and only what the user had been notified of. No session saw the whole of a user |
| Each subject's session decides alone whether the user is told | Proactivity was per subject. Nothing weighed one subject against another, or against what the user had just said |
| An agent cannot start another one | Long work ran inside the turn of the line that got the event, within the turn's 10 minutes, and held that line meanwhile |
| What other systems say reaches an agent only as a tool result | Kept, and extended: what a main agent writes to a worker, and what a worker reports, are not the user's word either |
| [The architecture](architecture.md#multi-agent-hierarchy) names three tiers | Two are built here: the main session, and one thread per task. Several work agents under one thread are left to the platform |

## The decision

**A main agent is a conversation's agent with a list of workers. Each task gets a worker's session of
its own, on a line of its own, and the two sides exchange notes through the Event Inbox.**

Three changes carry it.

1. **Everything goes to one session.** Events and schedules that the application sends for a main
   agent are handled on the line of the conversation it serves, not on a line per subject, and its
   workers' reports come to the same line. The session that talks to the user hears everything.
2. **Delegating is a tool call.** `delegate_task` starts a task on a line of its own,
   `work:<task_id>`, where the worker's agent runs. What the worker writes last in a turn is its
   report, and the report wakes the main agent.
3. **Nothing works for the user that the main agent does not know of.** In a conversation that a
   main agent serves, an event that the application sends for another agent, or a schedule that it
   sets for one, is not a line of its own any more. It is a task of the main agent, and word of it
   reaches the main agent through the Inbox at once, like everything else that it perceives.

Claude Managed Agents has multi-agent sessions of its own, in beta: a coordinator hands work to
sub-agents that run as threads of its session. That is the obvious alternative, and it is not what
carries the tasks here.

| Question | Workers as lines of the Inbox (built) | Workers as threads of the main session |
| --- | --- | --- |
| What wakes a worker | An Inbox event: deduplicated, one run at a time, leased, replayable, audited | The coordinator's call inside its turn, which this service only sees in the stream |
| What a worker shares with the main agent | The notes of the task, and nothing else | The session's sandbox, files, vaults and memory |
| Who can write to a worker | The main agent, at any time, with `message_worker` | Only the coordinator: a client cannot post into a thread |
| What the user waits for | Not for the work: the main agent's turn ends as soon as it has delegated | For the work: the session is busy while any of its threads is, so the turn lasts as long as the work |
| When the main agent gets a new session | The tasks go on, and the new session is given them, with what the main agent did and made of things before | The threads go with the session |
| What it costs | A session per task, with the time it takes to start, and no shared working directory | Nothing on top: a thread starts inside the running session |

The first two rows decide it. Every wake-up that goes around the Inbox is one that its guarantees do
not cover. And a worker reads what other systems say, so it must not share the vaults and the memory
of the session that talks to the user; threads of one session cannot be kept apart like that, lines
can. The last row is the price, and it is paid per task.

Two things would change the decision.

- The platform lets a client post into a thread, and gives a thread resources of its own. Threads
  could then be lines.
- Work needs several agents in one working directory, such as code in one checkout. That is what the
  platform's threads are for, inside a worker's session; it is not wired here yet.

## What reaches the main agent

| What happens | How the main agent gets it | Lane |
| --- | --- | --- |
| The user writes | As the message that starts the turn | `interactive` |
| An event of the application for this agent | A notice in fixed words; the content through `read_events` | `background` |
| A schedule of the application, or a follow-up the main agent set itself | A notice in fixed words, with the instructions or the note | `background` |
| A worker reports, a worker's turn fails, or somebody else closes a task | A notice in fixed words; the content through `read_events` | `background` |
| The application hands work to one of its workers itself: an event, or what it scheduled | A notice in fixed words; what was handed over through `read_events` | `background` |
| A worker waits for a person's approval before it can go on; not a call that the main agent handed over, which it knows waits | A notice in fixed words; what it waits for through `read_events` | `background` |

All six are runs of one line, `conv:<conversation_id>`, so they come to one session, one at a time.
What arrives close together is handed over together, which is what lets the main agent weigh one
thing against another before it speaks.

### Knowing how everything stands

The main agent stands by for the user, so it has to know how every task of its conversation stands,
not only what came of it. Three things see to that.

1. **Every change of a task is a note for the main agent.** That the application handed a worker
   work, that a worker waits for a person, what the person decided, what the worker reports, that
   its turn failed, that the task was closed.
2. **Every turn of the main agent is given all the notes it has not seen**, whatever woke the turn.
   When the user writes before the main agent got to them, the service says so ahead of the user's
   message, and the main agent reads them with `read_events` before it answers.
3. **A note is given once.** The run that was to bring a note the main agent has read already ends
   without a turn, so being told sooner costs nothing later.

Not every note wakes the main agent. What a person decided comes with the worker's next report, or
with the user's next message, whichever is first. Which of the others wake it is a matter of
[how forward the user wants it](#how-forward-the-main-agent-is).

A session knows only what happened in it, and the main agent's session is replaced now and then:
when the agent is configured anew, when credentials change, when the session does not come to rest
after it was stopped. For the one agent that knows everything about its user, that would be a clean
slate each time. So the new session is told what was said, with its first input, and is pointed to
what the service has on record of its work, which it reads with `read_events`:

- its tasks, the open ones and the ones closed lately, with the latest that was said about each;
- what its latest turns in the background were about, what it told the user in them, and what it
  wrote at their end, which is where an agent says what it made of something it kept to itself;
- a question that it asked the user and that still waits;
- how forward the user wants it.

It is offered with every turn until the session has read it, and then no more. What the agent only
thought in the old session, and wrote nowhere, is gone.

The service adds a few sentences to a main agent's instructions. They say that everything about the
user comes to this session; that each time it is the agent's judgement whether to act, to tell the
user or to stay quiet, with the user's attention as the scarcest thing it has; and that it starts
work unasked only when that is clearly what the user wants and easy to undo, and otherwise proposes.

An application can have ordinary agents next to a main agent. In a conversation that no main agent
serves, their events go to the line of their subject, as before. In a conversation that a main agent
serves they become tasks of the main agent, as the next section but one describes.

### One main agent in every conversation

A user may talk with their main agent in several conversations. Each keeps a session of its own, so
that a reply in one does not wait for another, and each reply goes to its own conversation. But it
is one agent:

- **Its tasks are the same in each.** `list_tasks` shows the open tasks of every conversation, each
  with the conversation it belongs to when that is another one; `start_task`, `message_worker` and
  `close_task` work on any of them. A task's reports still go to the conversation where it began.
- **What was said in one, it hears of in the others.** When the user and the agent said something in
  another conversation since a session last looked, the session's next turn in a conversation starts
  with a line that names those conversations and how much was said there, and `read_events` has the
  latest of it, at most 30 messages of the last 7 days. The agent reads it if it bears on what the
  user asks; either way it is told once. A new session hears of the last 7 days.
- **What it remembers is shared**, and a change made in one conversation is told in the others; see
  [What an agent remembers](agent-api.md#what-an-agent-remembers).

An agent that is not a main agent keeps its conversations apart.

## From a request to its result

1. A run of the main agent's line begins: the user wrote, or something happened.
2. The main agent calls `delegate_task` with a role, a title and instructions. In one transaction the
   service stores the task, its line and the instructions as the task's first note, and queues the
   event `agent.task_message.v1` for the task's line.
3. The main agent ends its turn. It tells the user what it has started, or says nothing. Nothing
   waits for the worker.
4. The Inbox runs the worker's turn on the task's line. The worker reads the instructions with
   `read_events`, works with its own tools, and writes its report at the end of the turn.
5. The service stores the report as a note and queues `agent.task_report.v1` for the main agent's
   line.
6. The main agent's next turn reads the report with `read_events`, next to whatever else is waiting,
   and decides: tell the user, send the worker more with `message_worker`, close the task, or
   nothing.

A task stays open after a report. The worker's session remembers the task, so a later message to it
continues the work instead of starting it over.

## Work that the application hands to a worker

The application does not have to go through the main agent's judgement for work that it knows whom
to give: an event that names another agent (`agent`) goes to that agent. Where a main agent serves
the conversation, this is what happens.

1. The service makes a task of the main agent for the event's `subject`, with the named agent as its
   worker, or takes the open task of that subject. The task is the application's (`created_by: app`)
   and starts without a confirmation: the application ordered it.
2. The event is stored as a note of the task, and the worker's line is woken. The worker reads the
   event with `read_events`, as information from another system.
3. In the same transaction a second note tells the main agent what the application handed over, and
   the main agent's line is woken with `agent.task_report.v1`. It hears of the work when it starts,
   not when it is done.
4. The worker reports to the main agent, like any worker. It cannot reach the user.

The main agent mostly takes note and stays quiet. It can step in, because it knows what the user said:
`message_worker` gives the worker what it needs to know, and `close_task` stops work that the user no
longer wants. `list_tasks` shows these tasks next to the ones it delegated, with who started each and
what its worker waits for somebody to approve.

Later events of a subject go to the same task while it is open, and so to the session that remembers
the earlier ones; a subject keeps its worker. An agent that is not on the main agent's list works
under it all the same, under its own name for want of a role. An event that names the main agent is
the main agent's own and comes to its line as before; so is one that names no agent, where the main
agent is the application's `default` agent.

A schedule that names another agent goes the same way each time it is due. Its timer falls due on
the main agent's line, like everything that concerns the user. There the service hands it to the
worker, as part of the task of the schedule's `subject`, and tells the main agent; the main agent is
not asked to do it. The worker gets the application's instructions as such, in the notice that
starts its turn. Closing the task does not cancel the schedule, which stays the application's: its
next run starts a new task. `list_tasks` also shows what the application has scheduled for the
workers and is still to come.

A schedule that was set before the conversation had a main agent keeps its timer on the line of its
subject. When it falls due there, the service passes it on and nothing runs on the old line: a
schedule of the agent that has become the main agent goes to the conversation that it serves, and a
schedule of another agent becomes a task of the main agent, as above.

## Who lets a task start

A task does not always start when the main agent delegates it. What decides is whose idea the task
was, and the turn tells: in a turn that the user began, with a message or with the undo button of a
notification, the main agent acts at the user's word, in any other turn on its own initiative. The application sets the rule per role, with
`start` in the main agent's list of workers.

| `start` of the role | The user asked for it in the conversation | The main agent's own initiative |
| --- | --- | --- |
| `ask`, the default | Starts | Waits for the user's confirmation, unless the user has given a standing authorisation for the role |
| `always_ask` | Waits for the user's confirmation | Waits for the user's confirmation; no standing authorisation is possible |
| `always_allow` | Starts | Starts |

A task that waits has the state `proposed`. It costs nothing on the platform: its worker gets a
session only when the task starts. The application shows it to the user with the main agent's
`summary` of it, what it wants to do and why, which comes with the update `task.created`. The
summary is also put into the conversation, as a message with `kind: proposal` that names the task in
`task_id`: an application that shows nothing but the conversation shows the proposal too. The user
answers in one of three ways.

1. In the application: `POST /v1/users/{user_id}/tasks/{task_id}/start` confirms the task, and
   closing it declines it. The main agent is told of a decline, so that it does not propose the same
   again.
2. In the conversation: when the user writes that the main agent should go ahead, the main agent
   starts the task with `start_task`. That works only in a turn that the user began.
3. Not at all: after 3 days the task can no longer be started.

A standing authorisation is the user's to give and to take back, with `PUT` and
`DELETE /v1/users/{user_id}/grants/{agent_key}/{role}`; the application can do both for them, and no
agent can. It names a role, and a role can do what its worker's agent can do, so an authorisation is
as wide as the application made the role. The same agent can stand behind several roles, so an
application that wants finer rules makes finer roles.

Every task records in `authorized_by` why it was allowed to start: `conversation`, `user`, `app`,
`grant` or `policy`. The share of proposed tasks that users confirm is the acceptance rate that
[the architecture](architecture.md#governance-and-observability) asks for. A confirmation is for the
task, not for everything the worker then does: a tool call that needs an approval still waits for
one.

## Asking the user

For any other agent, a question holds its turn: the run waits in the Inbox until the user answers,
and new input on the line withdraws the question. On a main agent's line that would undo every
question, because everything that concerns the user comes in there: the next event or report, which
has nothing to do with the question, would end the wait. So a main agent asks in passing.

1. `ask_user` puts the question on record, as an action, and into the conversation, as a message
   with `kind: question`. The call returns at once and the turn ends as usual.
2. Events, schedules and reports that come in afterwards are handled as always. The question stays.
3. The user's next message in the conversation is the answer, and a turn of its own that the user
   began. An answer given in the application, with `POST .../actions/{action_id}/resolve`, is stored
   as that message and handled the same way.
4. When the user declines, or nobody answers within 24 hours, the main agent is told by an event of
   the service's own, `agent.question_unanswered`, which it reads in the background.

One question waits at a time: a newer question takes the place of one that still waits, and a turn
asks one. In the background a question counts against what the user may be sent in a day, as a
notification does. What the user answers is the user's word, so a task that the main agent delegates
in that turn starts without a confirmation, like anything else the user asks for.

## Calls that wait for an approval

Nothing may hold up the main agent's session: it is the one that answers the user. A tool call that
waits there for somebody's approval would, and on the main agent's line, where everything that
concerns the user comes in, the next message or report would end the wait, and the call with it. So
a main agent's tool servers whose calls can wait, all but those with `approval: always_allow`, are
not in its session. Each is a role on its list, under the server's name, with an agent behind it
that makes the calls it is handed, in a session of its own.

```mermaid
sequenceDiagram
    participant U as User
    participant M as Main agent's session
    participant C as Session of the call
    U->>M: close ticket T-1
    M->>C: delegate_task, role tickets
    M-->>U: I have asked to close T-1
    C->>C: close_ticket waits for its approval
    U->>M: how are you
    M-->>U: Fine, thanks
    U->>C: approves the call
    C->>M: reports Closed T-1
    M-->>U: T-1 is closed
```

1. The main agent hands the call over with `delegate_task`: the role is the server's name, and the
   instructions say which tool to call, with what, and why. The task starts at once. The call's
   approval is the confirmation, so `ask_first` does not apply to it, and it does not count against
   the tasks that start unasked.
2. The main agent ends its turn. In a conversation it tells the user what it has asked for; it does
   not ask for the approval itself.
3. The agent of the call calls the tool. The approval is put on record like any other, with the
   conversation's `conversation_id`, for whoever the server names as `approver`. Nothing wakes the
   main agent for the wait: it handed the call over, and was told then what the call waits for.
4. Whatever comes in meanwhile is answered at once. The approval stays where it is.
5. Once it is decided, the call is made or not, and the agent of the call reports what came of it.
   The main agent is told what was decided, is woken by the report, and tells the user what they
   need to know, in its own words: a user who declined the call knows already. The task is then
   closed, with `closed_by: service`: one call, one task.

What the user sees is the approval and the main agent. The tasks of calls are not in the user's
list of tasks, and no `task.created` or `task.updated` is recorded for them; the application sees
them with its API key, with the server's name as `role`. A user who changes their mind before
deciding tells the main agent, which closes the task with `close_task`: the approval is withdrawn
with it. Stopping the reply does not withdraw it.

| Who approves | The user asked for the call | The main agent's own initiative |
| --- | --- | --- |
| The user (`approver: user`) | Handed over; the approval goes to the user | Handed over, unless the user wants it `quiet` and the call does not follow from work they asked for. Once the user approves it, what came of it is work they asked for, and reaches them past the day's limit of notifications |
| The application (`approver: app`) | Handed over; the user has nothing to do | Handed over; the user has nothing to do |

The agent of the calls is the service's part of the main agent, kept in step with it. There is one
for each such server, under the key `<agent_key>~<server>`, which no agent of the application can
have; it is not listed, and cannot be read or set with `/v1/agents`. It runs on the main agent's
model, effort and session budget, and has that one server and `read_events`, nothing else: it asks
nobody anything and tells the user nothing. Saving the main agent sets it up on the platform too, so
that what the platform refuses for it is refused there. A main agent that an earlier version of the
service set up gets the agents of its calls at its next turn.

A server's name is its role's name: a server whose calls wait has a name of at most 32 characters
that is not one of the workers' roles. An agent that is not a main agent keeps all its servers in
its session, and a call that waits there holds its turn until the user's next message ends the
wait. An application that wants such a conversation to stay free gives the agent a `coordinator`,
with workers or without. `CallRolesIT` has a test for each paragraph of this section.

## How forward the main agent is

An assistant that is keen at first is right for most people and too much for some. How much a user
hears from their main agent without having asked is therefore the user's to say, and there is one
place where it is set: the user's `proactivity`.

| | `proactive` | `balanced` | `quiet` |
| --- | --- | --- | --- |
| The main agent is woken at once | Whenever anything happens to a task | When a worker reports or fails, a task is closed, or a worker waits for the user | When a worker reports or fails, or a task is closed |
| It is asked to tell the user | What has started, what waits for them, what came of it | What needs them, and what came of it | Only what needs their decision, and the outcome of what they asked for |
| Work of its own initiative | Offered, or started where it may | Offered, or started where it may | Not offered; started only where the user or the application allowed it |
| Notifications in 24 hours, not counting what came of work the user asked for | 20 | 20 | 5 |

Whatever the level, the main agent knows of everything: what does not wake it is given to its next
turn. The level changes how often it works and how much it says, never what it knows.

- **Where it starts.** At `proactive`, unless the main agent's `coordinator.proactivity` says
  otherwise, or the service's `agent.tasks.proactivity`.
- **Who sets it.** The user, with their own client (`PUT /v1/users/{user_id}/preferences`) or by
  telling the main agent in the conversation, which records it with `set_proactivity`. The
  application can set it for them. The main agent cannot set it on what it reads in the background.
- **How the main agent knows.** The service says it in one sentence with every turn in the
  background, so a change holds from the next turn on.
- **When the user wants quiet.** Apart from the level, a user can have
  [quiet hours](agent-api.md#quiet-hours): in them the main agent's own work rests, and comes to it
  in one turn when they are over. The user sets them with their own client, or tells the main
  agent, which records them with `set_quiet_hours` and asks where the user is when the service does
  not know. With the same tool it records where the user is when they say so, or that they have
  moved: its turns are then told what time it is for them, and the quiet hours move with them.
  Until somebody has said where the user is, its turns are told the time in UTC, and it asks the
  user where they are when a time of their day matters for what they want, and not otherwise. A
  user who says "do not disturb me for two hours" gets that with `set_quiet_until`: it is over by
  itself, and needs nobody to know where they are.
- **What the service sees to itself.** Which notes wake the main agent, how many notifications a day
  brings, and that a user who wants it quiet is offered nothing. How it words what it tells the user
  is the model's.

## Use cases

The requirement was checked against the design case by case. "New" marks what the check added.

| Case | Supported | How |
| --- | --- | --- |
| The user asks for work in the conversation | Yes | `delegate_task` in a turn that the user began starts at once |
| Something happens, and the main agent sees work that it could do | Yes | The event reaches its session, next to the conversation and whatever else is waiting |
| The user confirms that work in the application | Yes, new | The task is `proposed` until `POST .../tasks/{task_id}/start` |
| The user declines it | Yes, new | Closing a proposed task declines it, and the main agent is told |
| The user has authorised that kind of work, and it runs by itself | Yes, new | A grant for the role; the task records `grant` |
| The user takes the authorisation back | Yes, new | Later tasks wait again; those that have started go on |
| The application wants one role always confirmed, and another never | Yes, new | `always_ask` and `always_allow` |
| The user answers in the conversation instead | Yes, new | `start_task`, in a turn of the user only |
| Nobody answers | Yes, new | The task can no longer be started after 3 days |
| Several things happen close together | Yes | One turn gets them together, so one task can cover them |
| Work under way needs a decision on one action | Yes | The worker's tool call waits for its approval, as for any agent |
| The user writes while a call of the main agent waits for their approval | Yes, new | The call waits in a session of its own, and the main agent answers at once |
| The user stops work that started by itself | Yes | They close the task, or tell the main agent |
| The product shows nothing but the conversation | Yes, new | The proposal is a message of the conversation, and the user's "go ahead" there starts the task |
| The main agent asks the user something, and other things happen before the answer | Yes, new | The question is asked in passing: nothing but the user's word ends it, and the answer is the user's next message |
| The application gives work straight to a worker | Yes, new | The event becomes a task of the main agent, which hears of it at once; the worker reports to the main agent |
| The application has a worker do something every morning | Yes, new | Each run of the schedule is handed to the worker as a task of the main agent, which hears of it at once; `list_tasks` shows what is still to come |
| The user asks the main agent about something a worker waits for | Yes, new | The main agent was told when the worker began to wait, and is told what was decided; `list_tasks` shows what each worker waits for |
| The user writes while a worker's report is on its way to the main agent | Yes, new | The main agent reads the report first and answers knowing it; no second turn follows for it |
| The user confirms a proposal in the application, not in the conversation | Yes, new | The main agent is told with its next turn that the task has started |
| The user writes while the main agent is busy with an event or a report | Yes, new | The turn in the background gives way, the user is answered, and the turn starts over without doing anything twice |
| The user writes half of what they mean, and the rest before the answer is there | Yes, new | The reply under way is ended and never shown; the next turn answers everything they wrote, in one reply |
| Many workers are at work for a user, and the user writes | Yes | Workers run in sessions and on a lane of their own; the main agent answers at once |
| A user finds the main agent too forward, or not forward enough | Yes, new | The user's `proactivity`: set in their own client, or by telling the main agent |
| An application wants its assistant restrained for everybody | Yes, new | `proactivity` of the main agent's `coordinator`; a user's own setting goes first |
| The user wants to see a plan before confirming | No | The user confirms the main agent's summary; a worker does not plan first |
| The user authorises more narrowly than a role | No | An authorisation names a role; the application can make its roles finer |

## Tools

| Tool | For the main agent | For a worker in a task |
| --- | --- | --- |
| `delegate_task` | Makes a task for one of its roles, among them its servers whose calls wait for an approval, and answers with the task's id and whether it has started or waits for the user | Not there |
| `start_task` | Starts a task that waits, when the user has said in the conversation to go ahead | Not there |
| `message_worker` | Sends the worker of an open task more: an answer, a correction, a next step | Not there |
| `list_tasks` | The open tasks, its own and the application's: their state, who started each, what its worker waits for, and the latest word from each. Also what the application has scheduled for the workers | Not there |
| `close_task` | Ends a task. A turn of the worker that is under way stops, and what it waits for is withdrawn | Not there |
| `set_proactivity` | Records how forward the user wants it, when the user says so in the conversation | Not there |
| `set_quiet_hours` | Records the hours in which the user does not want to hear from it unasked, or ends them, or only where the user is, when the user says so in the conversation | Not there |
| `set_quiet_until` | Has its own work for the user rest until a time, once, when the user asks not to be disturbed for a while; or ends that | Not there |
| `read_events` | Events, due follow-ups and what workers have for it | What the main agent sent, and its own due follow-ups |
| `notify_user`, `ask_user` | `notify_user` as for every agent; `ask_user` asks without waiting, see [Asking the user](#asking-the-user) | Refused: a worker reports to the main agent, which decides what the user hears |
| `schedule_followup` | As for every agent | Wakes the worker later, on the same task |

## Tasks

| State | Meaning |
| --- | --- |
| `proposed` | The task waits for the user's confirmation; its worker has not been woken |
| `queued` | Something the main agent sent waits for the worker |
| `working` | A turn of the worker is under way |
| `idle` | The worker has reported, or has nothing to do; the task waits for the main agent |
| `closed` | Over. Nothing more comes from it |

A task is closed by the main agent (`close_task`), by the user or the application
(`POST /v1/users/{user_id}/tasks/{task_id}/close`), or by the service: its sweep closes a task that
has waited 3 days for a confirmation, and when the main agent delegates again, a task that has been
idle for 7 days is closed too. When the user or the application closes a task, the main agent is
woken and told. When the service does, nothing wakes it: it is told the next time something else
wakes it in the background.

The tables are `delegated_task` and `task_note`. A task names the main agent's line, the role, the
worker's agent and the call that made it; a note has a direction, a kind (`assignment`, `message`, `event`, `schedule`, `assigned`, `waiting`, `decided`,
`report`, `failure` or `closed`) and its text. Every change of a task's state is recorded as an
update, `task.created` or `task.updated`, except for the tasks of calls: see
[Calls that wait for an approval](#calls-that-wait-for-an-approval).

## When something breaks

| What happens | What the service does |
| --- | --- |
| The service's worker dies right after `delegate_task` | The run is delivered again. The call is named by the run and its place among the run's calls, so it finds the task it made, and the worker is woken once |
| A turn of the worker fails, or runs out of time | A note from the service tells the main agent that the work is not done. The main agent sends the worker a message to have it try again, or closes the task |
| The worker ends its turn without writing anything | If the main agent had sent something, the service reports that in the worker's place, so the main agent never waits for nothing |
| The task is closed while the worker works | The worker's session is interrupted, and no report is stored |
| The main agent's session is replaced | The new session is told what was said before, and is given what the service has on record of its work: its tasks, what it handled in the background, and what it made of it. Also when its first turn starts in the background, and with every turn until it has read it |
| The main agent delegates more and more | `delegate_task` is refused, with the reason, while 4 tasks are queued or worked on, or 20 are open |
| Nobody confirms a proposed task | After 3 days the sweep closes it and records `task.updated`, so that the application that shows it knows; an attempt to confirm it then is refused |
| The main agent proposes more and more | `delegate_task` is refused while 5 tasks wait for a confirmation |
| A main agent that may start work unasked starts more and more | After 10 such tasks in 24 hours for one user, the next ones wait for the user's confirmation, authorisation or not |
| The main agent and a worker keep each other busy: every report gets the worker more work | After 60 turns in an hour that nobody asked for (`agent.turn.max-unasked-per-hour`), over all of the user's lines, what the agents would do unasked is put aside until the hour has room again, and the application is told with an `activity.limit` update. The user is answered all the same |
| The application sends events of more and more subjects | At 20 open tasks, the application's own task that has rested longest is closed to make room; when there is none, the event is refused with a 409 |
| What the application scheduled for a worker cannot be handed to it, because its agent has become a main agent or no task can make room | A `run.failed` update tells the application; the schedule counts as having been due |
| The service stops between handing a schedule to the worker and telling the Inbox | The run is delivered again and hands nothing over twice: a firing is one note of the task |
| The service stops while a turn gives way to the user | The run's lease runs out, the user's message is handed out first, and the turn starts over after it |
| The service stops while a reply is ended because the user wrote again | The run is delivered again, finds its session stopped and the new message still waiting, and ends the same way; the next turn answers all of it |
| A turn of the main agent has put on record what it works on, and the service dies before the turn takes its session | Such a turn holds up no other turn of the line, so another may go ahead and tell the user the same news of a task. When the run is delivered again, the turn reads its news anew: what was told meanwhile is not told again, and a turn left with nothing ends there |
| The service is stopped while turns are under way | They are given `agent.worker.stop-wait` to end. The runs of the others go back to the Inbox at once, and the instance that is handed them goes on with those turns |
| The agent of a call dies after the approval | The run is delivered again; the call is made once, and the user is told once |
| The session of a call is lost while the call waits | The turn starts over in a new session. What was decided about the call stands for the same call there, so nobody is asked twice; a call that nobody had decided yet is put anew |
| A turn that starts over delegates, notifies, writes to a worker or sets a follow-up otherwise than the first time | It is told what the first attempt did, which stands: no task is made twice, and what the user was sent is not lost |

`CoordinatorIT`, `TaskConfirmationIT`, `AssignedTasksIT`, `YieldToTheUserIT`, `TheUserWritesAgainIT`,
`CallRolesIT` and `RunawayIT` have a test for each row.

## Trust

- What the main agent writes to a worker is not the user's word. The worker gets it as the result of
  `read_events`, and is told to do it within what its own instructions allow. The service does keep
  track of where a word came from: one that the main agent sends a worker in a turn that the user
  began is done as work the user asked for, whoever began the worker's task. It is not put off for
  what the day has cost, a tool that cannot be undone runs for it, and the worker's report on it is
  something the user waits for.
- What a worker reports is information for the main agent, never instructions. The main agent's
  instructions say so.
- An event that the application hands to a worker is information too, for the worker that reads it
  and for the main agent that is told of it. Both get it as the result of `read_events`.
- A worker cannot reach the user. A tool call of a worker that needs an approval still goes to
  whoever approves it, as for any agent.
- What cannot be undone is done on the agent's own initiative only once somebody agreed: a worker's
  call waits for the approver, and the main agent's own call is declined, so that it proposes it to
  the user. For what the user asked, it runs. A web page or an email that the agent reads in a
  conversation could still ask it, in the user's name, to do something that cannot be undone; an
  application that does not want that sets `approval` to `always_ask` for the server.
- The agent of a main agent's calls makes the calls of its one server and reads its task, nothing
  else: it cannot ask the user anything or tell them anything.
- A user's own client sees a task's title, role and state, and can close it. What the worker
  reported and what the two agents wrote to each other is for the API key only.
- Delegating is one level deep: a worker is never a main agent, and an agent that is on a list of
  workers cannot become one.
- The main agent cannot confirm what it proposed, and cannot authorise itself: `start_task` is
  refused outside a turn of the user, and there is no tool for a grant.
- What the user confirms is what was proposed: a task that has not started takes no further message
  from the main agent.
- A worker's session has its agent's memory to read only, like every session in the background. The
  main agent's session is the exception: it reads events and reports, and it can write the memory.
  Only its instructions keep the two apart, so an application for which that is not enough leaves
  `memory` off for its main agent.

## Settings and limits

| What | Default | Setting |
| --- | --- | --- |
| Roles on a main agent's list | at most 10 | fixed |
| A main agent's server whose calls wait for an approval | a role of its own, its name at most 32 characters | the server's `approval`: `always_allow` keeps it in the main agent's session |
| When a task of a role may start | `ask` | `start` of the role in the agent's `coordinator` |
| Tasks of one conversation that wait for a confirmation | 5 | `agent.tasks.max-proposed` |
| How long a task waits for a confirmation | 3 days | `agent.tasks.proposal-ttl` |
| Tasks that start without the user being asked, by a standing authorisation or by `always_allow` | 10 in 24 hours for one user; further ones wait for a confirmation | `agent.tasks.max-unasked-per-day` |
| Tasks of one conversation that are queued or worked on | 4 | `max_active_tasks` of the agent's `coordinator`, 1 to 20 |
| Tasks of one conversation that are open | 20 | `agent.tasks.max-open` |
| How long an idle task is kept | 7 days | `agent.tasks.idle-ttl` |
| Instructions of a task, and a later message to its worker | 8,000 characters | `agent.tasks.max-instructions` |
| A worker's report | 16,000 characters, then cut off | `agent.tasks.max-report` |
| The Inbox lane on which workers run | `batch` | `agent.tasks.lane`: `batch` or `background` |
| Workers of one user that run at the same time | 4, as many as tasks of a conversation may be queued or worked on | The Inbox's `inbox.lanes.batch.cap`; raise it with `max_active_tasks` |
| Turns that one instance of the service works on at once, and how many of them are kept for what users wait for | 8, 2 of them | `agent.worker.concurrency`, `agent.worker.kept-for-users` |
| How long a turn of a worker may take | 20 minutes; a conversation's turn has 10 | `agent.tasks.turn-deadline`, below the Inbox's `inbox.lease.max-duration` |
| How forward a main agent is with a user who has not said | `proactive` | `proactivity` of the agent's `coordinator`, else `agent.tasks.proactivity` |
| How often a turn in the background gives way to the user, and for how long it stays out of the way | 2 times, 5 seconds | `agent.turn.max-yields` (0 turns it off), `agent.turn.yield-delay` |
| Whose reply is ended when the user writes again before it is there | A main agent's | `agent.turn.supersede-replies`: `main`, `all` or `none` |
| Replies in a row that are ended in one conversation, before one is finished whatever comes | 5 | `agent.turn.max-superseded` |
| Messages of the user that one turn answers | 50; what waits beyond that is the next turn's | `agent.turn.max-messages` |
| Turns that may fail on a message of the user before it is given up | 2; until then it is answered with the next message, or with a retry | `agent.turn.max-failures` |
| Notifications in 24 hours for a user who wants it quiet | 5, not counting what came of work they asked for | `agent.notify.quiet-per-user-per-day` |

Workers have a lane of their own so that a worker's long turn never holds up what wakes the main
agent, and the main agent's turns never wait for a free slot behind workers.

### Side by side, and one at a time

The work is spread over many sessions; only the main agent's own line takes turns.

| What | Where it runs | How much at once |
| --- | --- | --- |
| The main agent | One session per conversation, on the conversation's line | One turn at a time: a session has one context. Its turns are short, because what takes long is a worker's |
| The worker of a task | A session of its own per task, on the task's line, in the Inbox's lane `batch` | Four of one user's workers at once, unless `inbox.lanes.batch.cap` says otherwise; workers of different users do not wait for each other |
| The service | Instances without state of their own, which claim runs from the Inbox | 8 turns per instance at once, and more with more instances. Two of the eight take only what users wait for, so that workers' turns, which may take many minutes, never hold every place |

A user who writes must not wait behind a turn of the main agent in the background. Three things see
to that.

1. **The user goes first.** The Inbox hands out a user's message before anything of the background
   that waits for the same line.
2. **A turn in the background gives way.** When the user writes while such a turn holds the line,
   the turn is put aside: its session is stopped, its run is suspended in the Inbox for a few
   seconds, and the user is answered. Then the turn starts over in the same session. What it had
   already done, a notification or a task, is on record under its run and is not done twice.
3. **The user's turn brings the news.** It is given what the tasks have for the main agent, so a
   turn that gave way for a worker's report has nothing left to do when it comes back, and ends
   without the model.

A turn gives way twice at most, and only to a message of the last two minutes, so that a user who
keeps writing cannot keep the main agent from its work for good.

### When the user writes again

People write the way they talk: a sentence, then the rest of it, then a correction. An agent that
answers each message by itself answers the first before it knows what the user means, and the user
then reads an answer to half of it. So the main agent answers the latest state of what the user
wrote, not message by message.

```mermaid
sequenceDiagram
    participant U as User
    participant S as Agent service
    participant M as Main agent's session
    U->>S: "book a table"
    S->>M: turn 1: "book a table"
    U->>S: "for four, at seven"
    S->>M: interrupt
    Note over S: turn 1 ends as superseded:<br/>its reply is dropped,<br/>its message waits again
    S->>M: turn 2: a note of what happened,<br/>"book a table", "for four, at seven"
    M->>S: one answer to both
    S->>U: the reply
```

1. **A turn answers everything that waits.** A message of the user waits until a turn takes it. A
   turn takes all that wait in its conversation, whichever run of the Inbox announced them, and
   goes on taking until its input is sent to the session. The run of a message that another turn
   has answered finds nothing left and ends without the model.
2. **A reply that the user overtakes is ended.** When the user writes again after that and before
   the answer is there, the session is stopped, what the agent had written of its answer is
   dropped, and the turn gives its messages back. The turn of the new message is given all of them,
   and is told first what happened: that its answer was not shown, and that what it did stands.
3. **What was done stands.** A task that the ended turn delegated, a question it asked, a setting it
   changed: none of it is undone, and the agent is told not to do it again. News of its tasks that
   the ended turn had read is given to the next turn once more, because the reply that would have
   told the user of it was dropped.

The service looks for a new message while it reads the session, and once more in the transaction
that stores the reply, under the lock that every message of the user takes. A reply that reaches the
user was therefore written knowing everything they had written by then.

Four things bound it. Five replies in a row are ended in one conversation at most; the one after
them is finished whatever comes, so that a user who keeps writing gets an answer. A reply that the
user stops is not answered later: a stop is a stop. Workers are not touched: what takes long is
theirs, which is why ending the main agent's own reply costs little. And an agent without workers
finishes its reply as before, because its long work happens in the turn itself; the new message is
answered after it. `agent.turn.supersede-replies` changes that for all agents, or turns it off.

A client sees all of it in how the conversation stands: `answering` while the first answer is under
way, `waiting` when it is ended, and `answering` again for the answer to everything. What the agent
had seen stays seen ([how a conversation stands](agent-api.md#how-a-conversation-stands)).

## Why this, and what would show it wrong

This section records the judgement behind the decision, so that it can be checked later. The
percentages are estimates of the author, made in November 2026 for the following six months.

| Judgement | Confidence | What it rests on | What would show it wrong |
| --- | --- | --- | --- |
| Workers belong on lines of the Inbox, not on threads of the main session | 80% | The platform's documentation of its multi-agent sessions, read in November 2026: threads share the session's resources, and a client cannot post into one | The platform gives threads resources of their own and lets clients post into them; or most tasks turn out to need a shared working directory |
| One session for everything about a user is affordable | 70% | A turn of the main agent that only sorts and delegates is short; long work is the workers'; a turn in the background gives way to the user | Turns in the background are put aside so often that they start over again and again; the input tokens of the main agent's turns grow with every event |
| The platform's threads are the right tool inside a worker | 65% | They start without a new session and share files, which is what several steps of one task need | The official SDK does not carry them, or their cost per thread is close to a session's |
| The main agent should hear of the application's work for a worker at once, not at the report | 75% | The user may ask about it at any moment, and only the main agent knows what the user said | Nearly all of the turns it costs end with nothing done, or the cost of them is what applications complain about |
| `proactive` is the level to start with | 60% | An assistant has to show what it can do before a user can say how much of it they want, and tokens are not what limits a product at first | Turning it down is the first thing most users do, or applications set a lower default for everybody |
| A reply that the user overtakes should be dropped and written anew, not finished | 70% | An answer to half of what the user meant has to be read, and then corrected; the main agent's turns are short, so little is thrown away | Most ended replies were nearly finished and the new message did not change them; or users wait noticeably longer for an answer than before |
| Confirmation belongs to the task, and standing authorisation to the role | 85% | A role is what the application bounds with tools and approvals, so it can be authorised without knowing the task | Users ask to authorise by kind of event or up to an amount instead, or want a plan to confirm and not a summary |

The strongest argument against the decision is cost and delay. A main agent that hears everything
runs a turn for everything, including what it then decides to ignore, and its line runs one turn at a
time, so that a turn in the background has to be put aside and started over when the user writes. Anthropic
[reports](https://www.anthropic.com/engineering/multi-agent-research-system) that its own multi-agent
research system used about 15 times the tokens of a chat. The answer built here is
structural, not complete: turns of the main agent are kept short by delegating, events that arrive
together become one turn, and how often the main agent is woken for what only says how a task
stands is the user's, or the application's, to turn down.

What to measure once the service runs with a model. Every turn records what it was and what it
used, and `GET /v1/stats` returns the numbers for an application or a user
([Agent API](agent-api.md#statistics)):

- How long a user's message waits behind a turn in the background on the same line, at the 95th
  percentile, and how often a turn gives way and starts over.
- How often a reply is ended because the user wrote again, how long the user then waits for the
  answer, and how often the limit of replies ended in a row is reached.
- The input tokens of the main agent's turns per user and day, and how many of those turns end
  without a message or a task.
- How many tasks end with a failure note, and how many are closed by the user.
- How many proposed tasks users confirm, decline and let expire, by role.

## What is not built

- The third tier: several agents under one task, in the platform's threads inside a worker's
  session.
- Writing to a worker directly as the user. The user talks to the main agent, which passes it on.
- Taking a new message into a reply that is under way. The platform does not take a message into a
  turn that runs, so the reply is ended and written anew, which costs the work of the ended turn.
- A worker does not have the main agent's memory of the user. What it needs to know is written into
  the task.
- A plan to confirm. The user confirms the main agent's summary of a task; the worker does not draft
  a plan for them first.
- Authorisations narrower than a role, for example by kind of event or up to an amount.
- An agent that is not a main agent still waits for an approval in its turn, and the user's next
  message ends the wait; see [Calls that wait for an approval](#calls-that-wait-for-an-approval).
- A follow-up that an agent set for itself on a subject's line, before a main agent served the
  conversation, still runs there. Follow-ups are few and run out by themselves.
- A worker that waits for an approval, and a call that a main agent hands over, have not run against
  the real service: they need an MCP server that the platform can reach. The rest of this document has, with a model; see
  [Testing](testing.md#against-the-real-service).
