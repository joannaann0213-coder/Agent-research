#!/usr/bin/env python3
"""A soak with real processes. Users write, the application sends events, and all the while the
services are stopped and killed at random moments. At the end nothing may be lost, stuck or done twice.

    mvn install -DskipTests      # once, to build the jars
    scripts/pg-local.sh          # the local databases inbox_dev and agent_dev
    scripts/soak.py [--rounds 12] [--seed 1] [--instances 2] [--keep-inbox-up]

It starts the Event Inbox on port 18080 and the agent service, in demo mode, on ports 18090 and up,
makes a new application, and after the last round checks what the databases hold of that application
against what was sent: every message taken by one turn that answered, every task of the user handed
on once and reported once, or else the user told that it could not be, every event told once, no run
dead, no turn left open, nothing reported to the application as failed. The agents are the script of demo mode, so no key is needed and no
model is called. The limit on what a user is told in a day is raised, as a soak sends more in a
few minutes. What is in the databases from before stays.

With two instances of the agent service, a round stops or kills one of them and starts it again:
the other one goes on. In demo mode each instance has its own agent platform in memory, so a line
that moves to the other instance continues in a new session there.

The databases are read with psql. Where they are, if not where scripts/pg-local.sh puts them:

    SOAK_INBOX_DB=postgresql://inbox:inbox@127.0.0.1:5432/inbox_dev
    SOAK_AGENT_DB=postgresql://agent:agent@127.0.0.1:5432/agent_dev

The same seed gives the same messages and the same outages, though not the same timing to the
millisecond. Exit code 0: every check passed. 1: a check failed. 2: could not run.
"""
import argparse
import atexit
import json
import os
import random
import signal
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
JARS = {'inbox': 'inbox-server/target/inbox-server-0.1.0-SNAPSHOT-exec.jar',
        'agent': 'agent-server/target/agent-server-0.1.0-SNAPSHOT-exec.jar'}
INBOX = 'http://127.0.0.1:18080'
ADMIN = 'soak-admin-key-0123456789abcdef0123456789'
INBOX_DB = os.environ.get('SOAK_INBOX_DB', 'postgresql://inbox:inbox@127.0.0.1:5432/inbox_dev')
AGENT_DB = os.environ.get('SOAK_AGENT_DB', 'postgresql://agent:agent@127.0.0.1:5432/agent_dev')

options = argparse.ArgumentParser(description='A soak of both services with real processes, in demo mode.')
options.add_argument('--rounds', type=int, default=12)
options.add_argument('--seed', type=int, default=int(time.time()))
options.add_argument('--instances', type=int, default=2, help='how many instances of the agent service run')
options.add_argument('--keep-inbox-up', action='store_true', help='only the agent service is stopped and killed')
options = options.parse_args()
random.seed(options.seed)
# The decisions on approvals, and which instance a request tries first, are drawn on their own: how many requests
# there are depends on timing. The messages and the outages that a seed gives stay the same.
decisions = random.Random(options.seed)
routing = random.Random(options.seed + 1)

LOGS = tempfile.mkdtemp(prefix='soak-')
APP = f'soak-{int(time.time())}'
AGENTS = [f'agent{index + 1}' for index in range(max(1, options.instances))]
URLS = {'inbox': INBOX, **{name: f'http://127.0.0.1:{18090 + index}' for index, name in enumerate(AGENTS)}}
running = {}     # name -> process
key = None       # the API key of the application
said = []        # (user, conversation, text, tag, kind) of every message that the service accepted
happened = []    # the subject of every event that the service accepted
unsure = []      # what was sent to an instance that went down before it answered: accepted or not, the database says
refused = 0      # what could not be sent because no instance was up at that moment
errors = []      # requests that the service answered with an error of its own


def say(text):
    print(text, flush=True)


def cannot_run(why):
    say(why)
    sys.exit(2)


