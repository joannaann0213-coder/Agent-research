# Supabase security model and design rationale, as it applies to Lovable-built apps (state as of December 2026)

> Researcher notes. All sources were read on 2026-12-11 unless a different date is given. Supabase documentation pages were read as the live Markdown version (`<page URL>.md`); they carry no visible "last updated" date, so "as read on 2026-12-11" is the date of record for them. Feature names, quotes, SQL and URLs are kept verbatim in English.
>
> Reading conventions used below:
> - "FULL TEXT READ" = the page itself was fetched and read. "search summary only, full text not read" = the fact comes from a web-search result summary because the host could not be fetched in this session.
> - "HISTORICAL" marks facts that were true earlier but have been superseded by the December 2026 state.
> - Anything about Lovable's agent prompt is from unofficial, unverified public copies and is labelled as such in the last section.

## 1. Architecture and trust boundaries: components, what is publicly reachable, and how a browser request is authenticated and authorized end to end

### Takeaway
(to be written)

### Cited Findings
(to be written)

### Inferences
(to be written)

### Gaps
(to be written)

## 2. API keys: legacy `anon` / `service_role` JWT keys versus publishable (`sb_publishable_…`) and secret (`sb_secret_…`) keys; rotation, revocation and the deprecation timeline as of late 2026

### Takeaway
(to be written)

### Cited Findings
**What an API key is (and is not)**

