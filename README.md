# Partnerportaal (POC)

> No `/etc/hosts` entry is needed. Keycloak runs in dynamic-hostname mode throughout: containers
> reach it at `http://keycloak:8081/auth`, your browser and anything on the host at
> `http://localhost:8081/auth`. For a browser login, the token's issuer is pinned to whichever
> host made the *original* authorization request — always the browser's `localhost:8081` — no
> matter which host later redeems the code. Valtimo's backend validates signature and expiry
> only — it has no issuer validator — so it never notices which URL a token was minted against.
> The containerised Partnerportaal backend (the `demo` profile) *does* validate the issuer,
> because it is a confidential OIDC client; it solves the two-hostname problem not by pinning
> Keycloak's hostname (that breaks Valtimo's own OIDC client — see the `keycloak` service's
> comment in `docker-compose.yaml`) but by building its own `ClientRegistration` by hand:
> `localhost:8081` for the issuer and the one URL the browser itself navigates to, `keycloak:8081`
> for the token/JWKS/userinfo calls it makes itself.

## Two loops

```bash
docker compose up -d                 # infra only; run backend with ./gradlew bootRun and frontend with pnpm dev
docker compose --profile demo up -d  # everything, including both PP containers
```

Either way, run the bootstrap once the world is up:

```bash
./valtimo-bootstrap/bootstrap.sh   # case definition, permissions, seed cases — also the demo reset
```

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