def settings(name):
    if name == 'inbox':
        return dict(INBOX_PORT='18080', INBOX_AUTH_CLIENTS_0_ID='agent-server', INBOX_AUTH_CLIENTS_0_SECRET='soak-inbox-secret',
                    INBOX_AUTH_CLIENTS_0_ROLES='RUNTIME,PRODUCER')
    # A soak of a few minutes sends a user more events than the agent may tell them of in a day, and has their agents
    # begin more turns unasked than an hour may hold. Those limits have tests of their own; here they would only hide
    # what the soak looks for.
    return dict(AGENT_PORT=URLS[name].rsplit(':', 1)[1], AGENT_INBOX_URL=INBOX, AGENT_INBOX_SECRET='soak-inbox-secret',
                AGENT_ADMIN_KEYS_0=ADMIN, AGENT_TOKENS_SECRETS_0='soak-token-secret-0123456789abcdef0123', AGENT_CMA_MODE='demo',
                AGENT_NOTIFY_PERUSERPERDAY='100000', AGENT_TURN_MAXUNASKEDPERHOUR='0')


def healthy(name):
    try:
        with urllib.request.urlopen(URLS[name] + '/actuator/health', timeout=2) as response:
            return response.status == 200
    except (urllib.error.URLError, OSError):
        return False


def start(name):
    environment = dict(os.environ, **settings(name))
    environment.pop('ANTHROPIC_BASE_URL', None)
    with open(os.path.join(LOGS, name + '.log'), 'a') as out:
        running[name] = subprocess.Popen(['java', '-jar', JARS['inbox' if name == 'inbox' else 'agent']], cwd=ROOT,
                                         env=environment, stdout=out, stderr=subprocess.STDOUT, start_new_session=True)
    for _ in range(120):
        if healthy(name):
            return
        if running[name].poll() is not None:
            break
        time.sleep(1)
    cannot_run(f'{name} did not start; its log is {LOGS}/{name}.log')


def stop(name, hard):
    process = running.pop(name, None)
    if process is None:
        return
    process.send_signal(signal.SIGKILL if hard else signal.SIGTERM)
    try:
        process.wait(timeout=40)
    except subprocess.TimeoutExpired:
        say(f'{name} did not stop within 40s of being told to; it is killed')
        process.kill()
        process.wait()


@atexit.register
def stop_all():
    for name in list(running):
        stop(name, True)


class NotSent(Exception):
    """No instance took the request. Whether one of them had it before it went down is not known when {@code unsure}."""

    def __init__(self, unsure):
        super().__init__('no instance of the agent service answered')
        self.unsure = unsure


def call(method, path, body=None, credential=None, timeout=10):
    """Asks an instance of the agent service that is up; the others are tried when one does not answer."""
    unsure = False
    for name in routing.sample(AGENTS, len(AGENTS)):
        request = urllib.request.Request(URLS[name] + path, method=method, data=None if body is None else json.dumps(body).encode(),
                                         headers={'Authorization': 'Bearer ' + (credential or key), 'Content-Type': 'application/json'})
        try:
            with urllib.request.urlopen(request, timeout=timeout) as response:
                raw = response.read()
                return json.loads(raw) if raw else None
        except urllib.error.HTTPError as answer:
            if answer.code != 503:
                raise
        except urllib.error.URLError as down:
            # Refused: nothing listens there, and nothing was sent. Anything else: the request may have arrived.
            unsure = unsure or not isinstance(down.reason, ConnectionRefusedError)
        except OSError:
            unsure = True
    raise NotSent(unsure)


def sql(database, statement):
    done = subprocess.run(['psql', database, '-qAt', '-v', 'ON_ERROR_STOP=1', '-c', statement], capture_output=True, text=True)
    if done.returncode != 0:
        cannot_run(f'a statement failed: {statement}\n{done.stderr}')
    return done.stdout.strip()


def rows(database, statement):
    return json.loads(sql(database, f"SELECT coalesce(json_agg(x), '[]') FROM ({statement}) x"))


def send(path, body, sent, accepted):
    """Sends a message or an event once, as a client without retries would, and notes what became of it."""
    global refused
    try:
        call('POST', path, body, timeout=5)
        accepted.append(sent)
    except urllib.error.HTTPError as answer:
        errors.append(f'{answer.code} to POST {path} {json.dumps(body)}: {answer.read().decode(errors="replace")[:200]}')
    except NotSent as down:
        if down.unsure:
            unsure.append((sent, accepted))
        else:
            refused += 1     # nothing was up: a client would try again; here it is simply not sent


