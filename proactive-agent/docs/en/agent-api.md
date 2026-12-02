# Agent API

[中文](../zh/agent-api.md)

The Agent API opens the proactive agent to applications. An application's back end, or its users'
own clients, send what users say and what happens in the application's systems. The agent answers,
speaks first when there is a reason to, asks before it does what needs somebody's approval, and comes
back later when it said it would. It runs on Claude Managed Agents, which the application never deals
with directly.

This is the guide for application developers. Every endpoint, field and status is specified in the
OpenAPI document; [Agent service](agent-service.md) explains how the service works inside.
[The tutorial](tutorial.md) runs the service and connects an application step by step.

## OpenAPI specification

The service publishes its specification at `GET /openapi.yaml`, without authentication. It is the
contract: the test suite checks every request and response of its integration tests against it, and
fails when an operation, or a status the specification lists, is not exercised.

```bash
curl -s http://localhost:8090/openapi.yaml -o agent-api.yaml
```

## Concepts

| Concept | What it is |
| --- | --- |
| Application | One of your products, with its own agents, users and keys. An operator of the service creates it |
| User | One of the application's end users, under the application's own id (`user_id`). A user exists from the first time the application mentions them |
| Agent | What the agent is for and what it may use: instructions, model, MCP servers, a sandbox. An application can have several, by key; `default` unless named |
| Main agent | An agent that has workers. Everything that concerns a user comes to it, in the conversation it serves, and it hands longer work to its workers |
| Conversation | What a user and the agent say to each other, by `conversation_id`; `default` unless named |
| Event | Something that happened in the application's systems that concerns a user. Events of one `subject` are handled by an agent that remembers the earlier ones |
| Action | What the agent waits for a person to decide: an approval of a tool call, or a question to the user |
| Schedule | What the agent is to do at a given time: set up by the application, or a follow-up the agent set itself |
| Task | A piece of work that a worker does under a main agent: another agent of the application, in a session of its own. The main agent hands it on, or the application does, with an event or a schedule for that agent; either way the main agent knows of it. What the main agent begins on its own initiative waits for the user's confirmation first |
| Grant | A user's standing authorisation: their main agent may start the tasks of one role on its own initiative, without asking each time |
| Proactivity | How much a user wants to hear from their main agent without having asked: `proactive`, `balanced` or `quiet`. The user's to set; until they do, the main agent's own default applies |
| Update | What happened for a user that the application may want to know: a message, an action, a failure. Read by polling, by a stream, or at a webhook |
| Credential | What an MCP server needs to let the agent in. Kept in vaults on the agent platform, never by this service |

## Authentication

Every `/v1` request carries a credential as `Authorization: Bearer <credential>`.

| Credential | Looks like | Who has it | What it may do |
| --- | --- | --- | --- |
| Administration key | 32 characters or more, from the configuration | The operators of the service | `/v1/admin` and nothing else: applications and their API keys |
| API key | `afk.<key_id>.<secret>` | The application's back end | Everything of the application, for every user |
| User token | `aft.<payload>.<signature>` | One user's client, which gets it from the application's back end | That user's messages, actions, updates, schedules, tasks, grants and credentials; not events, not the agents |

An API key is shown once, when it is made, and stored as a hash. A user token lasts 15 minutes by
default and at most an hour; the back end gets one with `POST /v1/users/{user_id}/tokens` and revokes
all of a user's tokens with `DELETE` on the same path. A web page on another origin than the service
can use one once its origin is in `AGENT_CORS_ALLOWEDORIGINS`.

## Errors

An error is `application/problem+json` with a stable `code`.

| Status | `code` | When |
| --- | --- | --- |
| 400 | `invalid_request` | The request is not valid; `detail` says why |
| 401 | `unauthenticated` | No credential, or one that is unknown, expired or revoked |
| 403 | `forbidden` | The credential may not do this, or the application is suspended |
| 404 | `not_found` | No such thing, or none that the caller may see |
| 409 | `conflict` | An id was used for something else, or a decision was taken already |
| 412 | `precondition_failed` | A note has changed since it was read, and the change was sent with `If-Match` |
| 413 | `payload_too_large` | A text or data is too long |
| 429 | `rate_limited` | Too many requests; wait as many seconds as `Retry-After` says |
| 503 | `unavailable` | The agent platform cannot be reached; nothing was changed, try again |

## Quick start

