# Demo runbook

A draft. Everything factual here is verified against the running system; the *ordering* and the
emphasis are a proposal — correct them to suit the room.

The demo makes one claim, and everything else is in service of it:

> The Partnerportaal holds no case data and makes no access decision. A partner sees exactly the
> cases they participate in because Valtimo's authorisation rules filtered them in the database —
> not because the portal asked nicely.

---

## Before the room

Twenty minutes ahead, not five.

```bash
cd partner-portal-poc
docker compose --profile demo down -v          # wipes the databases
docker compose --profile demo up -d --build
# wait ~2 minutes for Valtimo to migrate and Keycloak to import the realm
./valtimo-bootstrap/bootstrap.sh
./scripts/smoke.sh                             # must print "All checks passed."
```

`down -v` matters: it resets Valtimo's case counter so the cases open at `ZAAK-2026-0001` through
`0004` instead of whatever number the last rehearsal left behind.

Then:

- **Log in fresh in both browser profiles.** Keycloak expires an idle SSO session after 30 minutes.
  The portal recovers gracefully — it sends you back to the login screen rather than hanging — but
  you do not want to type a password in front of an audience.
- Open two browser profiles side by side: **Jansen** (Farma BV) and **Bakker** (Zorgverzekeraars
  Nederland). Not two tabs — two profiles, so both sessions are live at once.
- Have a third window on Valtimo at `http://localhost:4200`, logged in as `admin`.

| | URL | Login |
|---|---|---|
| Partnerportaal | http://localhost:3000 | personas below, password `demo` |
| Valtimo (ZIN's side) | http://localhost:4200 | `admin` / `admin` |
| Keycloak | http://localhost:8081/auth | `admin` / `admin` |

| Persona | Organisatie | Dossiers |
|---|---|---|
| `j.jansen@farmabv.nl` | Farma BV | 3 |
| `m.devries@neurologie.nl` | Beroepsvereniging Neurologie | 3 |
| `s.bakker@zn.nl` | Zorgverzekeraars Nederland | 3 |
| `p.willems@hoofdpijnvereniging.nl` | Patiëntenvereniging Hoofdpijn | 2 |

---

## 1. The opening shot — two partners, one portal

Both browser windows on screen at once, both on Dossiers.

Jansen sees Velatrimab, Semaglutide and Teprotumumab. Bakker sees Velatrimab, **Olaritinib** and
Teprotumumab. Same URL. Same code. Same deployment.

> "Neither window is a different build or a different configuration. They are the same portal. The
> only thing that differs is who is logged in."

Let that sit before explaining it. The point lands visually before it lands technically.

## 2. The filters

Stay in Jansen's window.

- **Soort dossier** → Horizonscan: two rows, footer updates
- **Alleen met open taken**: narrows to cases waiting on *him*, not on his organisation
- Type `velatrimab` in **Zoeken in dossiers**

Worth saying out loud: the filtering happens server-side, and the dropdown options are computed
from the full result set — so choosing a filter never empties the dropdown that produced it.

## 3. The answer — where the rule lives

Switch to Valtimo. **Toegangsbeheer → Rollen → ROLE_EXTERNAL_PARTNER**.

Show the permission on `JsonSchemaDocument` with the condition: `$.participants` **list_contains**
`${currentUsername}`.

> "This is the whole access model. The portal never sees a case it isn't allowed to see — it isn't
> filtered out of the response, it is never in the query result. The rule is evaluated in the
> database, inside the search itself."

Then the line that usually ends the question:

> "If I removed the portal's code entirely and called Valtimo's API directly with Jansen's token,
> I would get the same three cases."

This is the moment the demo exists for. Don't rush it.

## 4. Runtime configuration — no rebuild, no redeploy

**Instellingen → Dossiers → TSG-instroom.**

Pick one and do it live:

- **Add a column.** The case list is configuration: `Naam`, `Zaaknummer`, `Soort`, `Status`,
  `Aangemaakt`, `Bijgewerkt`. Add one, reload the portal, it's there.
- **Change a status.** The four statuses — Intake, Beoordeling, Aanvullende informatie, Afgerond —
  carry their own titles and colours. Rename one or recolour it; the tag in the portal follows.

> "Nothing was rebuilt and nothing was redeployed. A functional administrator at ZIN does this,
> not a developer, and not in a release."

## 5. The process

**Instellingen → Processen → tsg-instroom**, in the BPMN modeler.

Show the inclusive gateway: which parties are asked for input is driven by the case itself, so a
Horizonscan involving three parties creates three tasks and one involving two creates two.

Be honest about versioning — somebody will ask, and the answer is better volunteered:

> "A changed process applies to new cases. Cases already running stay on the version they started
> on. That's deliberate: you don't want a case changing shape underneath the people working it."

---

## The three questions you will be asked

**"How do you know the insurer cannot see a case they're not part of?"**
Section 3. The rule is in Valtimo, evaluated in SQL, and the portal couldn't leak a case it was
never sent. If pressed: the portal's own source contains no participant logic at all — the only
Valtimo-side names in it are in one configuration file.

**"How quickly can you change a form or a field?"**
Section 4, done live. Configuration, by an administrator, without a release.

**"What if ZIN's process changes?"**
Section 5, with the versioning caveat stated before they find it.

---

## If something breaks

**The Dossiers list doesn't load.** Almost certainly an expired session. Reload — you'll get the
login screen. Log in and continue.

**A case looks wrong after someone edited it.** `POST /api/demo/reset`, or
`./valtimo-bootstrap/bootstrap.sh` from the host. Both re-run the same bootstrap and restore the
four seed cases.

**Nothing responds at all.** `docker compose --profile demo ps` — all eight services should be
running. `./scripts/smoke.sh` tells you in fifteen seconds whether the stack is sound, and names
the persona that failed.

---

## What this build deliberately does not do

Say these before you're caught by them. Each was a decision, not an omission.

- **No case detail.** The list is real; opening a case is the next slice.
- **No notifications.** The bell has no count, on purpose — a fake number is a question you can't
  answer.
- **No persona switcher.** Two browser profiles instead, which shows two partners at once rather
  than alternating.
- **No new case from the portal.** Cases start at ZIN in this slice.
- **Paging.** The list fetches up to 200 cases, so the footer count is exact at demo scale.

It is a proof of concept, and the thing being proved is the architecture — not the code, which is
throwaway.