def post(user, conversation, agent, text, tag, kind):
    send(f'/v1/users/{user}/messages', {'conversation_id': conversation, 'agent': agent, 'text': text},
         (user, conversation, text, tag, kind), said)


def event(subject):
    send('/v1/users/u1/events', {'type': 'order.delayed', 'subject': subject, 'data': {'minutes': 5}}, subject, happened)


def decide():
    """Decides what waits for the application, as its back end would: most calls are approved, some are not."""
    try:
        waiting = call('GET', '/v1/users/u1/actions', timeout=5)['actions']
    except (NotSent, urllib.error.HTTPError, OSError):
        return
    for action in waiting:
        body = {'decision': 'approve'} if decisions.random() < 0.7 else {'decision': 'deny', 'message': 'not now'}
        try:
            call('POST', f"/v1/users/u1/actions/{action['action_id']}/resolve", body, timeout=5)
        except NotSent:
            pass                 # it is still there to decide the next time, unless the decision landed after all
        except urllib.error.HTTPError as answer:
            if answer.code != 409:   # somebody else decided first: the service says so
                errors.append(f"{answer.code} to resolve {action['action_id']}: {answer.read().decode(errors='replace')[:200]}")


def round_of(number):
    """What happens in one round, as (after how long, what): messages of two users, and events of the application."""
    plan = []

    def message(wait, text_of, kind, user='u1', conversation='default', agent=None):
        tag = f'#r{number}x{len(plan)}#'
        plan.append((wait, lambda: post(user, conversation, agent, text_of(tag), tag, kind)))

    for _ in range(random.randint(2, 4)):
        kind = random.choice(['plain', 'plain', 'slow', 'task', 'pair', 'burst', 'call'])
        if kind == 'plain':
            message(random.uniform(0, 1.5), lambda tag: f'{tag} hello', 'plain')
        elif kind == 'task':
            message(random.uniform(0, 1.5), lambda tag: f'task: {tag} look it up', 'task')
        elif kind == 'slow':
            message(random.uniform(0, 1.0), lambda tag: f'slow: {tag} think', 'plain')
        elif kind == 'call':   # a call that waits for an approval, in a session of its own
            message(random.uniform(0, 1.5), lambda tag: f'call: {tag} close it', 'call')
        elif kind == 'pair':   # a message, and the rest of it while the answer is under way
            message(random.uniform(0, 0.5), lambda tag: f'slow: {tag} first half', 'plain')
            message(random.uniform(2.5, 3.5), lambda tag: f'{tag} second half', 'plain')
        else:                  # three in a row, with something to hand on in the middle
            message(random.uniform(0, 0.5), lambda tag: f'{tag} one thing', 'plain')
            message(random.uniform(0.05, 0.3), lambda tag: f'task: {tag} look it up', 'task')
            message(random.uniform(0.05, 0.3), lambda tag: f'{tag} and another', 'plain')
    for _ in range(random.randint(1, 2)):   # a second user, in a conversation with an agent that has no workers
        slow = random.random() < 0.4
        message(random.uniform(0, 2.0), lambda tag, slow=slow: f'slow: {tag} think' if slow else f'{tag} hello', 'plain',
                user='u2', conversation='side', agent='helper')
    for index in range(random.randint(0, 2)):
        subject = f'order-r{number}e{index}'
        plan.insert(random.randint(0, len(plan)), (random.uniform(0, 1.0), lambda subject=subject: event(subject)))
    for _ in range(random.randint(1, 2)):   # the application decides what waits for it, at any moment
        plan.insert(random.randint(0, len(plan)), (random.uniform(0, 1.0), decide))
    return plan


def outages_of_a_round():
    """What goes down in a round, as (after how long, which service, killed or stopped), in order."""
    outages = []
    if random.random() < 0.75:
        outages.append((random.uniform(0.5, 7.0), random.choice(AGENTS), random.random() < 0.5))
    if len(AGENTS) > 1 and random.random() < 0.15:      # now and then all of them go, one after the other
        outages.extend((random.uniform(0.5, 7.0), name, random.random() < 0.5) for name in AGENTS)
    if not options.keep_inbox_up and random.random() < 0.12:
        outages.append((random.uniform(0.5, 7.0), 'inbox', random.random() < 0.5))
    return sorted(outages)