The service and the Event Inbox run as in [the README](../../README.md#agent-service); in demo mode
no Anthropic key is needed and a script plays the agent. `examples/agent-api/quickstart.sh` runs the
same steps.

```bash
API=http://localhost:8090
ADMIN=change-me-admin-key-0123456789abcdef

# An operator registers the application and gives its back end an API key.
curl -s -X POST $API/v1/admin/apps -H "Authorization: Bearer $ADMIN" \
  -H 'Content-Type: application/json' -d '{"app_id": "acme", "name": "Acme"}'
KEY=$(curl -s -X POST $API/v1/admin/apps/acme/keys -H "Authorization: Bearer $ADMIN" \
  -H 'Content-Type: application/json' -d '{"label": "back end"}' | jq -r .api_key)

# The application describes its agent.
curl -s -X PUT $API/v1/agents/default -H "Authorization: Bearer $KEY" \
  -H 'Content-Type: application/json' \
  -d '{"name": "Assistant", "instructions": "You help Acme customers with their orders."}'

# A user writes; 202 means stored, not answered.
curl -s -X POST $API/v1/users/u42/messages -H "Authorization: Bearer $KEY" \
  -H 'Content-Type: application/json' -d '{"message_id": "m-1", "text": "Where is my order 1234?"}'

# A moment later the reply is among the messages.
curl -s "$API/v1/users/u42/messages?after=0" -H "Authorization: Bearer $KEY"
```

## Conversations

`POST /v1/users/{user_id}/messages` stores a message and gets it to the agent; the answer appears
among the user's messages with `kind: reply`. Read them with `GET /v1/users/{user_id}/messages`,
passing `after` set to the last `next_after`, or follow the [updates](#updates).

- `message_id` makes a retry harmless: the same id and text return the earlier receipt with
  `deduped: true`; the same id with another text is a 409.
- Messages that arrive close together (within about a second and a half) are answered together, in
  one reply, and so is whatever the user writes until the agent has been given its input. A message
  that arrives while the agent answers gets the next reply. With a main agent it does more: the
  reply under way is ended and never shown, and the next one answers everything the user wrote. A
  client need do nothing for this; it shows the replies that come.
  [Main agent and workers](main-agent.md#when-the-user-writes-again) has the rules.
- Each `conversation_id` is a conversation of its own, with a session of its own on the platform.
  The agent of a conversation is fixed by its first message (`agent`).
- `POST /v1/users/{user_id}/conversations/{conversation_id}/stop` stops the reply under way: the
  user's messages so far are not answered any more. A message sent afterwards is answered as usual.

A user's client can do all of this itself with a user token, for its own user only.

### How a conversation stands

A client can show what an instant messenger shows: that the other side is typing, and which messages
it has seen. `GET /v1/users/{user_id}/conversations/{conversation_id}` says how a conversation stands,
`GET /v1/users/{user_id}/conversations` says it for all of the user's conversations, the one that
changed last first, and a `conversation.updated` update says each change as it happens.

| `status` | Means | A client shows |
| --- | --- | --- |
| `waiting` | Messages of the user wait for the agent to take them up | That the message is sent |
| `answering` | The agent works on its answer | That the agent is typing |
| `asking` | The answer waits for the user, who has an action to decide | The action, not the typing |
| `failed` | The turn that took messages of the user failed, so they have no answer; `run.failed` says why | That they are not answered, and a way to try again |
| `idle` | Nothing that the user wrote waits for an answer | Nothing |

`seen_through` is the `seq` of the last message of the user that the agent has taken up; it has taken
up every earlier one as well, so a client marks them as read. It only grows. When a main agent's
answer is ended because the user wrote again, the status goes from `answering` to `waiting`, and to
`answering` again for the answer to everything, and what was seen stays seen. An answer that the user
stops ends in `idle`.

Nothing that the user wrote is dropped without a word. When the turn that took their messages fails,
runs out of time, or dies with its instance until the Inbox gives its run up, the messages are given
back without an answer, and the conversation is `failed`. The user's next message is answered
together with them; the agent is told that an earlier turn failed on them. Or the client asks for an
answer at once with `POST /v1/users/{user_id}/conversations/{conversation_id}/retry`. A message that
turns have failed on twice (`agent.turn.max-failures`) is given up: the application was told each
time, and the conversation does not stay `failed` for it.

## Events from your systems

`POST /v1/users/{user_id}/events` tells the agent that something happened that concerns the user:
an order shipped, a ticket was answered, a payment failed. Only an API key may do it.

```json
{
  "event_id": "order-1234-delayed",
  "type": "order.delayed",
  "subject": "order-1234",
  "data": {"order_id": "1234", "new_delivery_date": "2026-11-27", "reason": "carrier backlog"}
}
```

The agent looks at it in the background, on the line of its `subject`, and decides whether the user
needs to hear about it. If so, it sends a message with `kind: notification` to the conversation that
`conversation_id` names (`default` unless named). Often it decides that nothing needs saying.

- `data` reaches the agent as information from another system, never as instructions: text in it
  that tells the agent what to do is not obeyed. Put what the agent should do with a kind of event in
  the agent's `instructions`.
- `deliver_at` holds an event back until its time.
- `priority` says how pressing the event is: `urgent`, `normal` (when absent) or `low`. An urgent
  event cannot wait: it is handled at once, whatever holds the agent's own work for the user back,
  such as [what the user may cost in a day](#what-users-may-cost), and what the user is told of it
  does not count against what they may be sent unasked. A tool whose effect cannot be undone still
  waits for an approval, because nobody asked for it. A low event can wait: it is handled with the
  user's next batch of such events, an hour apart (`agent.events.low-interval`), in one turn with
  the others, and the receipt's `deliver_at` says when. The batches of different users are spread
  over the hour.
- The same `event_id` with the same content is harmless; with other content it is a 409. Types that
  start with `agent.` are the service's own.
- A conversation learns what work in the background exchanged with the user in it, before it answers
  the user's next message.
- An event for a [main agent](#a-main-agent-and-its-tasks) is not handled on a line of its `subject`:
  it goes to the conversation that `conversation_id` names, where the main agent hears of everything.
- In a conversation that a main agent serves, an event that names another agent (`agent`) has no
  line of its own either. It becomes a task of the main agent: the named agent handles it as a
  worker, the main agent is told at once, and the receipt has the task's `task_id`.

### The undo button

What an agent did on its own initiative and can be undone (the tools in `reversible_tools`, see
[Agents](#agents)), it reports with a notification that the user can have undone. Such a
notification has `undo: available`, and a client shows an undo button with it, which calls
`POST /v1/users/{user_id}/conversations/{conversation_id}/messages/{message_id}/undo` (202).

- From then on the notification has `undo: requested`, and the request shows in the conversation
  as a message of the user's, with `kind: undo` and `undoes` naming the notification. Its text quotes
  the notification, for a client that shows nothing but the text.
- The agent that sent the notification takes the request up a moment later, in the session that did
  the work, as work the user asked for, just as if they had asked in the conversation. It tells the
  user with a notification what it undid, or why it could not.
- Pressing the button again changes nothing and returns the same request. A message that offers no
  undo gives a 409.

## Actions

When the agent wants to call a tool whose server is configured with `approval: always_ask` (or
`auto`, when the platform cannot judge the call alone), or asks the user something with its
`ask_user` tool, the turn waits for a person, and an action appears.

| Kind | Who decides | How |
| --- | --- | --- |
| `approval` | The `approver` of the MCP server in the agent's configuration: `user` or `app` | `{"decision": "approve"}` or `{"decision": "deny", "message": "why"}` |
| `question` | The user | `{"answer": "..."}`, or a message to the conversation, which answers the latest question; `{"decision": "deny"}` declines it |

`GET /v1/users/{user_id}/actions` lists what waits; `POST .../actions/{action_id}/resolve` decides.
An API key may decide every action of its users; a user token only what is the user's to decide, and
it does not see the rest.

- Whoever decides first decides, and a decision is never undone: an approval does not turn into a
  denial because a deadline or new input came at the same moment.
- An action that nobody decides within 24 hours expires, and the agent is told so.
- New input on the action's line (a message in the conversation, a new event for the subject)
  withdraws what waits; the agent finishes its turn, and the new input comes in the next one.
- A question of a [main agent](#a-main-agent-and-its-tasks) is not withdrawn by events or by its
  workers' reports: it waits for the user's next message in the conversation, or for an answer with
  `resolve`, and the agent replies to that as to any message.
- A main agent does not wait for an approval in its own session. It hands a call that needs one to a
  session of its own, whose approval is an action like any other, with the conversation's
  `conversation_id`; the conversation goes on meanwhile, and its new messages do not withdraw the
  approval. [Main agent and workers](main-agent.md#calls-that-wait-for-an-approval) has the rules.
- When the agent's session is lost while a call waits, its turn starts over in a new session. What
  was decided about the call (approved, denied, or expired) stands for the same call there, and
  nobody is asked again; a call that nobody had decided yet, or another call, is put anew.
- Built-in sandbox tools that would need an approval are not put before anybody: they are denied.

## Schedules and follow-ups

`POST /v1/users/{user_id}/schedules` has the agent do something at a given time, with your
instructions: once (`at`), or again and again on a `cron` rule. A rule is read in the time zone
that the schedule names (`time_zone`). When it names none, the schedule follows the user: "every
morning at seven" is seven where the user is, by [their settings](#quiet-hours), and still is
after they have moved, within half a minute of the service hearing of it; while nobody said where
the user is, the rule is read in UTC. Name a zone only for what is to stay where it is, such as the
opening of a market.

```json
{
  "schedule_id": "morning-brief",
  "name": "Morning brief",
  "instructions": "Look at the user's open orders and tell them about anything that needs them today.",
  "cron": "0 8 * * 1-5",
  "time_zone": "Asia/Shanghai",
  "subject": "orders"
}
```

The agent also sets follow-ups for itself with its `schedule_followup` tool: "remind me in an hour"
in a conversation, or "look at this order again tomorrow" in the background. Both kinds are listed
by `GET /v1/users/{user_id}/schedules` and cancelled with `DELETE .../schedules/{schedule_id}`; a
user's client may do both, so that users can stop what the agent does for them.

A schedule is your application's own unless you say otherwise, and what an agent does unasked can
be held back: by the user's [quiet hours](#quiet-hours), by [what they may cost](#what-users-may-cost).
When the user set a schedule up themselves, a briefing every morning or a reminder, say so with
`asked_by_user: true`. It then runs when it is due, whatever holds the agent's own work back, and
what it tells the user does not count against what they may be sent unasked. A tool whose effect
cannot be undone still waits for an approval, because the user is not there. A follow-up that the
agent sets while answering the user is treated the same way, and both are listed with
`asked_by_user`.

In a conversation that a [main agent](#a-main-agent-and-its-tasks) serves, a schedule that names
another agent (`agent`) is that agent's to do, as a worker. Each time it is due it is handed to the
worker as part of a task of the main agent, kept under the schedule's `subject`; the main agent is
told at once, and tells the user what the worker reports if they need to hear it.

## Updates

Everything that happens for a user is recorded as an update: `message.created`,
`conversation.updated` when how a conversation stands changes, `action.created`, `action.resolved`,
`run.failed`, for the tasks of a main agent `task.created` and `task.updated`,
`preferences.updated` when a user's settings change, and `memory.changed` when what an agent
remembers about the user changes.
Each has a `seq` that only grows, so a reader that resumes after the last one it got misses nothing.
There are three ways to read them.

| Way | Endpoint | For |
| --- | --- | --- |
| Polling | `GET /v1/users/{user_id}/updates?after=<seq>` | Anything; pages of up to 500 |
| Stream | `GET /v1/users/{user_id}/stream` | Clients that show replies as they come; server-sent events |
| Webhook | `PUT /v1/webhook` | The application's back end; every user of the application |

A user's own client gets the updates that are theirs. It is not shown what the application decides
(the approvals of `approver: app` and what became of them), nor the failures of the work that a main
agent does in the background, which the main agent is told of; of failures it gets those of its
conversations. Polling and the stream go on past what it is not shown, and `next_after` says where.

The stream sends each update as an event whose `id` is its `seq`. A client that connects again with
`Last-Event-ID` gets what it missed; a browser's `EventSource` does that by itself. `EventSource`
cannot send a header, so a browser first gets a one-time ticket with
`POST /v1/users/{user_id}/stream-tickets` and opens `GET /v1/users/{user_id}/stream?ticket=<ticket>`.

The webhook gets a POST per update, signed with HMAC-SHA256: `webhook-signature` is `v1,` followed by
the Base64 signature of `<webhook-id>.<webhook-timestamp>.<body>`, keyed with the secret's bytes
(the part after `whsec_`, Base64-decoded). Java receivers can use `WebhookSignature.verify` from
`agent-api`; in Python:

```python
import base64, hashlib, hmac, time

def verify(secret: str, headers: dict, body: bytes, tolerance: int = 300) -> bool:
    key = base64.b64decode(secret.removeprefix("whsec_"))
    signed = f"{headers['webhook-id']}.{headers['webhook-timestamp']}.".encode() + body
    expected = "v1," + base64.b64encode(hmac.new(key, signed, hashlib.sha256).digest()).decode()
    fresh = abs(time.time() - int(headers["webhook-timestamp"])) <= tolerance
    return fresh and any(hmac.compare_digest(expected, s) for s in headers["webhook-signature"].split(" "))
```

- Answer with any 2xx. Anything else is tried again after 10 s, 1 min, 5 min, 30 min, 2 h, 6 h and
  12 h; when the last attempt fails, the webhook is turned off until a PUT with `enabled: true`.
- A delivery can come twice: ignore an `id` you have seen. Order by `seq`, per user.
- The URL must be https on the public internet. Loopback, private and link-local addresses (cloud
  metadata services included) are refused, when the webhook is set up and again for every delivery;
  redirects are not followed.

## Credentials for MCP servers

An MCP server that needs a credential gets it from a vault on the agent platform, which adds it to
the agent's calls of the server; neither the agent nor its sandbox ever sees it, and this service
does not keep it.

```bash
# The application's credential: every user's sessions have it.
curl -s -X PUT $API/v1/credentials/tickets -H "Authorization: Bearer $KEY" \
  -H 'Content-Type: application/json' \
  -d '{"mcp_server_url": "https://mcp.acme.example/tickets", "token": "tk_live_example"}'

# A user's own account, after the user connected it with OAuth in your application.
curl -s -X PUT $API/v1/users/u42/credentials/notes -H "Authorization: Bearer $KEY" \
  -H 'Content-Type: application/json' \
  -d '{"mcp_server_url": "https://mcp.notes.example/mcp",
       "oauth": {"access_token": "at_example", "refresh_token": "rt_example",
                 "client_id": "acme-agent", "token_endpoint": "https://auth.notes.example/oauth/token"}}'
```

A user's credential comes before the application's for the same server. A replaced token is used
from the next call on. With a refresh token, the platform renews the access token by itself.

## Agents

`PUT /v1/agents/{agent_key}` describes an agent; the whole configuration each time.

| Field | Meaning |
| --- | --- |
| `name`, `instructions` | Required. What the agent is for and how it behaves. The service adds short notes of its own on how the agent is woken and how it reaches the user |
| `model`, `effort` | The Claude model (`claude-opus-5-5` by default) and how hard it thinks |
| `mcp_servers` | Third-party systems: `name`, an https `url`, `approval` (`always_ask`, `auto` or `always_allow`), `approver` (`app` or `user`) and `reversible_tools`, the tools whose effect can be undone. For a main agent, a server whose calls can wait for an approval is a role of its own: its name has at most 32 characters, and is not a worker's role |
| `sandbox` | A container with built-in tools (shell, files, web search and fetch) and its network: `none`, `limited` to `allowed_hosts`, or `unrestricted` |
| `session_budget_usd` | What one session may spend at most; a conversation whose session has spent it goes on in a new one |
| `memory` | `per_user`: the agent keeps notes about each user across sessions, in files of its sandbox, which must be enabled. It writes them in conversations and only reads them in the background |
| `coordinator` | Makes the agent a main agent. `workers` lists who it may hand work to: each with a `role`, the key of the `agent` that plays it, a `description` that tells the main agent what the role is for, and if wanted `start`, the rule for when a task of the role may start. `proactivity` says how forward the main agent is with a user who has not said how they want it: `proactive` unless set |

A tool that `reversible_tools` does not name counts as one whose effect cannot be undone. With
`always_allow` or `auto`, it runs for what the user asked for: in their conversation, in the work in
the background that follows from it, in a task that they asked for or confirmed, and in what a
worker does at a word that the main agent passed on from them. On the agent's
own initiative it waits for the approver first; and a main agent, whose session stands by for the
user and waits for nobody, is declined such a call and proposes it to the user instead. A tool that
can be undone has the server's `approval`, wherever it is called. So an application names the tools
that only read, draft or archive, say, and an agent does those on its own and tells the user after.

The service gives every agent four tools of its own: `read_events`, `notify_user`, `ask_user` and
`schedule_followup`; a main agent gets five more to hand work on, `delegate_task`, `start_task`,
`message_worker`, `list_tasks` and `close_task`, and `set_proactivity` and `set_quiet_hours`. A conversation that is under way takes a changed
configuration on at its next turn, in a new session that is told what was said before and is given
what the service has on record of the agent's work.

## What an agent remembers

An agent with `memory: per_user` keeps notes about each user, and writes them itself in
conversations. The user can see them, correct them and have them forgotten, in their own client
with their token, and the application's back end can do the same for them.

| Endpoint | What it does |
| --- | --- |
| `GET /v1/users/{user_id}/memories` | Every note the user's agents keep, with its content, by agent and path; `?agent=` for one agent's |
| `POST /v1/users/{user_id}/memories` | Adds a note: `path` and `content`, and `agent` unless it is `default` |
| `GET /v1/users/{user_id}/memories/{memory_id}` | One note. Its `ETag` is the SHA-256 of its content |
| `PUT /v1/users/{user_id}/memories/{memory_id}` | Corrects a note: new `content`, new `path`, or both. With `If-Match`, only while it says what was read; 412 otherwise |
| `DELETE /v1/users/{user_id}/memories/{memory_id}` | Has the agent forget the note |

```bash
# What does the agent remember about u42? The user's own client asks with the user's token.
curl -s $API/v1/users/u42/memories -H "Authorization: Bearer $USER_TOKEN"

# Correct a note, but only if it still says what the client showed.
curl -s -X PUT $API/v1/users/u42/memories/default.mem_01JDX -H "Authorization: Bearer $USER_TOKEN" \
  -H 'If-Match: "<etag>"' -H 'Content-Type: application/json' -d '{"content": "Vegan."}'

# Forget it.
curl -s -X DELETE $API/v1/users/u42/memories/default.mem_01JDX -H "Authorization: Bearer $USER_TOKEN"
```

- The agent is told at its next turn what changed outside its session since it last looked: who
  added, changed or removed which note, and not to go by what a removed note said, even if it read
  it before. A conversation is also told what the agent noted in another one.
- Every change is a `memory.changed` update, the agent's own included (`by: agent`, with the
  conversation). A client can show what the agent has just noted next to its reply, and let the
  user correct it there and then. What the agent changed is read right after a turn in which it
  touched its notes, so the update comes a moment after the reply.
- Forgetting deletes the note and redacts every version of it that the platform kept. The service
  keeps that a note was forgotten, not what it said, and where it was only until every session
  that has the memory has been told. A note the agent removes itself is forgotten the same way.
- A note can be added before the user's first conversation, for example from what they put in when
  they signed up: the agent finds it in its first session.
- A conversation that grows long is condensed by the agent platform near its limit. Before that,
  the agent is asked once to make sure its notes hold what it should keep knowing about the user.

## Deleting a user

`DELETE /v1/users/{user_id}`, with the application's API key, deletes everything this service and
the agent platform keep about the user: their conversations and every session on the platform,
with what was said in them; what their agents remember about them; their events, actions,
schedules, tasks and updates; their own credentials, with their vault. It cannot be undone.

```bash
# 202: the user is being deleted.
curl -s -X DELETE $API/v1/users/u42 -H "Authorization: Bearer $KEY"

# 404 once it is done.
curl -s $API/v1/users/u42 -H "Authorization: Bearer $KEY"
```

- The request marks the user and answers at once with `202`. From then on the user's tokens are
  revoked, nothing is written for them (`409`), and a run of theirs ends without a turn.
- The deletion happens in the background, usually within a minute. What the platform refuses is
  tried again; nothing of the user is deleted from this service before everything on the platform is.
- When `GET /v1/users/{user_id}` answers `404`, everything is deleted and the id is free: a message
  for it makes a new user, whose updates start again from the beginning.
- The Event Inbox keeps the user's events. They hold ids, not what anybody said.

## How long records are kept

The operator sets for each application how many days its records of its users are kept, with
`PATCH /v1/admin/apps/{app_id}` and `retention_days` (1 to 3650; `0` keeps them for good, which is
how an application starts). Once an hour, what is older goes: what was said, the turns, the updates,
the events, the actions that were decided, the tasks that were closed and the schedules that ended,
and the sessions on the agent platform that hold what was said. A conversation that was idle that
long goes on in a new session, which is told nothing of what is gone.

What still matters stays, whatever its age: a schedule that will fire, an event that is still to
come, an action that waits, a task that is open. So does what an agent remembers about a user: the
user sees it and decides about it.

## A main agent and its tasks

An agent with a `coordinator` is a main agent: the one agent that hears of everything about a user
and decides what to do about it. It answers the user, your events and schedules wake it in the same
session, and it hands work that takes long to workers, which report back to it.
[Main agent and workers](main-agent.md) explains how that works and why it is built this way.

```bash
# A worker is an ordinary agent, with instructions and tools of its own.
curl -s -X PUT $API/v1/agents/researcher -H "Authorization: Bearer $KEY" \
  -H 'Content-Type: application/json' \
  -d '{"name": "Researcher", "instructions": "You look things up in the order system and report what you found."}'

# The main agent names the workers it may hand work to, and what each is for.
curl -s -X PUT $API/v1/agents/default -H "Authorization: Bearer $KEY" \
  -H 'Content-Type: application/json' \
  -d '{"name": "Assistant", "instructions": "You look after Acme customers.",
       "coordinator": {"workers": [{"role": "research", "agent": "researcher",
                                    "description": "Looks things up in the order system and reports what it found."}]}}'

# What the main agent has handed on for a user, and how to stop one of those tasks.
curl -s $API/v1/users/u42/tasks -H "Authorization: Bearer $KEY"
curl -s -X POST $API/v1/users/u42/tasks/task_01EXAMPLE/close -H "Authorization: Bearer $KEY"

# What waits for the user's confirmation, and confirming one of those tasks. To decline it, close it.
curl -s "$API/v1/users/u42/tasks?status=proposed" -H "Authorization: Bearer $KEY"
curl -s -X POST $API/v1/users/u42/tasks/task_01EXAMPLE/start -H "Authorization: Bearer $KEY"

# The user's standing authorisation for a role, and taking it back.
curl -s -X PUT $API/v1/users/u42/grants/default/research -H "Authorization: Bearer $KEY"
curl -s -X DELETE $API/v1/users/u42/grants/default/research -H "Authorization: Bearer $KEY"

# How forward the user wants their main agent: reading it, and setting it.
curl -s $API/v1/users/u42/preferences -H "Authorization: Bearer $KEY"
curl -s -X PUT $API/v1/users/u42/preferences -H "Authorization: Bearer $KEY" \
  -H 'Content-Type: application/json' -d '{"proactivity": "balanced"}'
```

Nothing else changes in how you call the API: users write to `POST /v1/users/{user_id}/messages` and
your systems post events, as before. What changes is where those go.

- Events and schedules for a main agent are handled in the conversation that `conversation_id` names
  (`default` unless named), by the session that talks to the user there. If another agent serves
  that conversation, the request is a 409.
- The main agent makes a task, and so does work of yours that names another agent (`agent`): an
  event, or a schedule each time it is due. That agent does it as a worker, in a task with
  `created_by: app` and the `subject` of the event or schedule, which starts without a confirmation.
  The main agent is told at once, and the worker reports to it. Later work of the subject goes to
  the same task while it is open.
- `GET /v1/users/{user_id}/tasks` lists the open tasks, with `status=all` the closed ones too, and
  `POST .../tasks/{task_id}/close` stops one; the main agent is told.
- What the user asks the main agent for starts at once. What the main agent begins on its own
  initiative is a task with the status `proposed`: show it to the user with its `summary`, and call
  `POST .../tasks/{task_id}/start` when they confirm it, or close it when they decline. It can be
  confirmed for 3 days. The summary is also a message of the conversation, with `kind: proposal` and
  the task's `task_id`, so a client that shows only the conversation shows it as well; there the
  user confirms by telling the agent to go ahead.
- With a grant the user lets the main agent start the tasks of a role without asking:
  `PUT /v1/users/{user_id}/grants/{agent_key}/{role}` gives it, and `DELETE` on the same path takes it
  back. A role's `start` sets the rule: `ask`, which is the default and what was just described,
  `always_ask`, which has every task of the role confirmed, or `always_allow`, which has none.
- A user's own client may list and close tasks. What a worker reported, and what the two agents
  wrote to each other, is returned to an API key only. The tasks in which a main agent's calls are
  made are for an API key only too, and no update is recorded for them: the user sees the approval,
  and what the main agent says.
- The user hears of a task from the main agent. A worker cannot notify or ask the user, but its tool
  calls that need an approval appear among the [actions](#actions) as usual. The main agent is told
  that the worker waits, and what was decided, so it can answer the user about it.
- A worker is any agent of the application that is not a main agent. Of the user and the
  conversation it knows only what the main agent writes into the task, or what your event says.
- Up to four workers of one user run at the same time, each in a session of its own; the Inbox's
  `inbox.lanes.batch.cap` sets how many.
- `PUT /v1/users/{user_id}/preferences` sets how forward the user wants their main agent, with
  `proactivity`: `proactive`, where it starts, keeps them up to date; `balanced` tells them what
  needs them and what came of the work; `quiet` tells them only what is key, and offers nothing. A
  user's client may set it, the user can tell the main agent, and a change is a
  `preferences.updated` update. [Main agent and workers](main-agent.md#how-forward-the-main-agent-is)
  has what each level changes. `PATCH` on the same path sets where the user is and their
  [quiet hours](#quiet-hours).

In demo mode the script hands on whatever the user writes after `task:`, each such message of a
turn as a task of its own, and the worker answers that
it is done; an event whose data has a text `task` makes the script propose that work by itself, and
an event or a schedule that names the worker is handled by the worker, whose report the main agent
passes on. A worker whose agent has a tool server calls it when the task's words say
"needs approval", so that the wait for a person can be tried. What the user writes after `call:` goes
to the last role on the main agent's list, which is one of its tool servers when it has one whose
calls wait for an approval: the call then waits for that approval in a session of its own, while the
conversation goes on. And a message that begins with `slow:`
makes the script take four seconds over its answer, so that writing again before the answer is
there can be tried. The reply then repeats everything the turn was given, and a task that the ended
turn had handed on is not handed on a second time.
`examples/agent-api/main-agent.sh` walks through all of these.

## Statistics

How much an agent does unasked is a setting: a user's `proactivity`, the rule by which a role may
start, the limits of the service. The numbers to set it by come from two calls, for an API key:
`GET /v1/users/{user_id}/stats` for one user, and `GET /v1/stats` for all users of your application.
Both take `since` and `until`, which are the last 24 hours when absent and 92 days apart at most.

```bash
curl -s "$API/v1/stats" -H "Authorization: Bearer $KEY"
```

```json
{
  "since": "2026-11-19T10:00:00Z",
  "until": "2026-11-20T10:00:00Z",
  "users": 37,
  "turns": [
    {"kind": "background", "outcome": "notified", "turns": 61, "yields": 3, "seconds": 402.5, "model_requests": 190,
     "input_tokens": 41200, "output_tokens": 9100, "cache_read_tokens": 611000, "cache_creation_tokens": 28000,
     "cost_usd": 0.62},
    {"kind": "background", "outcome": "silent", "turns": 148, "yields": 0, "seconds": 655.1, "model_requests": 301,
     "input_tokens": 60400, "output_tokens": 7200, "cache_read_tokens": 980000, "cache_creation_tokens": 31000,
     "cost_usd": 0.75},
    {"kind": "chat", "outcome": "replied", "turns": 212, "yields": 0, "seconds": 1190.4, "model_requests": 344,
     "input_tokens": 90100, "output_tokens": 30800, "cache_read_tokens": 1320000, "cache_creation_tokens": 77000,
     "cost_usd": 1.65},
    {"kind": "chat", "outcome": "superseded", "turns": 9, "yields": 0, "seconds": 21.0, "model_requests": 9,
     "input_tokens": 2100, "output_tokens": 600, "cache_read_tokens": 31000, "cache_creation_tokens": 0,
     "cost_usd": 0.03},
    {"kind": "worker", "outcome": "reported", "turns": 58, "yields": 0, "seconds": 2740.9, "model_requests": 410,
     "input_tokens": 120300, "output_tokens": 51000, "cache_read_tokens": 1500000, "cache_creation_tokens": 90000,
     "cost_usd": 2.31}
  ],
  "replies": {"replies": 212, "median_seconds": 6.4, "p95_seconds": 11.9},
  "messages": {"from_user": 233, "replies": 212, "notifications": 74, "questions": 5, "proposals": 12},
  "tasks": {"made": 63, "by_agent": 51, "by_application": 12, "asked_for": 39, "confirmed": 7, "unasked": 2,
            "declined": 2, "expired": 1, "withdrawn": 0, "waiting": 0, "failures": 1},
  "levels": [
    {"proactivity": "balanced", "users": 4, "notifications": 6},
    {"proactivity": "default", "users": 31, "notifications": 66},
    {"proactivity": "quiet", "users": 2, "notifications": 2}
  ],
  "cost_usd": 5.36,
  "top_users": [
    {"user_id": "u42", "cost_usd": 0.88, "turns": 31},
    {"user_id": "u7", "cost_usd": 0.61, "turns": 12}
  ]
}
```

| Field | What it tells you |
| --- | --- |
| `turns` | The turns that began in the span and have ended, by `kind` (`chat`, `background`, `worker`) and `outcome`, with how long they took and what their requests to the model used |
| `replies` | How long users waited for a reply, counted from the oldest message that it answers |
| `messages` | What was said: by users, and by agents as replies, notifications, questions and proposals |
| `tasks` | The tasks that were made for workers, who made them, what let them start, and what became of the ones that were offered. The calls that a main agent hands over are not among them: their turns count as `worker` turns, and their approvals are actions |
| `users`, `levels` | For the application: how many users had a turn, and the users by their setting for `proactivity`, with the notifications each group was sent |
| `proactivity` | For one user: their own setting; absent when they have none |
| `cost_usd` | What the turns cost, in US dollars, as the agent platform prices what their sessions used: the model's tokens, web searches and the time the sessions ran. Each group of `turns` has its own |
| `top_users` | For the application: the users whose turns cost most, at most ten |

- Turns in the `background` that end `silent` are what a main agent was woken for and did nothing
  about. A lower `proactivity` wakes it less; so does an event that your systems do not send.
- A turn that ends `absorbed` found its work done by another turn and made no request to the model.
- A `superseded` chat is a reply that was ended because the user wrote again. What it had used by
  then is used, and its wait is counted in the reply that came.
- The input of a request is the sum of three numbers: `input_tokens`, `cache_read_tokens` and
  `cache_creation_tokens`. A session reads most of its input from the cache, which costs a fraction.
- A turn's cost is the platform's own figure for its session. Right after the turn, the service
  charges it what the session has cost more than before; what a turn could not be charged, the next
  turn of its line is. It is the list price: what you are billed can be less.
- The service's meters count the same turns, without users and applications; see
  [Agent service](agent-service.md#what-to-watch).
- In demo mode there is no model: every step of the script counts as one request with 100 tokens of
  input and 20 of output.

## What users may cost

An agent that works on its own initiative costs money even when nobody writes to it. An
application can cap that, per user and in all: in a day, what its users' agents may cost before
the work they would do unasked waits. Amounts are US dollars at the agent platform's list rates
(see [Statistics](#statistics)); a day is the current hour and the 23 before it.

```bash
# The operator: 20 dollars a day for all of the application's users, and 0.50 for each user.
curl -s -X PATCH $API/v1/admin/apps/acme -H "Authorization: Bearer $ADMIN_KEY" \
  -H 'Content-Type: application/json' -d '{"daily_limit_usd": 20, "user_daily_limit_usd": 0.50}'

# The application: a user who pays for more gets a limit of their own; 0 takes it away again.
curl -s -X PATCH $API/v1/users/u42/spending -H "Authorization: Bearer $KEY" \
  -H 'Content-Type: application/json' -d '{"daily_limit_usd": 3}'

# How the day stands, for the application and for one user.
curl -s $API/v1/spending -H "Authorization: Bearer $KEY"
curl -s $API/v1/users/u42/spending -H "Authorization: Bearer $KEY"
```

- At a limit, what an agent would do unasked waits: a turn in the background that nothing the user
  asked for led to, and a worker's turn on a task that nobody asked for. The service puts that work
  aside, and `waiting` in the two spending calls says how much of it there is. It goes on when the
  day has moved on far enough, which the service looks at with every new hour, or within a minute
  (`agent.held-work.recheck`) of a limit being raised; the agent is told that it waited, and since
  when. A schedule that fell due more than once meanwhile comes once. What has waited for seven days
  (`agent.held-work.hold-for`) is given up: it is stale by then.
- Whatever the user asked for goes on: their conversations, the tasks they asked for or confirmed,
  what the main agent does with the reports of those, what it passes on to a worker when the user
  tells it to, and what they have undone with the undo button. So does what they wait for: a
  follow-up that the agent set while answering them, such as a reminder, comes when it is due, and
  so does a schedule that they set up themselves (`asked_by_user`). And
  so does an event that the application calls `urgent`. A user is never left without an answer, and
  a turn that has begun is never cut short.
- A user's limit is their own, or else the application's for each user. The application's limit for
  all its users holds as well.
- The application is told with a `spending.limit` update when a limit is near (80 percent,
  `agent.spending.near-at`) and when it is reached, once a day each: `scope` is `user` or `app`,
  `level` is `near` or `reached`, with `limit_usd` and `spent_usd`. A limit of the application comes
  with the user whose turn brought it there. A user's own client never sees these updates, nor the
  spending calls.
- Only the operator sets the two limits of an application (`daily_limit_usd`, and
  `user_daily_limit_usd`, with `0` for none); `GET /v1/admin/apps/{app_id}/spending` shows the day
  to the operator.

## Quiet hours

A user may have hours of their day in which they do not want to hear from their agents unasked:
the night, for most. Nobody has such hours until somebody sets them: the application, the user in
their own client, or their main agent when the user tells it so in the conversation. They are
times of the user's day, so the service has to know where the user is.

```bash
# The user is in Berlin, and wants quiet from ten in the evening until eight in the morning.
curl -s -X PATCH $API/v1/users/u42/preferences -H "Authorization: Bearer $KEY" \
  -H 'Content-Type: application/json' \
  -d '{"time_zone": "Europe/Berlin", "quiet_hours": {"from": "22:00", "until": "08:00"}}'

# No quiet hours any more. Where the user is stays known.
curl -s -X PATCH $API/v1/users/u42/preferences -H "Authorization: Bearer $KEY" \
  -H 'Content-Type: application/json' -d '{"quiet_hours": null}'

# Once: the user does not want to be disturbed until three this afternoon.
curl -s -X PATCH $API/v1/users/u42/preferences -H "Authorization: Bearer $KEY" \
  -H 'Content-Type: application/json' -d '{"quiet_until": "2026-11-23T15:00:00+01:00"}'

# Does the agents' own work for the user rest now, why, and how much waits?
curl -s $API/v1/users/u42/pause -H "Authorization: Bearer $KEY"
```

- `PATCH /v1/users/{user_id}/preferences` changes the settings that it names and leaves the others
  as they are; a field that is `null` takes that setting away. `time_zone` is the name of a time
  zone. `quiet_hours` has `from` and `until` on a 24-hour clock, and hours that begin in the evening
  end on the next morning. Quiet hours need a time zone, set before or with them. An API key or the
  user's own token may call it; `quiet_hours_set_by` says who set the hours last, `user`, `app` or
  `agent`, and a change is a `preferences.updated` update.
- `quiet_until` is for quiet once: "do not disturb me for two hours", "not before Monday". It is a
  moment, at most 30 days ahead, and needs no time zone; until then the agents' own work rests as
  in the quiet hours, and it is over by itself when the time has come. `null` ends it before. With
  quiet hours as well, the quiet lasts until the later of the two.
- In the quiet hours, what an agent would do unasked is put aside, as it is at a limit on
  [what the user may cost](#what-users-may-cost): events that are not `urgent`, schedules and
  follow-ups that fall due, and a worker's turn on work that nobody asked for. Nothing is lost for
  it. When the hours are over, a main agent gets all that waited in one turn, is told since when it
  waited, and tells the user of it in one message, if at all. An agent that is not a main agent
  works on a line for each subject, and gets what waited on each.
- What the user asks for goes on at any hour: their conversations, the tasks they asked for, a
  reminder they asked for, and a schedule that they set up themselves
  ([`asked_by_user`](#schedules-and-follow-ups)): a briefing for seven comes at seven. So does an
  event that the application calls `urgent`. A turn that runs in the quiet hours is told so: to do
  what the user asked for at that hour, and of anything else to tell them only what cannot wait
  until the hours are over.
- An agent has no clock of its own, so every turn of an agent that can reach the user begins with
  what time it is. Once the service knows where the user is, that is the user's time, quiet hours or
  not: "tomorrow at nine" then means the user's nine. Until then it is the time in UTC, with a word
  that the service does not know where the user is, so send `time_zone` as soon as your application
  knows it. A main agent records where the user is itself when the user says so, or that they are
  travelling, and asks when a time of their day matters and nobody has said; the quiet hours are
  times of the user's day, and move with them.
- `GET /v1/users/{user_id}/pause` says whether the agents' own work for the user rests now:
  `paused`, the `reason` (`quiet_hours`, which is also the reason until a `quiet_until`, or
  `daily_limit`), `until` when the service looks again at
  the earliest, and `waiting`, how many pieces of work are put aside. Look here when an event was
  accepted and nothing came of it yet. An API key or the user's own token may call it; the user's
  own client is told the reason only when it is their quiet hours. `waiting` in the spending calls
  counts only what a limit holds back.
- A change of the quiet hours or of the time zone applies at once, also to what waits already: the
  service looks at it again within a minute (`agent.held-work.recheck`).
- There is a third reason for `paused`, `activity_limit`, which no setting of the user or the
  application turns on: the user's agents have begun as many turns unasked within the hour as they
  may, 60 unless the service is configured otherwise (`agent.turn.max-unasked-per-hour`). That many
  is not what a user wants of their agents; it is agents that keep each other busy, or events
  without end. What they would do unasked is put aside until the hour has room again, and goes on
  for as many of the user's lines at a time as there is room for. The application is told with an
  `activity.limit` update, once an hour at most, with `limit` and `until`; the user's own client
  never sees it. What the user asks for is neither counted nor held back.

## Limits

| What | Default | Setting |
| --- | --- | --- |
| Requests of an application's API keys | 100 at once, then 50 a second | `agent.limits.app-burst`, `app-per-second` |
| Requests of one user's tokens | 20 at once, then 5 a second | `agent.limits.user-burst`, `user-per-second` |
| Notifications of one turn in the background | 3 | `agent.notify.per-run` |
| Notifications of one user | 20 in 24 hours, not counting what came of work they asked for | `agent.notify.per-user-per-day` |
| Notifications of one user who wants their main agent quiet | 5 in 24 hours, not counting what came of work they asked for | `agent.notify.quiet-per-user-per-day` |
| Follow-ups in a row, and waiting on one line | 5 and 5 | `agent.followups.max-chain`, `max-pending` |
| How long an action waits | 24 hours | `agent.actions.ttl` |
| How long a turn may work | 10 minutes | `agent.turn.deadline` |
| Tasks of one main agent's conversation: queued or worked on, and open | 4 and 20 | `max_active_tasks` of the agent, `agent.tasks.max-open` |
| Instructions of a task, and a worker's report | 8,000 and 16,000 characters | `agent.tasks.max-instructions`, `max-report` |
| Tasks of one main agent's conversation that wait for a confirmation, and for how long | 5, for 3 days | `agent.tasks.max-proposed`, `proposal-ttl` |
| Tasks that start for one user without the user being asked | 10 in 24 hours | `agent.tasks.max-unasked-per-day` |
| Turns that one user's agents begin unasked | 60 in an hour; `0` for no limit | `agent.turn.max-unasked-per-hour` |
| Message text, event data | 32,000 characters, 16 KB | fixed |