- An API key identifies the calling *application component*, not the user: "An API key authenticates an application component to give it access to Supabase services... An API key doesn't distinguish between users but between applications." API keys answer "What is accessing the project?"; Supabase Auth answers "Who is accessing the project?". The page is subtitled "First-layer protection for your project's data". — [Supabase Docs: API keys](https://supabase.com/docs/guides/getting-started/api-keys) (FULL TEXT READ, as read on 2026-12-11; NOTE the page moved: the older URL `guides/api/api-keys` is now `guides/getting-started/api-keys`)
- Four key types exist side by side (verbatim table, condensed): — [Supabase Docs: API keys](https://supabase.com/docs/guides/getting-started/api-keys)

  | Type | Format | Privileges | Use |
  | --- | --- | --- | --- |
  | Publishable key | `sb_publishable_...` | Low | "Safe to expose online: web page, mobile or desktop app, GitHub actions, CLIs, source code." |
  | Secret keys | `sb_secret_...` | Elevated | "Only use in backend components of your app... They provide full access to your project's data, bypassing Row Level Security." |
  | `anon` | JWT (long-lived) | Low | "Legacy version of publishable keys." |
  | `service_role` | JWT (long-lived) | Elevated | "Legacy version of secret keys." |

- How to tell them apart: "Publishable and secret keys are short strings, not JWTs. If a tool, tutorial, or AI assistant tells you to copy a long key that begins with `eyJ`, it was written for the legacy keys." — [Supabase Docs: API keys](https://supabase.com/docs/guides/getting-started/api-keys)
- Decision rule: browser / mobile app / CLI / script ("Anything you ship") → publishable key, "Anyone can read it, so it only reaches what Row Level Security allows"; server / Edge Function / cron job ("Anything you control") → secret key, "It bypasses Row Level Security, so it must never leave your control". Supabase's own metaphor: "The publishable key is taped to the front door, and it only opens the lobby. The secret key is the master key, and it stays in your pocket." — [Supabase Docs: API keys](https://supabase.com/docs/guides/getting-started/api-keys)

**Key → Postgres role mapping**

- "Every key resolves to a built-in Postgres role, and that role is what your Row Level Security policies match on." Publishable key + no signed-in user → `anon`; publishable key + user signed in through Supabase Auth → `authenticated`; secret key → `service_role`. "Policies never apply to a secret key, because `service_role` has the `BYPASSRLS` attribute." — [Supabase Docs: API keys](https://supabase.com/docs/guides/getting-started/api-keys)
- "Using a publishable key doesn't mean your user is anonymous: your application authenticates with the publishable key while your user authenticates separately through Supabase Auth with their own JWT." — [Supabase Docs: API keys](https://supabase.com/docs/guides/getting-started/api-keys)
- Order of checks: "Postgres evaluates table grants first, and only then applies Row Level Security. The two failures look different. A missing grant returns a permission error, including for `service_role`, whereas a policy that matches no rows returns an empty result." — [Supabase Docs: API keys](https://supabase.com/docs/guides/getting-started/api-keys)

**What a publishable / anon key does NOT protect against**

- "Publishable keys aren't intended to protect against the following, because anyone can retrieve a key from a public component: Static or dynamic code analysis and reverse engineering attempts. Use of the Network inspector in the browser. Cross-site request forgery, cross-site scripting, phishing attacks. Man-in-the-middle attacks." "For full protection, confirm that: You have enabled Row Level Security on all tables. You regularly review your Row Level Security policies for permissions granted to the `anon` and `authenticated` roles. You don't change the roles' attributes without understanding what the change does." — [Supabase Docs: API keys](https://supabase.com/docs/guides/getting-started/api-keys)
- "Your publishable key is safe to expose with RLS enabled, because row access permission is checked against your access policies and the user's JSON Web Token (JWT)." "Older projects may also show an `anon` key. Treat it like a publishable key: it can identify your project, but it is not a secret and must be paired with RLS and least-privilege grants." "Unlike your publishable key, your secret and service role keys are **never** safe to expose because they bypass RLS." — [Supabase Docs: Securing your data](https://supabase.com/docs/guides/database/secure-data) (FULL TEXT READ)

**Secret keys: extra protections compared with the legacy `service_role` JWT**

- "Secret keys improve on the old JWT-based `service_role` key... They add checks that prevent misuse: A secret key doesn't work in a browser. Supabase matches on the `User-Agent` header and returns HTTP 401 Unauthorized. A project doesn't need any secret keys if nothing uses them." — [Supabase Docs: API keys](https://supabase.com/docs/guides/getting-started/api-keys)
- The browser block is a guard-rail, not containment: "The browser block returns HTTP 401 Unauthorized, but an attacker can still use the key from other tools." — [Supabase Docs: API keys](https://supabase.com/docs/guides/getting-started/api-keys)
- Multiple named secret keys are supported so that one leak forces only one rotation: "Use a separate secret key for each backend component. If one component leaks its key, you only rotate that one." — [Supabase Docs: API keys](https://supabase.com/docs/guides/getting-started/api-keys)
- "A secret key bypasses every Row Level Security policy you have. Never put one in a browser, a shipped application, or source control." Handling rules include: never in "A browser, even on `localhost`"; never "Over chat, email, or SMS"; never "In a URL or a query parameter, because those are often logged"; "Don't log a key, even one that looks invalid"; "Keep keys out of source control, including CI scripts." — [Supabase Docs: API keys](https://supabase.com/docs/guides/getting-started/api-keys)
- Subtle behaviour: "A secret key bypasses RLS only when the request carries no user access token. If the request carries one, it runs under the RLS policies of that signed-in user, even when the client library was initialized with a secret key". — [Supabase Docs: Row Level Security](https://supabase.com/docs/guides/database/postgres/row-level-security) (FULL TEXT READ)

**Deprecation / migration timeline (state on 2026-12-11)**

- Current official wording (appears on both the API-keys page and the migration page): "Deprecation: Supabase is deprecating the `anon` and `service_role` keys in early 2027. Use the publishable (`sb_publishable_xxx`) and secret (`sb_secret_xxx`) keys instead. For the reasoning behind the change, see the announcement on GitHub" (GitHub discussion #29260). — [Supabase Docs: API keys](https://supabase.com/docs/guides/getting-started/api-keys); [Supabase Docs: Migrating to publishable and secret API keys](https://supabase.com/docs/guides/getting-started/migrating-to-new-api-keys) (both FULL TEXT READ, as read on 2026-12-11)
- Both systems work at the same time and legacy keys are NOT revoked automatically: "Creating publishable and secret keys doesn't revoke your legacy keys. Both key systems work at the same time." Legacy keys "stay valid until you disable them in the **Settings > API Keys** section of the Dashboard, which is a separate step." — [Supabase Docs: API keys](https://supabase.com/docs/guides/getting-started/api-keys)
- Older projects have no new keys until someone creates them: "Older projects don't have these keys yet. If you see a **Create new API keys** button, your project is still on legacy keys only." — [Supabase Docs: Migrating to publishable and secret API keys](https://supabase.com/docs/guides/getting-started/migrating-to-new-api-keys)
- The migration does not change authorization: "The publishable key carries the same low privileges as the `anon` key, so your Row Level Security policies behave the same. User authentication through Supabase Auth is unchanged." — [Supabase Docs: Migrating to publishable and secret API keys](https://supabase.com/docs/guides/getting-started/migrating-to-new-api-keys)
- Migration steps documented: (1) create the new keys, (2) swap the publishable key in client code, (3) swap the secret key in backend code, (4) update Edge Functions (new env vars `SUPABASE_PUBLISHABLE_KEYS` and `SUPABASE_SECRET_KEYS`, each a JSON object keyed by key name, alongside legacy `SUPABASE_ANON_KEY` / `SUPABASE_SERVICE_ROLE_KEY`), (5) verify nothing uses the legacy keys — "There's no automatic usage indicator, so this is a manual check", (6) deactivate the legacy keys — "You can re-activate them if you find a client you missed, so this step is reversible." — [Supabase Docs: Migrating to publishable and secret API keys](https://supabase.com/docs/guides/getting-started/migrating-to-new-api-keys)
- Compatibility differences ("Known limitations"): new keys must be sent on the `apikey` header, not `Authorization: Bearer`; "Edge Functions need to authorize API keys in code. The `verify_jwt` check alone doesn't authenticate a caller that sends only an API key"; "The Data API's OpenAPI root, `GET /rest/v1/`, accepts only secret keys. A publishable key gets a `401` there, even though it works on table routes such as `/rest/v1/<table>`"; "Public Realtime connections last a maximum of 24 hours, unless the connection is upgraded to user-level authentication". — [Supabase Docs: API keys](https://supabase.com/docs/guides/getting-started/api-keys)
- A second, independent migration exists for user tokens: "consider moving to the JWT signing keys system as well... The new publishable and secret keys aren't JWTs, so they no longer touch your project's JWT secret. But the access tokens Supabase Auth issues to your users are still signed by that shared secret. Signing keys replace it with rotatable keys you can change without downtime. Together, the two migrations get your whole project off the shared JWT secret." — [Supabase Docs: Migrating to publishable and secret API keys](https://supabase.com/docs/guides/getting-started/migrating-to-new-api-keys)

**Rotation and revocation**

- Rotation procedure for a leaked secret / `service_role` key: fix the root cause first; (1) create a new secret key (Dashboard **Settings > API Keys** or Management API `POST /v1/projects/$PROJECT_REF/api-keys`), (2) replace the compromised key everywhere, (3) retire it — "For a secret key, delete it. For a legacy `anon` or `service_role` key, deactivate the legacy keys." "Deleting a secret key can't be undone." — [Supabase Docs: Rotate a leaked API key](https://supabase.com/docs/guides/security/rotate-leaked-api-keys) (FULL TEXT READ)
- Legacy keys can only be retired as a pair: "If the compromised key is a legacy `service_role` key, also replace the legacy `anon` key with a publishable key in your browser and mobile clients. Retiring the compromised key deactivates both legacy keys." — [Supabase Docs: Rotate a leaked API key](https://supabase.com/docs/guides/security/rotate-leaked-api-keys)
- A leaked legacy `service_role` key additionally requires revoking the JWT secret: "also revoke the legacy JWT secret. The legacy keys are JWTs signed by that secret, so anything that still trusts the secret can accept the leaked key." And do not re-enable: "re-enabling restores the compromised key." — [Supabase Docs: Rotate a leaked API key](https://supabase.com/docs/guides/security/rotate-leaked-api-keys)

### Inferences
(to be written)

### Gaps
(to be written)

## 3. Row Level Security (RLS): exact semantics and recommended policy patterns

### Takeaway
(to be written)

### Cited Findings
All quotes in this block are from [Supabase Docs: Row Level Security](https://supabase.com/docs/guides/database/postgres/row-level-security) (FULL TEXT READ as Markdown, as read on 2026-12-11) unless another source is named. NOTE (recent change): compared with the 2024–2025 version of this page, the December 2026 text is reorganised around "grants AND policies" and a mandatory pgTAP test file per table; it now opens with a "Danger" box about grants.

**Two layers: grants first, then policies**

- "Postgres runs two checks before a client touches a table. Grants decide whether a role can run an operation on the table at all. Policies decide which rows that operation applies to. Set both for every table you expose."
- Top-of-page warning: "Danger: A table in an exposed schema without RLS is readable and writable by any role with a grant on it. Enable RLS on every table in an exposed schema. On projects that still grant `anon` and `authenticated` by default, revoke those grants. Adding policies doesn't remove them."
- Default grants on existing projects: "On existing projects, a new table in `public` starts with every privilege already granted to all three roles. The default grants include `select`, `insert`, `update`, `delete`, `truncate`, `references`, `trigger`, and, on Postgres 17, `maintain`". "Adding policies doesn't take those grants back. A table protected only by policies still hands `anon` an insert path if you never revoke the grant."
- "A missing grant raises a `42501` error before any policy runs. When a request fails that your policy should allow, check the grants before you change the policy."

**What a policy is; default deny**

- "Policies are Postgres's rule engine. Each policy is attached to a table, and the policy is executed every time a table is accessed." "Think of a policy as adding a `WHERE` clause to every query."
- Default deny once enabled: "Once RLS is enabled, no data is accessible through the API when using a publishable key, until you create policies."
- Same point from the linter: "If a table has RLS enabled, but no policies exist, no data will be selectable via Supabase APIs." Supabase recommends making an intentional "no API access" table explicit: `create policy none_shall_pass on public.blog for select using (false);` — [Supabase Docs: Advisors, lint 0008_rls_enabled_no_policy](https://supabase.com/docs/guides/observability/advisors) (FULL TEXT READ)
- Policies without `enable row level security` do nothing: "Policies can be created, but will not be enforced until the table is updated to enable row level security. Failing to enable row level security is a common misconfiguration that can lead to data leaks." — [Supabase Docs: Advisors, lint 0007_policy_exists_rls_disabled](https://supabase.com/docs/guides/observability/advisors)

**What happens when RLS is off for a table in an exposed schema**

- "Tables in the `public` schema are accessible over Supabase APIs. If row level security (RLS) is not enabled on a `public` table, anyone with the project's URL can CREATE/READ/UPDATE/DELETE (CRUD) rows in the impacted table. Publicly exposing full CRUD to the internet is a critically unsafe configuration." (lint level ERROR; dashboard summary "Table publicly accessible"; ramification "Anyone with your project URL can read, edit, and delete all data in this table because Row-Level Security is not enabled.") — [Supabase Docs: Advisors, lint 0013_rls_disabled_in_public](https://supabase.com/docs/guides/observability/advisors)
- Precise wording from the Data API guide: "Tables and views exposed through the Data API without RLS can be accessed by any role with matching grants." — [Supabase Docs: Securing your API](https://supabase.com/docs/guides/api/securing-your-api) (FULL TEXT READ)
- Where RLS is and is not on by default: "Tables created through the Supabase Dashboard have RLS enabled by default. Enable RLS explicitly for tables created in the SQL Editor or through another tool". — [Supabase Docs: Securing your API](https://supabase.com/docs/guides/api/securing-your-api)

**Roles and the `TO` clause**

- "Supabase maps every request to one of the roles: `anon`: an unauthenticated request (the user is not signed in); `authenticated`: an authenticated request (the user is signed in)". These are Postgres roles used in the `TO` clause.
- "Always name the role a policy applies to, using the `to` clause." "A policy with no `to` clause applies to `public`, a role that every role is a member of, including `anon`." But: "Naming the role doesn't make an unsafe condition, such as an `auth.uid() is null` branch, safe."
- Anonymous sign-ins are NOT the `anon` role: "Using the `anon` Postgres role is different from an anonymous user in Supabase Auth. An anonymous user assumes the `authenticated` role to access the database and can be differentiated from a permanent user by checking the `is_anonymous` claim in the JWT."
- "A policy that reads `to anon using ( true )` grants every unauthenticated visitor read access to every row the role can already reach through grants. Use it only for data that is meant to be public."

**Per-command policies; USING versus WITH CHECK**

- "Write a separate policy for `select`, `insert`, `update`, and `delete`. Postgres does not accept multiple operations in one `for` clause, and a `for all` policy hides which operation each rule was meant to cover."
- SELECT → `using`; INSERT → `with check` ("The `with check` expression ensures that any new row adheres to the policy constraints, so a user cannot create a row that belongs to someone else."); UPDATE → both ("The `using` clause decides which existing rows can be updated. The `with check` clause decides what the resulting row is allowed to look like, which stops a user from reassigning `user_id` to someone else."); DELETE → `using`.
- "If no `with check` expression is defined, the `using` expression decides both which rows are visible and which new rows are allowed."
- "Caution: To perform an `UPDATE` operation, a corresponding `SELECT` policy is required. Without a `SELECT` policy, the `UPDATE` operation will not work as expected."
- How a denial shows up (useful when testing AI-written policies): a missing grant "raises `42501`"; a `with check` violation "raises `42501`"; "A `using` clause filtering the row out" "raises nothing, matches zero rows". "Never prove an allowed write with `lives_ok`. It passes when the write matched zero rows."

Canonical owner-only policy set (verbatim):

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

**Permissive versus restrictive policies**

- Permissive policies are OR-ed: "RLS policies in Postgres ... can be set to `PERMISSIVE` or `RESTRICTIVE`. Permissive policies allow actions unless explicitly restricted by a restrictive policy. When multiple permissive policies are defined for a table, they act in a cumulative manner — if any policy allows access, the access is granted. In other words, the policies compose with `OR` semantics." Risk: "Multiple permissive policies on a table can make it challenging to accurately predict and control which rows are accessible to different users. This complexity can inadvertently lead to overly permissive access configurations". — [Supabase Docs: Advisors, lint 0006_multiple_permissive_policies](https://supabase.com/docs/guides/observability/advisors)
- Restrictive policies are used as an additional must-pass gate; Supabase's documented example is requiring MFA:

```sql
create policy "Restrict updates."
on profiles
as restrictive
for update
to authenticated using (
  (select auth.jwt()->>'aal') = 'aal2'
);
```

- Another documented restrictive use: excluding anonymous-sign-in users — `using ( (select (auth.jwt()->>'is_anonymous')::boolean) is false )` `as restrictive to authenticated`. — [Supabase Docs: Advisors, lint 0012_auth_allow_anonymous_sign_ins](https://supabase.com/docs/guides/observability/advisors)

**Helper functions: `auth.uid()` and `auth.jwt()`**

- "`auth.uid()` returns `null` for any request whose JWT has no `sub` claim. That includes every `anon` request. For such a request, `auth.uid() = user_id` is never true, so a policy that compares the column alone returns no rows."
- "`auth.jwt()`" "Returns the JWT of the user making the request. Anything that you store in the user's `raw_app_meta_data` column or the `raw_user_meta_data` column will be accessible using this function." `raw_user_meta_data` "can be updated by the authenticated user using the `supabase.auth.updateUser()` function. It is not a good place to store authorization data." `raw_app_meta_data` "cannot be updated by the user, so it's a good place to store authorization data."
- Staleness trade-off of JWT-based checks: "Keep in mind that a JWT is not always up-to-date... even if you remove a user from a team and update the `app_metadata` field, that will not be reflected using `auth.jwt()` until the user's JWT is refreshed."

**Recommended patterns**

- *Owner-only*: see the canonical block above.
- *Row shared between two named users* (no helper function needed): `using ( (select auth.uid()) in (buyer_id, seller_id) )`, with the same expression in `with check` on UPDATE; "For `insert` and `delete`, check only the user who can create or remove the row... If either user could delete the row, one user could remove it for both."
- *Tenant / team membership through JWT claims*: 

```sql
create policy "User is in team"
on my_table
to authenticated
using (
  team_id = any (
    array(
      select (jsonb_array_elements_text((select auth.jwt()) -> 'app_metadata' -> 'teams'))::uuid
    )
  )
);
```

- *Membership / role stored in another table, checked through a SECURITY DEFINER helper in a non-exposed schema* (this is the Supabase-documented shape of the "separate roles table + helper function" pattern):

```sql
create function private.has_good_role()
returns boolean
language plpgsql
security definer -- will run as the creator
set search_path = '' -- every name inside must be schema-qualified
as $$
begin
  return exists (
    select 1 from public.roles_table
    where (select auth.uid()) = user_id and role = 'good_role'
  );
end;
$$;

create policy "rls_test_select"
on test_table
to authenticated
using ( (select private.has_good_role()) );
```

  Rules attached to it: "Set `search_path = ''` on every `security definer` function and schema-qualify the names inside it. Without a pinned `search_path`, a caller can point an unqualified name at their own object and run it with the function owner's privileges." and "Caution: A `security definer` function in an exposed schema is callable over the Data API with the creator's privileges. Never create one in a schema listed under "Exposed schemas" in your API settings."
- *Role-based access control (RBAC) with a dedicated roles table*: Supabase's RBAC guide creates `public.user_roles (user_id uuid references auth.users, role app_role, unique (user_id, role))` and `public.role_permissions`, enables RLS on both, gives **no** policy to `anon`/`authenticated`, copies the role into the JWT with a Custom Access Token Auth Hook, and checks it through `public.authorize(requested_permission)` declared `stable security definer set search_path = ''`. Warning in that guide: "Both tables decide what every user is allowed to do, so they need Row Level Security... Without `enable row level security`, any signed-in user could then read and write these tables, including inserting a row that grants themselves the `admin` role." — [Supabase Docs: Custom Claims & Role-based Access Control (RBAC)](https://supabase.com/docs/guides/api/custom-claims-and-role-based-access-control-rbac) (FULL TEXT READ)
- Supabase's general recommendation points at the same pattern: "We do not recommend using column-level privileges for most users. Instead, we recommend using RLS policies in combination with a dedicated table for handling user roles." — [Supabase Docs: Column Level Security](https://supabase.com/docs/guides/database/postgres/column-level-security) (FULL TEXT READ)
- *Avoiding recursive policies*: "Two tables whose policies read each other never resolve. Postgres raises `42P17`, `infinite recursion detected in policy for relation`, and the query fails for every role the policies apply to." Fix: "Break the cycle with a security definer function. It reads the membership table as its owner, so the second policy never runs and the cycle is broken":

```sql
create schema if not exists private;

create function private.user_list_ids()
returns setof uuid
language sql
security definer
set search_path = ''
stable
as $$
  select list_id from public.list_members
  where user_id = (select auth.uid())
$$;

revoke execute on function private.user_list_ids() from public;
grant usage on schema private to authenticated;
grant execute on function private.user_list_ids() to authenticated;

create policy "members read lists" on lists for select
to authenticated
using ( id in (select private.user_list_ids()) );
```

  Why it works: "the function runs as its owner, and a `security definer` function only skips RLS when its owner can. On Supabase the owner is `postgres`, which has `bypassrls`."

**Performance guidance**

- Index policy columns: "Add an index on every column your policies filter on. Postgres evaluates the policy against each candidate row, so an unindexed filter column turns a read into a sequential scan." "A column counts as indexed only when it comes first in a `btree` index."
- Wrap helper calls in `select`: use `using ( (select auth.uid()) = user_id )` instead of `using ( auth.uid() = user_id )` — "Wrapping the function causes an `initPlan` to be run by the Postgres optimizer, which allows it to "cache" the results per-statement, rather than calling the function on each row." (Only valid "if the results of the query or function do not change based on the row data.") The linter flags the unwrapped form as lint `0003_auth_rls_initplan` ("Slow security policy detected").
- Always specify `to authenticated` so the expression never runs for `anon`.
- Extra tuning rules: "Postgres evaluates a policy expression against each candidate row, so the cost scales with the rows a query scans"; add explicit filters in client queries even though they duplicate the policy; avoid joins in policy expressions (rewrite as `team_id in (select team_id from team_user where user_id = (select auth.uid()))`). — [Supabase Docs: Row Level Security performance](https://supabase.com/docs/guides/database/postgres/row-level-security-performance) (FULL TEXT READ)

**Testing is part of the documented procedure**

- The four-step procedure "for every table in an exposed schema": enable RLS and set the grants; write a policy per operation; create a `.sql` file under `supabase/tests/` "that asserts allow and deny for `select`, `insert`, `update`, and `delete`, for `anon` and `authenticated`"; run `supabase test db`. "Until the suite passes, you don't know whether the policies do what you intended."

**Bypassing RLS**

- "Use a secret key for administrative tasks that need to bypass RLS. A secret key authorizes access through the `service_role` Postgres role, which has the `bypassrls` attribute. Never use a secret key in the browser or expose it to customers." "The JWT-based `service_role` key is a legacy alternative."

**Column-level privileges (complement to RLS)**

- RLS "doesn't give you control over which columns they can access within rows"; column privileges do: `revoke update on table public.posts from authenticated; grant update (title, content) on table public.posts to authenticated;`. Caveats: "Restricted roles cannot use the wildcard operator (`*`) on the affected table"; the dashboard UI for it is "under the Feature Preview section". — [Supabase Docs: Column Level Security](https://supabase.com/docs/guides/database/postgres/column-level-security)

### Inferences
(to be written)

### Gaps
(to be written)

## 4. Pitfalls documented by Supabase (where the model fails in practice)

### Takeaway
(to be written)

### Cited Findings
(to be written)

### Inferences
(to be written)

### Gaps
(to be written)

## 5. Platform safeguards: Security Advisor lints, alerts, changed defaults (2025–2026), Auth hardening, network/SSL, backups, audit logs, compliance, shared responsibility and the production checklist

### Takeaway
(to be written)

### Cited Findings
(to be written)

### Inferences
(to be written)

### Gaps
(to be written)

## 6. Design rationale: why authorization lives in the database, stated benefits and trade-offs, and what Supabase says about AI-generated apps (Lovable, Bolt and similar)

### Takeaway
(to be written)

### Cited Findings
(to be written)

### Inferences
(to be written)

### Gaps
(to be written)

## 7. AI agents and database access: Supabase's MCP / agent security guidance

### Takeaway
(to be written)

### Cited Findings
(to be written)

### Inferences
(to be written)

### Gaps
(to be written)

## 8. How Lovable's agent is instructed to use this model (UNOFFICIAL, UNVERIFIED copies of the agent prompt — not Lovable's documented behaviour)

### Takeaway
(to be written)

### Cited Findings
(to be written)

### Inferences
(to be written)

### Gaps
(to be written)