IN_APP = f"app_id = '{APP}'"
IN_TENANT = f"tenant_id = '{APP}'"


def quiet():
    """Whether nothing of the application is under way any more, in either service."""
    return (sql(AGENT_DB, f"SELECT count(*) FROM turn WHERE {IN_APP} AND state = 'open'") == '0'
            and sql(AGENT_DB, f"SELECT count(*) FROM inbox_relay WHERE {IN_APP} AND status = 'pending'") == '0'
            and sql(AGENT_DB, f"SELECT count(*) FROM message WHERE {IN_APP} AND announced AND taken_by IS NULL") == '0'
            and sql(AGENT_DB, f"SELECT count(*) FROM delegated_task WHERE {IN_APP} AND status IN ('queued', 'working')") == '0'
            and sql(INBOX_DB, f"SELECT count(*) FROM run WHERE {IN_TENANT} AND status IN ('active', 'queued', 'suspended')") == '0'
            and sql(INBOX_DB, f"SELECT count(*) FROM event WHERE {IN_TENANT} AND status = 'pending'") == '0')


# ---------------------------------------------------------------------------------------------- the soak

for jar in JARS.values():
    if not os.path.isfile(os.path.join(ROOT, jar)):
        cannot_run(f'{jar} is missing: run mvn install -DskipTests first')
for name in ['inbox', *AGENTS]:
    if healthy(name):
        cannot_run(f'something answers at {URLS[name]} already: stop it first')
for database in (INBOX_DB, AGENT_DB):
    if subprocess.run(['psql', database, '-qAt', '-c', 'SELECT 1'], capture_output=True, text=True).returncode != 0:
        cannot_run(f'psql cannot reach {database.rsplit("@", 1)[-1]}: run scripts/pg-local.sh, or set SOAK_INBOX_DB and SOAK_AGENT_DB')
start('inbox')
for name in AGENTS:
    start(name)
call('POST', '/v1/admin/apps', {'app_id': APP, 'name': 'Soak'}, ADMIN)
key = call('POST', f'/v1/admin/apps/{APP}/keys', {'label': 'soak'}, ADMIN)['api_key']
call('PUT', '/v1/agents/researcher', {'name': 'Researcher', 'instructions': 'You look things up.'})
call('PUT', '/v1/agents/helper', {'name': 'Helper', 'instructions': 'You help.'})
call('PUT', '/v1/agents/default', {'name': 'Assistant', 'instructions': 'You help.', 'mcp_servers': [
    {'name': 'tickets', 'url': 'https://mcp.soak.example/tickets', 'approval': 'always_ask', 'approver': 'app'}],
    'coordinator': {'workers': [{'role': 'research', 'agent': 'researcher', 'description': 'Looks things up.'}]}})
say(f'soak: application {APP}, {options.rounds} rounds, seed {options.seed}, {len(AGENTS)} instance(s) of the agent service, '
    f"the Inbox {'stays up' if options.keep_inbox_up else 'goes down too'}; logs in {LOGS}")

restarts = {}
began = time.time()
for number in range(1, options.rounds + 1):
    plan = round_of(number)
    outages = outages_of_a_round()
    started = time.time()
    noted = []

    def outages_due():
        while outages and time.time() - started >= outages[0][0]:
            _, name, hard = outages.pop(0)
            stop(name, hard)
            restarts[(name, hard)] = restarts.get((name, hard), 0) + 1
            noted.append(f"{name} {'killed' if hard else 'stopped'}")
            if random.random() < 0.5:
                time.sleep(random.uniform(0.0, 2.0))     # it stays down for a moment
            start(name)

    for wait, what in plan:
        time.sleep(wait)
        outages_due()
        what()
    messages_and_events = sum(1 for _, what in plan if what is not decide)
    while outages:
        time.sleep(max(0.0, outages[0][0] - (time.time() - started)))
        outages_due()
    time.sleep(random.uniform(0.5, 3.0))
    say(f'round {number}: {messages_and_events} messages and events' + (', ' + ', '.join(noted) if noted else ''))

