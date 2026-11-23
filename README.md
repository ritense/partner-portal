# Partnerportaal (POC)

> No `/etc/hosts` entry is needed, for the demo or the dev loop. Keycloak runs in dynamic-hostname mode throughout: containers
> reach it at `http://keycloak:8081/auth`, your browser and anything on the host at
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

Give Docker at least 8 GB of memory: Valtimo, Keycloak, three Postgres instances and an object
store share it.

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
./valtimo-bootstrap/bootstrap.sh   # bucket, case definition, permissions, seed cases and their files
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
| versions | committing writes a read-only snapshot onto the case and moves the live row off `concept` onto the number it just committed; a non-participant cannot commit |
| comments | one partner's comment reaches another's thread, attributed to the username rather than to Keycloak's `sub`, with an unread count that is a fact about one reader; a non-participant can neither read nor write |
| tasks | each persona's Mijn taken holds only their own organisation's tasks and matches the Dossiers badge, two partners share no task, a case's Taken tab spans organisations, a non-participant gets a neutral 404; claiming another organisation's task or without `X-XSRF-TOKEN` is refused, a file not uploaded for the task cannot be attached, and claim → upload → submit completes the task: one fewer open, one more afgerond, one more document |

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

## Personas

| Login | Organisatie | Team | Dossiers | Open taken |
|---|---|---|---|---|
| `j.jansen@farmabv.nl` | Farma BV | `farma` | 2 | 1 (Productinformatie aanleveren) |
| `m.devries@neurologie.nl` | Beroepsvereniging Neurologie | `fms` | 3 | 1 (Plaatsbepaling in de behandelrichtlijn) |
| `s.bakker@zn.nl` | Zorgverzekeraars Nederland | `zn` | 3 | 0 |
| `p.willems@hoofdpijnvereniging.nl` | Patiëntenvereniging Hoofdpijn | `patienten` | 1 | 0 |
| `l.vandijk@cbg-meb.test` | CBG-MEB | `cbg` | 0 | 0 |
| `h.mulder@ziekenhuizen.test` | Ziekenhuizen (NVZ/NFU) | `ziekenhuizen` | 0 | 0 |
| `r.dekker@zinl.nl` | Zorginstituut Nederland (coördinator) | — | 4 | 5 (3× Inbreng partijen vaststellen, Reviewronde vaststellen, Check directe toelating) |

In Valtimo (http://localhost:4200) `admin` has every right and can see, fill in and complete everything.

Each organisation is a Valtimo team (`valtimo-bootstrap/teams.json`); a task offered to the team can be claimed by any of its members.

The case is `tsg-instroom` from the `tsg-instroom-case` repository: `valtimo-bootstrap/case` is
generated there by `tools/build.py --zonder-meldingen --zonder-chat --naar <this repo>/valtimo-bootstrap/case`
(no mail and no Chat tab, because this stack runs a bare Valtimo), and so are the form definitions
`backend/src/main/resources/forms/tsg-instroom.<formulier>.form.json` (`dist/portaal/`). Do not edit them here.

A party becomes a participant of a case the moment it is involved — in the rapid review, a review
round, an extra process step, a decision round or as the action holder of a control measure. The
process then looks it up in the party register, the decision table `tsg-partijen` (contact person
and e-mail address, which is the login and the behandelaar of its sections), and adds it to
`participants`. After a reset: Velatrimab and Semaglutide wait for the rapid review input,
Olaritinib too, and Teprotumumab has a review round running *na elkaar* (first the
Beroepsvereniging, then Zorgverzekeraars Nederland).

A case can carry several forms of sections, each a tab: **Risicoduiding** (the rapid review input,
one section per party with only that party's criteria) and **Reviewronde** (one section per
reviewer; *na elkaar* opens the next section only when the previous one is gereed). Each form has
one task for the Zorginstituut (*Inbreng partijen vaststellen*, *Reviewronde vaststellen*), which
vaststellen on the tab completes — or which can be completed in Valtimo or on the portal's task
page, after which the form is closed. Valtimo shows the same tabs as the values per party. The
case's **Taken** tab is the portal's own.

Tasks are Valtimo's user tasks, read and acted on through the portal's backend. **Taken** in the
menu lists the organisation's open tasks and the ones the persona completed; every case has a
**Taken** tab with the open and completed tasks of all its participants. A task opens on its own
page with its Valtimo FormIO form, read-only until the persona claims it with **Taak oppakken**.
**Taak afronden** submits the form to Valtimo, which completes the task and writes the answers
into the case; attachments in the form become ordinary case files, visible on the Documenten tab.

Password for all seven: `demo`. The coördinator is on no case's `participants`: they see every case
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
passwords, `docker-compose.yaml` carries Valtimo's m2m client secret, the plugin encryption key
and the object store's access and secret keys, and `backend/src/main/resources/application.yml`
repeats the client secret as a default. None of them is a credential for anything that exists
outside this repository, and none of them is reachable from outside a developer's laptop.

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
