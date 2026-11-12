# Partnerportaal (POC)

> No `/etc/hosts` entry is needed. Keycloak runs in dynamic-hostname mode: containers reach it at
> `http://keycloak:8081/auth` and your browser at `http://localhost:8081/auth`, and it advertises
> whichever host the request arrived on. Valtimo's backend validates signature and expiry only —
> it has no issuer validator — so the two names coexist.

## Run

```bash
docker compose up -d          # Keycloak, Valtimo, databases
./valtimo-bootstrap/bootstrap.sh   # case definition, permissions, seed cases
```

| | URL | Login |
|---|---|---|
| Partnerportaal | http://localhost:3000 | `j.jansen@farmabv.nl` / `demo` |
| Valtimo (ZIN) | http://localhost:4200 | `admin` / `admin` |
| Keycloak | http://localhost:8081/auth | `admin` / `admin` |