# What an instance was sent right before it went down: the database says whether it was accepted.
for sent, accepted in unsure:
    stored = (sql(AGENT_DB, f"SELECT count(*) FROM app_event WHERE {IN_APP} AND subject = '{sent}'") if accepted is happened
              else sql(AGENT_DB, f"SELECT count(*) FROM message WHERE {IN_APP} AND role = 'user' AND text = '{sent[2]}'"))
    if stored != '0':
        accepted.append(sent)
say(f'accepted {len(said)} messages and {len(happened)} events in {time.time() - began:.0f}s; {refused} could not be sent while '
    f'nothing was up, {len(unsure)} were sent to an instance as it went down; '
    + (', '.join(f"{name} {'killed' if hard else 'stopped'} x{times}" for (name, hard), times in sorted(restarts.items()))
       or 'no outages'))
waited = 0
while not quiet() and waited < 420:
    decide()                 # a call that waits for an approval is under way until somebody decides
    time.sleep(3)
    waited += 3
say(f'quiet after {waited}s' if quiet() else f'NOT QUIET after {waited}s')

# ---------------------------------------------------------------------------------------------- the checks

problems = []


def result(name, found):
    if found:
        problems.append(name)
        say(f'PROBLEM {name}:\n' + '\n'.join('    ' + str(line) for line in found[:12]))
    else:
        say(f'ok      {name}')


def check(name, database, statement):
    found = sql(database, statement)
    result(name, found.splitlines() if found else [])


result('no request was answered with an error of the service', errors)
check('no run is dead or failed', INBOX_DB, f"""
      SELECT status || ' attempt ' || attempt || ' ' || coalesce(merge_key, '') || ': ' || coalesce(last_error, '')
        FROM run WHERE {IN_TENANT} AND status IN ('dead', 'failed')""")
check('no run is left under way', INBOX_DB, f"""
      SELECT status || ' ' || coalesce(merge_key, '') || ' ' || coalesce(queued_reason, '')
        FROM run WHERE {IN_TENANT} AND status IN ('active', 'queued', 'suspended')""")
check('no event is left waiting', INBOX_DB,
      f"SELECT type || ' ' || coalesce(merge_key, '') FROM event WHERE {IN_TENANT} AND status = 'pending'")
check('no turn is left open', AGENT_DB, f"SELECT merge_key || ' ' || coalesce(kind, 'none') FROM turn WHERE {IN_APP} AND state = 'open'")
check('no turn failed', AGENT_DB, f"""
      SELECT merge_key || ' ' || coalesce(kind, 'none') || ': ' || coalesce(error, '') FROM turn WHERE {IN_APP} AND state = 'failed'""")
check('nothing waits to be passed on to the Inbox', AGENT_DB,
      f"SELECT status || ' ' || count(*) FROM inbox_relay WHERE {IN_APP} AND status <> 'relayed' GROUP BY status")
check('no message waits for a turn', AGENT_DB,
      f"SELECT seq || ' ' || left(text, 40) FROM message WHERE {IN_APP} AND announced AND taken_by IS NULL")
check('every message of a user was taken by a turn that answered', AGENT_DB, f"""
      SELECT m.user_id || ' ' || m.seq || ' ' || left(m.text, 40) || ' -> ' || coalesce(t.outcome, t.state, 'no turn')
        FROM message m LEFT JOIN turn t ON t.run_id = m.taken_by
       WHERE m.{IN_APP} AND m.role = 'user' AND (t.outcome IS DISTINCT FROM 'replied') ORDER BY m.user_id, m.seq""")
check('every turn that replied has one reply', AGENT_DB, f"""
      SELECT 'turn ' || t.run_id || ' has ' || count(m.seq) || ' replies' FROM turn t
        LEFT JOIN message m ON m.run_id = t.run_id AND m.kind = 'reply'
       WHERE t.{IN_APP} AND t.kind = 'chat' AND t.outcome = 'replied' GROUP BY t.run_id HAVING count(m.seq) <> 1""")
check('every accepted message is stored once', AGENT_DB, f"""
      SELECT 'stored ' || count(*) || ', accepted {len(said)}' FROM message WHERE {IN_APP} AND role = 'user'
      HAVING count(*) <> {len(said)}""")
check('every task was worked on and rests', AGENT_DB,
      f"SELECT task_id || ' ' || status || ' ' || title FROM delegated_task WHERE {IN_APP} AND status NOT IN ('idle', 'closed')")
