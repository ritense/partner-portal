# Partnerportaal (POC)

> No `/etc/hosts` entry is needed. Keycloak runs in dynamic-hostname mode throughout: containers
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
are used by `valtimo-bootstrap/bootstrap.sh` and `scripts/smoke.sh`; macOS ships all four.

| | Version | Pinned in |
|---|---|---|
| Docker Desktop / Engine | compose v2 | — |
| JDK | 25 | `backend/build.gradle.kts` (`jvmToolchain`) |
| Node | lts/krypton (24) | `frontend/.nvmrc` |
| pnpm | 10 | `frontend/package.json` |

Give Docker at least 8 GB of memory: Valtimo, Keycloak and three Postgres instances share it.

## Two loops

```bash
docker compose up -d                 # infra only; run backend with ./gradlew bootRun and frontend with pnpm dev
docker compose --profile demo up -d  # everything, including both PP containers
```

Either way, run the bootstrap once the world is up:

```bash
./valtimo-bootstrap/bootstrap.sh   # case definition, permissions, seed cases — also the demo reset
./scripts/smoke.sh                 # logs in as all four personas and asserts they see different cases
```

`smoke.sh` is the acceptance test for the whole slice: if it prints `All checks passed`, the
claim the demo makes is true of the running system. Read `docs/demo.md` before giving the demo —
it is the runbook, including what to do twenty minutes beforehand.

| | URL | Login |
|---|---|---|
| Partnerportaal | http://localhost:3000 | see Personas below |
| Valtimo (ZIN) | http://localhost:4200 | `admin` / `admin` |
| Keycloak | http://localhost:8081/auth | `admin` / `admin` |

## Personas

| Login | Organisatie | Dossiers |
|---|---|---|
| `j.jansen@farmabv.nl` | Farma BV | 3 |
| `m.devries@neurologie.nl` | Beroepsvereniging Neurologie | 3 |
| `s.bakker@zn.nl` | Zorgverzekeraars Nederland | 3 |
| `p.willems@hoofdpijnvereniging.nl` | Patiëntenvereniging Hoofdpijn | 2 |

Password for all four: `demo`. There is no persona switcher — run them in separate browser
profiles side by side, which shows two partners' views at the same time instead of alternating.

In the demo profile, `POST /api/demo/reset` re-runs the bootstrap script from inside the
`pp-backend` container, restoring the seed data after cases have been changed in the Valtimo UI.

## About the credentials in this repository

Every secret here is a throwaway fixture, committed on purpose so that one `docker compose up`
reproduces the demo with no out-of-band setup: the Keycloak realm export
(`imports/keycloak/realm.json`) carries the `partner-portal` client secret and all four persona
passwords, `docker-compose.yaml` carries Valtimo's m2m client secret and plugin encryption key,
and `backend/src/main/resources/application.yml` repeats the client secret as a default. None of
them is a credential for anything that exists outside this repository, and none of them is
reachable from outside a developer's laptop.

They are also the reason this is not a template for anything real. A deployment would take all
of them from the environment (every one is already `${VAR:-default}`-shaped), and the four
personas, the case definition and the seed cases under `valtimo-bootstrap/` are invented — see
`docs/demo.md`. The portal is a POC for the ZIN IMS/TSG tender and is meant to be thrown away.

## Licence

The Kotlin sources carry EUPL-1.2 headers, enforced by `spotlessCheck`, matching Valtimo's own
licence. The repository itself is private and unreleased; nothing here is published.
