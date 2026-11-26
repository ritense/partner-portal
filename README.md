# Partnerportaal (POC)

> No `/etc/hosts` entry is needed, for the demo or the dev loop — in Chrome or Firefox. (Safari
> needs exactly one, and only for the plugin host; see *Where the conversation on a case comes
> from*.) Keycloak runs in dynamic-hostname mode throughout: containers reach it at
> `http://keycloak:8081/auth`, your browser and anything on the host at
> `http://localhost:8081/auth`. It mints every token's `iss` from the host of the request it is
> answering, and then refuses any token whose `iss` is not the issuer it resolves for the request
> presenting it — so a client that knows it by two names loses that argument the moment a token
> comes back to be refreshed. Valtimo's backend never notices: it validates signature and expiry
> only, and has no issuer validator anywhere in it.
>
> The containerised Partnerportaal backend (the `demo` profile) is the one component that does
> care, because it is a confidential OIDC client that both sends the browser away and redeems
> tokens itself. It knows Keycloak by exactly one name, the browser's `localhost:8081`, and makes
> that name true inside its own container by forwarding `127.0.0.1:8081` to `keycloak:8081` — see
> `backend/entrypoint.sh`. Keycloak's own hostname is deliberately left unpinned; the `keycloak`
> service's comment in `docker-compose.yaml` records what pinning it costs, in both directions.

## Prerequisites

Docker (with compose v2) is enough to *run* the demo. The dev loop additionally needs a JDK —
the Gradle toolchain is pinned to 25 — and Node with pnpm. `bash`, `curl`, `python3` and `zip`
are used by `valtimo-bootstrap/bootstrap.sh` and the two scripts under `scripts/`; macOS ships
all four.

| | Version | Pinned in |
|---|---|---|
| Docker Desktop / Engine | compose v2 | — |
| JDK | 25 | `backend/build.gradle.kts` (`jvmToolchain`) |
| Node | lts/krypton (24) | `frontend/.nvmrc` |
| pnpm | 10 | `frontend/package.json` |

Use pnpm 10 even if a newer pnpm is installed globally (`corepack pnpm@10.30.0 …`): pnpm 12 ignores
the `pnpm.overrides` in `package.json` and silently drops the security pins from the lockfile.

Give Docker at least 8 GB of memory: Valtimo, Keycloak, four Postgres instances, an object store
and a plugin host share it.

## Where a case's files live

Valtimo owns them — bytes *and* metadata — so a file uploaded in the portal and a file put on the
case through Valtimo's API are the same row in the same registry. `object-store` is the one new
service that makes that possible: Valtimo ships no local-disk backend at all, only `s3-resource`,
so an S3-compatible endpoint is its only durable store. The image is named in `docker-compose.yaml`
and nowhere else; everything that talks to it speaks plain S3 with SigV4, so swapping it for MinIO
or a real bucket is an endpoint and a credential, nothing more.

The portal holds no bucket credentials and never computes an object key. It asks Valtimo for a
signed URL, PUTs the bytes where it is told, registers the result and attaches it to the case. The
bucket itself is created by `bootstrap.sh` — the one place in this repository that needs the
store's own credentials, and a step that does not exist in a deployment where the bucket is
provisioned with the cluster.

What the portal *does* own is the live working copy of a document several people are typing into:
an append-only log of opaque Yjs updates in `pp_document` / `pp_doc_update`, because Valtimo has
no collaborative editing at any version. `Versie vastleggen` serialises that text in the browser
and registers it back with Valtimo as an ordinary file on the case, which is how the agreed text
leaves the portal's private space.

## Where the conversation on a case comes from

The **Ruggespraak** tab is not this repository's code. It is a Valtimo external plugin —
TypeScript compiled to WebAssembly, packed as `valtimo-bootstrap/plugins/ruggespraak-0.1.1.zip`
and uploaded by `bootstrap.sh` to the `plugin-host` service, which executes it in an
Extism/QuickJS sandbox. The portal renders the bundle that host serves in a sandboxed `<iframe>`
and relays its data calls; Valtimo renders the same bundle in its own case screen. The messages
live in the case document, under `content.overleg`, which is why `tsg-instroom`'s definition
carries an `overleg` property and why the conversation survives a case export.

Two names for one service, deliberately. Valtimo knows the host as
`http://plugin-host.localhost:8091`, because a host has exactly one `baseUrl` and Valtimo uses it
twice: it polls the host server-side *and* builds the browser-facing bundle URL from it — so the
name has to resolve inside compose (a network alias) and in a browser (every `*.localhost` is
loopback). The BFF has no such constraint and reaches it at `http://plugin-host:8091`
(`PP_PLUGIN_HOST_BASE_URL`, `http://localhost:8091` in the dev loop); it reuses only the *path* of
a bundle URL, never its authority.