check('every task has one report of its worker', AGENT_DB, f"""
      SELECT t.task_id || ' ' || t.title || ': ' || count(n.seq) FILTER (WHERE n.kind = 'report') || ' reports, '
             || count(n.seq) FILTER (WHERE n.kind = 'failure') || ' failures' FROM delegated_task t
        LEFT JOIN task_note n ON n.task_id = t.task_id AND n.user_id = t.user_id AND n.app_id = t.app_id
       WHERE t.{IN_APP} GROUP BY t.task_id, t.title HAVING count(n.seq) FILTER (WHERE n.kind = 'report') <> 1""")
check('nothing waits for a decision', AGENT_DB,
      f"SELECT kind || ' ' || merge_key || ' ' || coalesce(tool_name, question, '') FROM action WHERE {IN_APP} AND status = 'pending'")
check("no approval waited in a main agent's conversation: its calls wait in sessions of their own", AGENT_DB, f"""
      SELECT merge_key || ' ' || coalesce(tool_server, '') || '.' || coalesce(tool_name, '') || ' ' || status FROM action
       WHERE {IN_APP} AND kind = 'approval' AND merge_key LIKE 'conv:%'""")
check('nobody was asked twice about a call: what was decided stands when its session is lost', AGENT_DB, f"""
      SELECT t.title || ': ' || count(a.action_id) || ' approvals' FROM delegated_task t
        JOIN action a ON a.app_id = t.app_id AND a.user_id = t.user_id AND a.merge_key = 'work:' || t.task_id
       WHERE t.{IN_APP} AND strpos(t.agent_key, '~') > 0 GROUP BY t.task_id, t.title HAVING count(a.action_id) <> 1""")
check('nothing was reported to the application as failed', AGENT_DB,
      f"SELECT left(data::text, 200) FROM outbound_event WHERE {IN_APP} AND type = 'run.failed'")
check('every conversation rests, and has seen everything its user wrote', AGENT_DB, f"""
      SELECT t.user_id || ' ' || t.conversation_id || ': ' || t.conversation_status || ', seen through ' || t.seen_through
             || ' of ' || coalesce(max(m.seq), 0) FROM thread t
        LEFT JOIN message m ON m.app_id = t.app_id AND m.user_id = t.user_id AND m.conversation_id = t.conversation_id
                           AND m.role = 'user'
       WHERE t.{IN_APP} AND t.kind = 'chat'
       GROUP BY t.user_id, t.conversation_id, t.conversation_status, t.seen_through
      HAVING t.conversation_status <> 'idle' OR t.seen_through <> coalesce(max(m.seq), 0)""")
check('what a conversation has seen never goes back, and its last word is that it rests', AGENT_DB, f"""
      SELECT user_id || ' ' || conversation_id || ': ' || string_agg(status || ' ' || seen, ', ' ORDER BY seq) FROM (
          SELECT user_id, seq, data->>'conversation_id' AS conversation_id, data->>'status' AS status,
                 (data->>'seen_through')::bigint AS seen,
                 lag((data->>'seen_through')::bigint) OVER (PARTITION BY user_id, data->>'conversation_id' ORDER BY seq) AS before,
                 last_value(data->>'status') OVER (PARTITION BY user_id, data->>'conversation_id' ORDER BY seq
                                                   ROWS BETWEEN UNBOUNDED PRECEDING AND UNBOUNDED FOLLOWING) AS last
            FROM outbound_event WHERE {IN_APP} AND type = 'conversation.updated') x
       GROUP BY user_id, conversation_id
      HAVING bool_or(seen < before) OR max(last) <> 'idle'""")

# What the agents told the users, against what the users wrote and what happened.
told = rows(AGENT_DB, f"SELECT user_id, conversation_id, kind, text FROM message WHERE {IN_APP} AND role <> 'user' ORDER BY seq")
tasks = rows(AGENT_DB, f"SELECT title, status FROM delegated_task WHERE {IN_APP}")
decisions = rows(AGENT_DB, f"""
    SELECT t.title, a.status FROM delegated_task t
      JOIN action a ON a.app_id = t.app_id AND a.user_id = t.user_id AND a.merge_key = 'work:' || t.task_id
     WHERE t.{IN_APP} AND strpos(t.agent_key, '~') > 0""")
