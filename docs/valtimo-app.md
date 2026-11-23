# Documenten samen bewerken in Valtimo

The portal backend doubles as a **Valtimo app** (an external plugin of kind `APP`). Valtimo shows
it as the case tab *Documenten samen bewerken*: the case's files, a PDF preview of each, and the
portal's own editor for the editable ones. A coordinator in Valtimo and a partner in the portal
type into the same document, because both write into the same update log (`pp_doc_update`).

## How it fits together

| Piece | Where |
|---|---|
| Host routes Valtimo calls (`/health`, `/api/host/**`), HMAC-signed | `valtimoapp/ValtimoAppHostController.kt` |
| Manifest, bundle relay and `/data` (`/plugins/tsg-documenten/{version}/…`) | `valtimoapp/ValtimoAppPublicController.kt` |
| Documents, rooms, polling, versions, as the Valtimo user | `valtimoapp/ValtimoAppDocumentService.kt`, `ValtimoAppGateway.kt` |
| The tab itself (React, TipTap, Yjs, pdf.js) | `frontend/src/valtimo-app/`, built by `vite.valtimo-app.config.ts` |
| Registration, configuration and case tab in Valtimo | `valtimo-bootstrap/valtimo-app.py` (run by `bootstrap.sh`) |

- **No socket in Valtimo.** The tab runs in a sandboxed iframe whose only line out is Valtimo's
  parent proxy. It polls for updates about once a second and posts its own edits. The backend
  relays those edits straight to the portal's sockets, so the portal sees a Valtimo edit at once
  and Valtimo sees a portal edit within about a second. Presence (carets) is portal-only.
- **Rights.** Every data call carries a Valtimo user token, which the backend checks with Valtimo
  (`/api/v1/external-plugin/user-token/introspect`). Valtimo is then asked *as that user*, so the
  user's PBAC applies, and only on the endpoints the manifest declares.
- **Preview.** Gotenberg converts the file to PDF and pdf.js draws it. Chrome shows no PDF viewer
  in a sandboxed frame.
- **Versie vastleggen** in Valtimo stores the same `… vN.html` and PDF/A on the case as the portal does.

## Running it locally

1. `docker compose --profile demo up -d`. The compose file sets
   `VALTIMO_EXTERNALPLUGIN_ALLOWPLAINTEXTHOSTTRANSPORT=true` on Valtimo, and the secret and
   bundle URL on pp-backend.
2. `bootstrap.sh` registers the app at the end. To register again later, run
   `python3 valtimo-bootstrap/valtimo-app.py`, with `VALTIMO_URL`/`KEYCLOAK_URL` for a host run and
   `VALTIMO_APP_FRONTEND_ORIGINS` when Valtimo's frontend is not on `http://localhost:4200`.
3. **One hosts line on the laptop:** `127.0.0.1 pp-backend`. Valtimo's backend and the browser
   both use the app's base URL (`http://pp-backend:8090`), and the browser loads the tab and posts
   its data there directly.

After pp-backend restarts, the tab stays blank for up to a minute. The browser may only frame it
from the origins Valtimo announces, and Valtimo re-announces them on its next poll.