The frame holds no credential. It is sandboxed without `allow-same-origin`, so it sits at an
opaque origin and cannot reach the portal's session; every call it makes is `postMessage`d to the
parent, posted to the BFF, and relayed with a short-lived user token the BFF mints through Valtimo
under the caller's own session. Inside the sandbox the plugin reads and writes the case as that
user, so Valtimo's PBAC is still the only thing deciding access.

That is also why its `@` picker is a permission and not a feature. The picker is
`GET /api/v1/users` made inside the sandbox *as the partner*, and 13.53.0 answers it by searching
Keycloak with its own service account and then dropping every hit the caller holds no `view_list`
on — so a role without that grant gets a 200 with an empty page, which is not a refusal, so the
plugin's service-token fallback never fires either. Both portal roles therefore hold `view_list`
(and `view`) on `com.ritense.valtimo.contract.authentication.User` in
`valtimo-bootstrap/permissions/`. It is a real widening: it lets either role search the realm's
directory by name or e-mail. There is no narrower row to write — `GET /api/management/v1/pbac/registry`
declares no fields on that resource, so no field condition applies to it.

## Form tabs: tasks that share one form

A collaborative form is a set of user tasks, not a tab in Valtimo's configuration. A user task whose
BPMN id is `form-<tab>-<sectie>` and whose process link opens a FormIO form gives its case a
portal tab `<tab>`; every such task of that `<tab>` is one section of the same form. Risicoduiding
is `form-risicoduiding-{fms,zn,farma,patienten}`, all linked to `tsg-instroom-risicoduiding`.

- **Who sees the tab:** the coördinator always; a partner only while holding one of its open tasks
  (assignee, or offered to their team and unclaimed). Valtimo lets anyone on the case read any of
  its task forms, so this rule is the portal's, and it holds for the tab list, the form API and the
  room sockets alike. A tab nobody may see answers a neutral 404.
- **When it goes:** once every task of the tab is completed — which is what vaststellen does.
- **Sections:** a panel with `properties.sectie = s` is active only while task `form-<tab>-s`
  exists on the case, and `owner` is whoever holds that task: its assignee if it names one,
  otherwise every member of the team it is offered to.

The form itself is read from the holder's own task (`GET /api/v2/process-link/task/{id}`), which
Valtimo prefills with every value on the case. The portal maps it into its own DTOs per compartment
and never forwards it. The contract:

| FormIO | Portal |
|---|---|
| first panel `properties.tabTitle` | the tab's label (required) |
| top-level `panel` | a compartment; `key` and `title` |
| panel `properties.sectie` | the section, matched to task `form-<tab>-<sectie>` |
| panel `properties.write` / `properties.read` | comma-separated clauses: `owner`, `participants`, `role:<realm role>` |
| `textarea`, `textfield` | a field; `properties.sourceKey` `doc:/…` is where its value lives |
| `datagrid` | a rijen field; its `textfield` / `day` children are text / date columns |
| `file` | a bestanden field; its `filePattern` is the allowlist the upload is checked against |

Field keys must be unique across the whole form, because Valtimo prefills by key and a repeated key
reads back empty: name them `<panel>_<field>` (the portal strips the prefix). The mapper refuses a
form that repeats one.

A `file` field is the one that puts bytes somewhere. The upload
(`POST …/forms/{form}/sections/{sectie}/fields/{veld}/files`) is authorized by the same predicate
the gereedmelding uses — may this user write this section — and then takes the Documenten tab's own
chain: sign, PUT, register, **attach to the case**. Attaching immediately rather than at
vaststellen is what lets a co-editor open the file the moment it appears in the field, since the
portal's download refuses a resource that is not on the case; the cost is that taking a file back
out of a field leaves it on the case, which is the wart the task form has too. In the room the
field holds a list of `{resourceId, naam, grootte, type}`; the write composes FormIO's nested file
shape out of it, reading each file's name and size from Valtimo's registry rather than from the
browser, and refusing a resource id the case does not have.

A case can run several form tabs at once — Teprotumumab has Risicoduiding and an Uitvoeringsplan,
whose `form-uitvoeringsplan-*` tasks a third BPMN branch creates from `/formConfig/uitvoeringsplan`.
Each tab has its own visibility, rooms, threads, gereedmeldingen and vaststellen; tabs are ordered by
key, after the first Valtimo tab. Two rules keep them from colliding, and `FormDefinitionTest`
(through `FormBundleCheck`) enforces both on the bundle, with every other rule above: all tasks of
one tab link to the **same form**, and no two forms write the **same path** (or one nested in the
other), since vaststellen of one would overwrite the other. They are bundle checks, not runtime
ones: a form edited later in Valtimo's own form builder is not re-checked.