answered, handed, heard, back, outcome = [], [], [], [], []
for user, conversation, text, tag, kind in said:
    if kind == 'plain':
        replies = [m for m in told if m['kind'] == 'reply' and m['user_id'] == user and m['conversation_id'] == conversation
                   and tag in m['text']]
        if len(replies) != 1:
            answered.append(f'{user} "{text}": named in {len(replies)} replies')
    else:
        # A main agent has so many tasks under way at a time. What it may not hand on, it has to tell the user.
        what = f'{tag} look it up' if kind == 'task' else f'{tag} close it'
        made = [t for t in tasks if tag in t['title']]
        refusals = [m for m in told if m['kind'] == 'reply' and f'I could not hand "{what}" on.' in m['text']]
        if len(made) + len(refusals) != 1:
            handed.append(f'"{text}": {len(made)} tasks, and the user was told {len(refusals)} times that it could not be handed on')
        news = [m for m in told if f'{what}" is back from the' in m['text']]
        if len(news) != len(made):
            back.append(f'"{text}": {len(made)} tasks, and the user was told {len(news)} times what came of it')
        if kind == 'call':
            # What the user is told is what was decided: made once approved, not made otherwise.
            for decided in [d for d in decisions if tag in d['title']]:
                made_it = [m for m in news if 'was approved and made' in m['text']]
                if (decided['status'] == 'approved') != (len(made_it) == 1):
                    outcome.append(f'"{text}": {decided["status"]}, and the user was told: {[m["text"][:90] for m in news]}')
for subject in happened:
    notes = [m for m in told if m['kind'] == 'notification' and f'({subject})' in m['text']]
    if len(notes) != 1:
        heard.append(f'{subject}: {len(notes)} notifications')
result('every message that is not a task is named in exactly one reply', answered)
result('every task of the user was handed on exactly once, or the user was told that it could not be', handed)
result('the user was told once what came of every task', back)
result('the user was told of every event exactly once', heard)
result('what the user was told of a call is what was decided about it', outcome)
result('no task that nobody asked for',
       [t['title'] for t in tasks if not any(tag in t['title'] for _, _, _, tag, kind in said if kind in ('task', 'call'))])

say('turns: ' + sql(AGENT_DB, f"""
    SELECT string_agg(kind || '/' || outcome || ' ' || n, ', ' ORDER BY kind, outcome)
      FROM (SELECT coalesce(kind, 'none') AS kind, coalesce(outcome, state) AS outcome, count(*) AS n
              FROM turn WHERE {IN_APP} GROUP BY 1, 2) x"""))
say('runs handed back by an instance that was stopping: '
    + sql(INBOX_DB, f"SELECT count(*) FROM event_transition WHERE {IN_TENANT} AND reason = 'defer'")
    + ', leases that ran out: ' + sql(INBOX_DB, f"SELECT count(*) FROM event_transition WHERE {IN_TENANT} AND reason = 'lease_expired'")
    + ', most attempts of a run: ' + sql(INBOX_DB, f"SELECT coalesce(max(attempt), 0) FROM run WHERE {IN_TENANT}"))
say('sessions that the main conversation has had: '
    + sql(AGENT_DB, f"SELECT coalesce(max(generation), 0) FROM thread WHERE {IN_APP} AND merge_key = 'conv:default' AND user_id = 'u1'")
    + '; how long users waited for a reply, in seconds (median / 95% / longest): '
    + sql(AGENT_DB, f"""SELECT round((percentile_cont(0.5) WITHIN GROUP (ORDER BY waited_ms) / 1000)::numeric, 1) || ' / '
                            || round((percentile_cont(0.95) WITHIN GROUP (ORDER BY waited_ms) / 1000)::numeric, 1) || ' / '
                            || round(max(waited_ms) / 1000.0, 1) FROM turn WHERE {IN_APP} AND waited_ms IS NOT NULL"""))
say('RESULT: ' + ('all checks passed' if not problems else f'{len(problems)} problems: ' + '; '.join(problems))
    + ('' if not problems else f'; the logs of the services are in {LOGS}'))
sys.exit(1 if problems else 0)