Gereedmelden and vaststellen still write through `PUT /api/v1/document`. A form task also opens in
Valtimo's own UI; submitting it there completes the task without the portal's co-editing.

## Two loops

```bash
docker compose up -d                 # infra only; run backend with ./gradlew bootRun and frontend with corepack pnpm@10.30.0 dev
docker compose --profile demo up -d  # everything, including both PP containers
```

One wrinkle in the infra-only loop: a pre-signed URL names the object store as
`object-store:9000` and cannot be re-pointed, because the signature covers the `Host` header. A
backend running on the host cannot resolve that name, so it connects to the published port
instead (`partnerportal.object-store.connect-to`, default `127.0.0.1:9000`) and sends the URL
unchanged — the JVM equivalent of the `curl --resolve` the bootstrap and check scripts already do
for themselves. The demo profile sets it empty.

Either way, run the bootstrap once the world is up:

```bash
./valtimo-bootstrap/bootstrap.sh   # bucket, plugin host, case definition, permissions, seed cases
./scripts/smoke.sh                 # the acceptance test — see below
./scripts/check-files.sh           # the Valtimo file round trip, on its own
```

`smoke.sh` is the acceptance test for the whole slice: if it prints `All checks passed`, the
claim the demo makes is true of the running system. It drives the real Keycloak login for all five
personas and then asserts, end to end against the running stack:

| | |
|---|---|
| the case list | each partner sees exactly their own cases, at least two see *different* ones, the coördinator sees a strict superset of both, an anonymous request is 401 |
| case detail | a participant opens a case and gets its `Betrokken:` line; a non-participant is 403; anonymous is 401 |
| the Documenten tab | the seeded files are listed, download byte for byte, and a resource id is refused through a case it is not attached to |
| upload | a partner uploads, a *second* partner sees the row in their own session, the same POST without `X-XSRF-TOKEN` is refused, and a non-participant cannot upload at all |
| the editor | `POST .../session` is get-or-create (twice is one id, two partners is one room), a non-participant is 403, an unauthenticated WebSocket handshake is 401, and one from a foreign origin is 403 |
| a form's bijlagen | the section's holder attaches a file to a `file` field and it lands on the case itself; an extension the form does not declare is 415, a partner who does not write the section is 403, gereedmelden writes the file under the registry's own name, and a resource id the case does not have is 400 |
| versions | committing writes a read-only snapshot onto the case and moves the live row off `concept` onto the number it just committed; a non-participant cannot commit |
| comments | one partner's comment reaches another's thread, attributed to the username rather than to Keycloak's `sub`, with an unread count that is a fact about one reader; a non-participant can neither read nor write |
| tasks | each persona's Mijn taken holds only their own organisation's tasks and matches the Dossiers badge, two partners share no task, a case's Taken tab spans organisations, a non-participant gets a neutral 404; claiming another organisation's task or without `X-XSRF-TOKEN` is refused, a file not uploaded for the task cannot be attached, and claim → upload → submit completes the task: one fewer open, one more afgerond, one more document |
| the plugin tab | the case detail carries `gesprek` as an `external_plugin` tab on the ruggespraak bundle, a participant gets a bundle URL on the plugin host and a non-participant a neutral 404; and the conversation round-trips through the relay — one partner posts, a *second* partner reads the same message back, the `@` picker finds the coordinator under the partner's own token, a non-participant is 404 and a call without `X-XSRF-TOKEN` is 403 |

`check-files.sh` is the narrower one: it proves `pre-signed URL → PUT → register → attach →
relatedFiles` round-trips through Valtimo against the object store, in both directions and for a
participant, a non-participant and `admin`. Run it when something about files looks wrong, before
suspecting the portal.

Read `docs/demo.md` before giving the demo — it is the runbook, including what to do twenty
minutes beforehand and the list of things this build deliberately does not do.

| | URL | Login |
|---|---|---|
| Partnerportaal | http://localhost:3000 | see Personas below |
| Valtimo (ZIN) | http://localhost:4200 | `admin` / `admin` |
| Keycloak | http://localhost:8081/auth | `admin` / `admin` |
| Plugin host | http://localhost:8091/health | none — no UI of its own |

Chrome and Firefox resolve `plugin-host.localhost` to loopback by themselves, which is what makes
the Ruggespraak tab draw. Safari does not: it needs `127.0.0.1 plugin-host.localhost` in
`/etc/hosts`. That is the one `/etc/hosts` line this repository has not engineered away, and only
for one browser.

## Personas

| Login | Organisatie | Team | Dossiers | Open taken |
|---|---|---|---|---|
| `j.jansen@farmabv.nl` | Farma BV | `farma` | 3 | 8 (4 formuliertaken) |
| `m.devries@neurologie.nl` | Beroepsvereniging Neurologie | `fms` | 3 | 6 (3 formuliertaken) |
| `s.bakker@zn.nl` | Zorgverzekeraars Nederland | `zn` | 3 | 7 (4 formuliertaken) |
| `p.willems@hoofdpijnvereniging.nl` | Patiëntenvereniging Hoofdpijn | `patienten` | 3 | 4 (2 formuliertaken) |
| `r.dekker@zinl.nl` | Zorginstituut Nederland (coördinator) | — | 4 | 0 |

Each organisation is a Valtimo team (`valtimo-bootstrap/teams.json`); a task offered to the
team can be claimed by any of its members. The open-task counts are after a reset; Jansen also
has one completed task, seeded on Velatrimab. *Formuliertaken* are the form tasks
(`form-<tab>-<sectie>`): the Risicoduiding sections on every case, and the Uitvoeringsplan sections
for Bakker and Jansen on Teprotumumab. They are assigned to a section's behandelaar and completed by
vaststellen of their form; the Taken pages list them read-only and link to the form tab. Willems is
also a participant on Olaritinib without a section, so that case has no Risicoduiding tab for them.

Tasks are Valtimo's user tasks, read and acted on through the portal's backend. **Taken** in the
menu lists the organisation's open tasks and the ones the persona completed; every case has a
**Taken** tab with the open and completed tasks of all its participants. A task opens on its own
page with its Valtimo FormIO form, read-only until the persona claims it with **Taak oppakken**.
**Taak afronden** submits the form to Valtimo, which completes the task and writes the answers
into the case; attachments in the form become ordinary case files, visible on the Documenten tab.

Password for all five: `demo`. The coördinator is on no case's `participants`: they see every case
of the definition through a second Valtimo role whose permissions carry no condition at all, which
is why their list is a superset of everyone else's rather than another slice of it.

There is no persona switcher — run them in separate browser profiles side by side, which shows two
partners' views at the same time instead of alternating.

In the demo profile, `POST /api/demo/reset` re-runs the bootstrap script from inside the
`pp-backend` container, restoring the seed data after cases have been changed in the Valtimo UI —
and then clears the portal's own documents, versions and comments, because the bootstrap has just
given every case and every file a new id. Without that second half the next open of a seeded
`.docx` would replay the last rehearsal's typing instead of importing the file again.

It is the one endpoint exempt from CSRF, which is a deliberate pair of decisions worth stating
together: the exemption is safe because the call is an operator's `curl` from a terminal — no
session, no cookie, nothing to forge — and the thing actually gating it is `@Profile("demo")`, so
the route does not exist outside the demo image. Every other non-GET in the app carries the
`X-XSRF-TOKEN` header the SPA reads off the `XSRF-TOKEN` cookie.

## About the credentials in this repository

Every secret here is a throwaway fixture, committed on purpose so that one `docker compose up`
reproduces the demo with no out-of-band setup: the Keycloak realm export
(`imports/keycloak/realm.json`) carries the `partner-portal` client secret and all five persona
passwords, `docker-compose.yaml` carries Valtimo's m2m client secret, the plugin encryption key,
the plugin host's `ADMIN_TOKEN` (the HMAC secret behind every Valtimo→host call, handed to Valtimo
by `bootstrap.sh` when it registers the host) and the object store's access and secret keys, and
`backend/src/main/resources/application.yml` repeats the client secret as a default. None of them
is a credential for anything that exists outside this repository, and none of them is reachable
from outside a developer's laptop.

They are also the reason this is not a template for anything real. A deployment would take all
of them from the environment (every one is already `${VAR:-default}`-shaped), and the five
personas, the case definition and the seed cases under `valtimo-bootstrap/` are invented — see
`docs/demo.md`. The portal is a POC for the ZIN IMS/TSG tender and is meant to be thrown away.

## Licence

The Kotlin sources carry EUPL-1.2 headers, enforced by `spotlessCheck`, and the TypeScript ones
carry the same header enforced by `eslint-plugin-header` — matching Valtimo's own licence. Every
third-party dependency added for the editor is permissive (Yjs, Tiptap's core, mammoth: MIT or
BSD-2-Clause); nothing here needs a subscription or a hosted service. The repository itself is
private and unreleased; nothing here is published.
