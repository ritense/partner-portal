# Demo runbook

Everything factual here is verified against the running system; the *ordering* and the emphasis
are a proposal — correct them to suit the room.

The demo makes two claims. The first one is the architecture:

> The Partnerportaal holds no case data and makes no access decision. A partner sees exactly the
> cases they participate in because Valtimo's authorisation rules filtered them in the database —
> not because the portal asked nicely.

The second is what that architecture turns out to allow:

> The files on a case are Valtimo's — the same registry on both sides, whichever door they came
> in through. Only the live, half-finished text is the portal's, because that is the one thing
> Valtimo has no word for. Several partners type into it at once and nobody presses save.

Sections 1–3 prove the first. Sections 4–9 prove the second. Section 10 puts both to work: a
partner completes Valtimo's task on Valtimo's form, and the attachment lands on the case.
Sections 11–12 are the configuration story and are the easiest to cut if the room is short.

---

## Before the room

Twenty minutes ahead, not five.

```bash
cd partner-portal-poc
docker compose --profile demo down -v          # wipes the databases and the object store
docker compose --profile demo up -d --build
# wait ~2 minutes for Valtimo to migrate and Keycloak to import the realm
./valtimo-bootstrap/bootstrap.sh
./scripts/smoke.sh                             # must print "All checks passed."
docker compose --profile demo down -v          # and once more: undo what the smoke test did
docker compose --profile demo up -d
# wait ~2 minutes again
./valtimo-bootstrap/bootstrap.sh
```

`down -v` matters twice over. It resets Valtimo's case counter, so the cases open at
`ZAAK-2026-0001` through `0004` instead of whatever number the last rehearsal left behind — and it
empties the portal's own database, so the seeded `.docx` opens as a fresh document rather than
with the previous rehearsal's typing still in it.

`smoke.sh` is not decoration: it logs all five personas in, opens a case, lists its files, uploads
one, opens an editing session, commits a version and posts a comment — and on the task side checks
that every persona is offered only their own organisation's tasks, that nobody can claim, complete
or upload to a task that is not theirs, and then claims and completes one Farma task with an
attachment. If it passes, everything in sections 1–10 works on *this* machine right now.

That last part is why the stack is reset once more after it: the smoke test really completes a
Farma task on Velatrimab and claims one for De Vries, so without the reset Jansen would walk into
section 10 one task short. It has to be the full `down -v`, not `/api/demo/reset`: the demo reset
re-seeds the cases, which would number them from `ZAAK-2026-0005`. The second bootstrap is the same
script the smoke test just passed against, so the stack you present is the one that was checked.

Then:

- **Log in fresh in both browser profiles.** Keycloak ends an idle SSO session after 30 minutes.
  A live session now survives as long as you keep using it — but you do not want to type a
  password in front of an audience.
- Open two browser profiles side by side: **Jansen** (Farma BV) and **Bakker** (Zorgverzekeraars
  Nederland). Not two tabs — two profiles, so both sessions are live at once and the two people in
  the document are genuinely two people.
- Have a third window on Valtimo at `http://localhost:4200`, logged in as `admin`.
- Have a terminal open. Section 10 uses it to show a task's answers in Valtimo's database, and
  section 6 has an optional API call for the files.

| | URL | Login |
|---|---|---|
| Partnerportaal | http://localhost:3000 | personas below, password `demo` |
| Valtimo (ZIN's side) | http://localhost:4200 | `admin` / `admin` |
| Keycloak | http://localhost:8081/auth | `admin` / `admin` |

| Persona | Organisatie | Rol | Dossiers |
|---|---|---|---|
| `j.jansen@farmabv.nl` | Farma BV | farmaceut | 3 |
| `m.devries@neurologie.nl` | Beroepsvereniging Neurologie | beroepsgroep | 3 |
| `s.bakker@zn.nl` | Zorgverzekeraars Nederland | zorgverzekeraars | 3 |
| `p.willems@hoofdpijnvereniging.nl` | Patiëntenvereniging Hoofdpijn | patiëntenorganisatie | 3 |
| `r.dekker@zinl.nl` | Zorginstituut Nederland | coördinator | 4 |

The case everything below happens on is **Velatrimab – niet-kleincellig longcarcinoom**. Jansen,
De Vries and Bakker are on it; Willems is not, which is what makes section 3 land.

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
- **Alleen met open taken**: narrows to cases with a task open for his organisation, Farma BV
- Type `velatrimab` in **Zoeken in dossiers**

Worth saying out loud: the filtering happens server-side, and the dropdown options are computed
from the full result set — so choosing a filter never empties the dropdown that produced it.

## 3. Opening a case

Still in Jansen's window. Clear the search and click **Velatrimab**.

The case opens on **Gegevens**: *Aanvraag* and *Risicoduiding*, five cards, a table of
beheersacties. None of that layout is in the portal's code. The tabs, the cards, their icons and
widths, every label and every date format are Valtimo widget configuration; the portal asks Valtimo
for the case's widgets and their values, and draws what comes back.

> "The portal has never heard of an ATC-code or a budget impact. Somebody at ZIN put those fields
> on this screen, in Valtimo, and the portal renders whatever they configure."

Now the access point, on the detail page this time. Open **Semaglutide** in Jansen's window, copy
the URL, and paste it into Bakker's window.

Bakker gets *Dit dossier is niet gevonden.* — not a 403, not an empty page with a title, and
certainly not the data. Valtimo's PBAC refused the case, and the portal answers the same way for a
case that doesn't exist, so even its existence isn't confirmed.

> "Guessing an id gets you nothing. The detail page is filtered by exactly the same rule as the
> list."

The breadcrumb's **Dossiers** goes back to the list with its filters intact.

## 4. The answer — where the rule lives

Switch to Valtimo. **Toegangsbeheer → Rollen → ROLE_EXTERNAL_PARTNER**.

Show the permission on `JsonSchemaDocument` with the condition: `$.participants` **list_contains**
`${currentUsername}`.

> "This is the whole access model. The portal never sees a case it isn't allowed to see — it isn't
> filtered out of the response, it is never in the query result. The rule is evaluated in the
> database, inside the search itself."

Then the line that usually ends the question:

> "If I removed the portal's code entirely and called Valtimo's API directly with Jansen's token,
> I would get the same three cases."

This is the moment the first half of the demo exists for. Don't rush it.

If someone reads the role closely: `ROLE_EXTERNAL_PARTNER` is a composite that includes
`ROLE_USER`. Valtimo only serves its widget endpoints to `ROLE_USER` at the HTTP layer, so the case
detail needs it. It grants no data — every widget call still goes through the same PBAC rule, which
is why Bakker's request above was refused.

Worth adding, because it is what sections 5–9 rest on: the same rule governs the documents. There
is no second permission for files. A file is visible because the case is, and that is one rule to
reason about rather than two to keep in step.

---

## 5. The Documenten tab

Back in Jansen's window, click **Velatrimab – niet-kleincellig longcarcinoom**, then the
**Documenten** tab.

Above the tabs: breadcrumb, title, zaaknummer, status tag, and the `Betrokken:` line naming each
organisation with its role.

Worth one sentence, because it is the join between the two halves of this demo: **Documenten is
Valtimo's own Documents tab**, configured next to *Gegevens*, *Samenvatting* and *Taken* and
filtered by the same permission model section 4 just showed. Valtimo draws its file list for it; the
portal draws the collaborative Documenten over the same files. *Taken* is a widgets tab holding one
custom widget the portal draws as the task cards. The portal does not decide that these tabs exist —
it only knows how to draw them.

The table is the files on this case **in Valtimo** — `Naam`, `Status`, `Versie`,
`Laatst gewijzigd door`, `Datum`:

| | |
|---|---|
| `Risicoprofiel medicijn X.docx` | Bewerkbaar — the one section 7 types into |
| `Bijsluiter.docx` | Bewerkbaar — a second document, so "editable" is clearly not one special file |
| `Ontvangstbevestiging.pdf` | Alleen lezen — click it and it downloads |

Three things to say while it is on screen:

- **`Versie` says `concept`.** Nobody has committed a version yet. It is not a number being
  withheld; there is nothing to number until section 8.
- **`Bewerkbaar` is the portal's word, not Valtimo's.** It means "the portal can open this as a
  live document", decided by the file extension. A PDF is not less permitted, it is just not
  something anyone can co-author.
- **An editable row opens the editor; a read-only row downloads.** That is deliberate and it is a
  real consequence: once somebody has typed, the file Valtimo holds is no longer the current text.
  Section 8 is what reconciles the two.

Deep links work — the open tab is in the URL, so paste `/dossiers/<id>?tab=documenten` into the
other window if someone asks — and the back button returns to the list with its filters intact.

## 6. Add a document — and prove it is Valtimo's

Still as Jansen: **+ Document toevoegen**, pick any PDF or Word file, **Toevoegen**. The row
appears without a page reload.

Now switch to **Bakker's** window, open the same case and its Documenten tab, and there it is. Different session,
different person, same registry.

> "The portal has no file storage. It asked Valtimo for a signed upload URL, put the bytes where
> Valtimo told it to, and registered the result against the case. It holds no bucket credentials
> and it cannot name an object."

Now the Valtimo window: open the same case and its **Documenten** tab. *Gerelateerde documenten*
lists the file Jansen just added, next to the seeded ones, with Jansen's username under *Created by*.
That is Valtimo's own documents component on the same registry — not a copy, not a sync.

If you would rather show it without a screen, the same list is one API call:

```bash
TOKEN=$(curl -s -d client_id=valtimo-console -d grant_type=password \
         -d username=admin -d password=admin \
         http://localhost:8081/auth/realms/valtimo/protocol/openid-connect/token \
       | python3 -c 'import sys,json;print(json.load(sys.stdin)["access_token"])')

CASE=$(curl -s -H "Authorization: Bearer $TOKEN" -X POST -H 'Content-Type: application/json' \
         -d '{}' 'http://localhost:8080/api/v1/case/tsg-instroom/search?page=0&size=200' \
       | python3 -c 'import sys, json
for c in json.load(sys.stdin)["content"]:
    items = {i["key"]: i["value"] for i in c["items"]}
    if "Velatrimab" in str(items.get("naam", "")):
        print(c["id"]); break')

curl -s -H "Authorization: Bearer $TOKEN" "http://localhost:8080/api/v1/document/$CASE" \
  | python3 -c 'import sys, json
for f in json.load(sys.stdin)["relatedFiles"]:
    print(f["fileName"], "·", f["createdBy"], "·", f["createdOn"])'
```

That is ZIN's side of the stack listing the file a partner just uploaded, attributed to the
partner's own username rather than to a service account. `scripts/check-files.sh` asserts the same
round trip in both directions if you would rather point at a green check than read JSON.

## 7. The document two partners type into

This is the headline. Both windows on screen, side by side.

Jansen clicks **`Risicoprofiel medicijn X.docx`**. The editor opens full-page: breadcrumb down to
the filename, the Word document's headings, lists and bold text already in it.

> "Nobody converted that on a server. The first person to open this document imported the Word
> file in their own browser, and what they produced is now the document everybody else gets."

Then Bakker clicks the same row.

- Each sees the other's **name in the presence bar** at the top.
- Each sees the other's **caret in the text, with a name label on it.**
- Jansen types. The characters appear in Bakker's window as they are typed, not on a refresh.
- Bakker types in a different paragraph at the same time. Nothing collides, nothing is locked, and
  neither of them is overwriting the other.

Three things to say, in this order:

1. **There is no save button, and that is the point.** The header says
   `Alle wijzigingen opgeslagen`. Every keystroke is already on the server. The prototype drew a
   `Wijzigingen opslaan` button; we removed it on purpose, because a save button standing next to
   someone else's cursor undercuts the only thing this screen exists to show.
2. **Close a tab and reopen it.** The text is exactly where it was, mid-sentence if that is where
   you stopped. There is no unsaved state to lose — and equally, no way to abandon an edit: once
   typed, it is the document for everyone.
3. **The server cannot read this document.** It relays and stores opaque binary updates and never
   parses a character of content. That is what lets a Kotlin backend host collaborative editing
   with no JavaScript runtime and no second deployable — and it is why section 8 has to serialise
   the text in the browser.

If the room asks what happens on a network failure: the header says
`Geen verbinding — wijzigingen worden niet opgeslagen` and the editor stops accepting input until
it is back. It does not quietly collect keystrokes it cannot send. See the absences list — there is
no reconnect resync, and this is how that is kept honest rather than hidden.

## 8. Versie vastleggen

Still in the editor, as Jansen: **Versie vastleggen** → **Vastleggen**.

- The version dropdown now reads `Versie 1.0, vastgelegd (huidig)`.
- Select it: the canvas switches to a read-only render of exactly that text, with
  `Terug naar huidige versie` to come back. Everyone stays connected throughout — Bakker can carry
  on typing while Jansen is reading the snapshot.
- Go back to the Documenten tab: the live row's `Versie` column now says `1.0`, and there is a new
  **`Alleen lezen`** row — the snapshot, which is a file on the case like any other.

> "A version is the moment the agreed text leaves the portal's private space and becomes a file
> ZIN holds. The browser serialised it, the portal registered it with Valtimo under Jansen's own
> token, and Valtimo's permission rules decided whether to accept it. A partner who had just been
> taken off this case could keep typing for a few minutes — and this is where that typing would
> stop."

Rerun the `curl` from section 6 if you want to show the snapshot in Valtimo's own registry.

## 9. Opmerkingen

The panel on the right of the editor.

As Jansen, type a remark, start it with `@` and name one of the case's organisations — the same
list the `Betrokken:` line is built from — and press **Plaatsen**.

In Bakker's window the comment appears **without a reload**, prefixed `Bij versie 1.0:`, with
Jansen's name and the date. The unread badge next to `Opmerkingen` counts it for Bakker and not
for Jansen, because writing something is reading it.

> "That arrived over the document's own connection — one byte saying 'something changed'. The
> comment itself came back over an ordinary authorised request, so a socket opened ten minutes ago
> never carries words it was not re-checked for."

The mention is deliberately visual only: no notification, no email. It marks who a remark is aimed
at, in a panel both of them are already looking at.

---

## 10. Taken — Valtimo's task, Valtimo's form

Put the Valtimo window on **Taken → Alle taken** before you start; it comes back twice.

**Jansen's window → Taken.** The badge in the menu counts Jansen's open tasks, and Mijn taken lists
those seven: the four Farma BV tasks — *Productinformatie aanvullen*, *Stabiliteitsdata
aanleveren* and *Bijsluiter beoordelen* on Velatrimab, *Aanvullende informatie aanleveren* on
Semaglutide — and three *Sectie farmaceut invullen*, one per case, which are Jansen's sections of
the Risicoduiding form. *Productinformatie* carries a red **Verlopen**: its deadline came from the
case and has passed. Switch **Status** to *Afgerond* for the one Jansen already did, *Aanvullende vragen
beantwoorden*.

> "Nobody in the portal assigned these. Valtimo's process created them and offered each one to an
> organisation, not a person — any member of Farma BV can pick it up."

**Velatrimab → Taken tab.** Every open task on the case, for every organisation on it: three for
Farma BV, one for Beroepsvereniging Neurologie, one for Zorgverzekeraars Nederland, and the three
section tasks. Switch to **Bakker's** window and open the same tab: the same eight cards, and the
*Budgetimpact* card is the one Bakker can act on; everything else says *Alleen inzien*. A section
task opens read-only too, with a button to the Risicoduiding tab where it is actually done. The access story from section 3 again, this time with work rather than data.

**Back to Jansen: open *Productinformatie aanvullen*.** The form is Valtimo's, prefilled and
read-only — Jansen has not taken it yet. **Taak oppakken.** The form becomes editable, the header
says *Opgepakt door j.jansen@farmabv.nl*, and in the Valtimo window, after a refresh, the task's
**Behandelaar** is *Jeroen Jansen*. One claim, seen from both sides.

Point at **Reden van de vertraging**, required with a red star. It is there because the task is
overdue — that is the form's own logic, configured in Valtimo; open *Stabiliteitsdata* afterwards
and the field is not there.

Fill it in: a version for *Versie van de SmPC*, a sentence for the delay, and drop a PDF on
**Bijlagen** — progress, then the file's name and size. Press **Taak afronden** with a required
field still empty first if you want to show validation; the message appears under the field and
nothing is sent. Then complete it.

The portal goes back to Mijn taken: six open, *Productinformatie* under *Afgerond*. Open
Velatrimab's **Documenten** tab — the PDF is there, a case file like any other, which Bakker can
download too. In the Valtimo window the task has left **Alle taken**.

The answers live in the case. Valtimo's REST API does not hand out a case's data and its UI has
no page for these fields, so the honest way to show them is Valtimo's own database:

```bash
docker exec pp-valtimo-database psql -U valtimo -d valtimo -Atc \
  "select jsonb_pretty(json_document_content::jsonb->'taken'->'productinformatie')
     from json_schema_document
    where json_document_content::jsonb->>'naam' like 'Velatrimab%'"
```

That is the version, the explanation and the reason Jansen typed, and the attachment's resource
id, stored on the case by Valtimo.

**Now change the form.** In Valtimo: **Admin → Dossiers → TSG-instroom → Formulieren →
tsg-instroom-stabiliteitsdata**. Drag a *Text Field* (under *Basic*) into the form, label it *Contactpersoon*,
**Opslaan**. In Jansen's window open *Stabiliteitsdata aanleveren* and reload: the field is there, in the
position you gave it, without a build or a deploy. Claim and submit it if you like — Valtimo
stores the value on the case, at the top level of its data, because the field names no place for
it.

> "The portal renders whatever form Valtimo hands it and sends back only that form's fields. It
> has no idea what a SmPC is."

Reset after the demo (see *If something breaks*): the field stays in the form until you do.

---

## 11. Runtime configuration — no rebuild, no redeploy

**Instellingen → Dossiers → TSG-instroom.**

Pick one and do it live:

- **Add a column.** The case list is configuration: `Naam`, `Zaaknummer`, `Soort`, `Status`,
  `Aangemaakt`, `Bijgewerkt`. Add one, reload the portal, it's there.
- **Change a status.** The four statuses — Intake, Beoordeling, Aanvullende informatie, Afgerond —
  carry their own titles and colours. Rename one or recolour it; the tag in the portal follows,
  including on the case detail page and in the editor's header.
- **Add a field to a case card.** Open the **Gegevens** tab's widgets, edit *Geneesmiddel*, add a
  field — say *Betrokkenen* on `doc:participants`. Reload the case in the portal: the field is
  there, in the position you gave it.
- **Rename or reorder a tab.** Under **Tabs**, rename *Gegevens* or move *Samenvatting* first.
  Reload: the tab bar follows, and the first tab becomes the one a case opens on. **Documenten and
  Taken are two of those tabs** — Valtimo's own Documents tab and a widgets tab — configured in
  exactly the same place: hide one for a role and it is gone from the portal, because the portal
  never decided it was there.

- **Rename a Risicoduiding field.** Under **Formulieren**, open `tsg-instroom-risicoduiding` and
  change a label — say *Doelgroep* to *Beoogde doelgroep*. Reload the case's Risicoduiding tab: the
  portal draws the form from that definition. Each panel is a compartment, and its custom
  properties `sectie`, `write` and `read` decide who writes it. The tab itself is there because
  the case has open `form-risicoduiding-*` tasks linked to that form (§12): a new form tab is a
  new set of such tasks, not portal code.

> "Nothing was rebuilt and nothing was redeployed. A functional administrator at ZIN does this,
> not a developer, and not in a release."

## 12. The process

**Instellingen → Processen → tsg-instroom**, in the BPMN modeler.

The process runs two branches side by side. The upper one is the organisations' tasks: an inclusive
gateway driven by the case's own task list, so Velatrimab gets six tasks and Olaritinib two, from
one process. Each is offered to an organisation's team rather than a person, so any member of that
organisation can claim it, and its deadline comes from the case. The lower one is the Risicoduiding
sections: one `form-risicoduiding-<sectie>` task per section, assigned to that section's behandelaar,
linked to the Risicoduiding form and completed when the coordinator vaststelt it. Those tasks *are*
the Risicoduiding tab: a partner sees it only while holding one, and it disappears once all are
completed. The portal lists them read-only in Taken, with a button to the tab where they are done.
Don't submit one from Valtimo's own task list — that completes it without the portal's co-editing.

A third branch does the same for a second form: on cases whose `/formConfig/uitvoeringsplan` lists
sections — only Teprotumumab — it creates `form-uitvoeringsplan-zn` and `-farma`, linked to the
Uitvoeringsplan form. Open Teprotumumab as Bakker: two form tabs, *Risicoduiding* and
*Uitvoeringsplan*, each with its own sections, threads and vaststellen. De Vries, on the same case
but without an Uitvoeringsplan task, sees only Risicoduiding. A further form tab is the same move
again — tasks, links, a form — and no portal release.

Be honest about versioning — somebody will ask, and the answer is better volunteered:

> "A changed process applies to new cases. Cases already running stay on the version they started
> on. That's deliberate: you don't want a case changing shape underneath the people working it."

---

## The questions you will be asked

**"How do you know the insurer cannot see a case they're not part of?"**
Section 4, after the Bakker moment in section 3. The rule is in Valtimo, evaluated in SQL, and the portal couldn't leak a case it was
never sent. If pressed: the portal's own source contains no participant logic at all — the only
Valtimo-side names in it are in one configuration file.

**"Where are the documents actually stored?"**
In Valtimo's resource registry, bytes in an S3-compatible object store that only Valtimo
addresses. The portal is a pass-through: it never holds a bucket credential and never computes an
object key. The one thing it does own is the half-finished text several people are typing into,
because Valtimo has no concept of that at any version.

**"Is this Google Docs? Are you storing our documents in someone's cloud?"**
No. Everything on screen runs on this laptop, and every library involved is permissively licensed
and self-hosted — there is no editing service, no conversion service and no account anywhere
outside this stack.

**"What happens if two people edit the same sentence?"**
Both edits survive and both browsers converge on the same text. It is a CRDT, not a lock and not
last-write-wins. Try it in front of them; it is more convincing than the sentence.

**"Can we open these in Word?"**
Word documents come *in* — structure, not Word's layout. They do not go back out as `.docx` in
this build. See the absences below.

**"How quickly can you change a form or a field?"**
Section 11, done live — a list column, a field on the case page, or a whole tab — and section 10
adds a field to a task form. Configuration, by
an administrator, without a release.

**"What if ZIN's process changes?"**
Section 12, with the versioning caveat stated before they find it.

---

## If something breaks

**A partner has no Risicoduiding tab.** They hold no open `form-risicoduiding-*` task on that case —
by design for Willems on Olaritinib, and for everyone once the form is vastgesteld. Reset the demo.

**The Risicoduiding tab still shows Valtimo's old `custom` tab, or a blank tab.** Importing the
bundle never deletes configuration: on a Valtimo that ran an older bootstrap, delete the
`risicoduiding` case tab once under Instellingen → Dossiers → TSG-instroom → Tabs.

**The Dossiers list doesn't load.** Almost certainly an expired session. Reload — you'll get the
login screen. Log in and continue.

**The editor says `Verbinden met het document…` and stays there.** The socket did not open. Reload
the page first. If it persists, `docker compose --profile demo logs --tail=50 pp-backend`.

**The bootstrap failed, or the Dossiers list is suddenly empty.** The bootstrap deletes the
seeded cases *before* it seeds them again, so a bootstrap that fails halfway leaves no cases at all.
Read its error, fix the cause, and run it again. One cause to know: a change to the case's document
schema is not picked up by re-importing the same case version — seeding then fails with
*extraneous key*. A schema change needs the full reset from *Before the room* (`down -v`). The same
goes for a case **tab** you have removed from the configuration: importing is additive, so a tab
only disappears from a stack that was reset.

**A case looks wrong after someone edited it, or a document is full of rehearsal typing.**
`curl -X POST http://localhost:8090/api/demo/reset`, or `./valtimo-bootstrap/bootstrap.sh` from the
host. Both re-run the same bootstrap; the endpoint additionally clears the portal's own documents,
versions and comments, so a seeded `.docx` opens as a first open again. **Close any open editors
first** — the reset closes their sockets, and an editor left open across it will show
*"U heeft geen toegang meer tot dit document"* until it is reopened from the Documenten tab. The
document it was showing genuinely no longer exists; the sentence is the closest one the page has.

**A task has no *Taak oppakken* button.** Someone else has claimed it (the header says who), or
the task is not for your organisation. If a rehearsal left it claimed or completed, reset.

**An attachment shows a red message instead of uploading.** The message says why: too large (25
MB at most), a type that is not allowed (office documents, PDF, images), or the task is no longer
claimed by you. The rest of the form keeps what was typed.

**Nothing responds at all.** `docker compose --profile demo ps` — all nine services should be
running. `./scripts/smoke.sh` tells you in under a minute whether the stack is sound, and names the
persona or the assertion that failed.

---

## What this build deliberately does not do

Say these before you're caught by them. Each was a decision, not an omission.

**In the editor**

- **No save button.** The live document is the working copy and it is saved continuously. The
  prototype drew `Wijzigingen opslaan`; keeping it would have meant two concepts where there is
  one. `Versie vastleggen` is not a save — it is a decision to fix a copy.
- **No reconnect resync.** If the connection drops, the editor stops accepting input rather than
  collecting keystrokes it cannot send. A correct Yjs server would also ask a reconnecting client
  what it missed; this one cannot compute that question without a CRDT of its own, and faking it
  would mean every client re-uploading its whole document on every connection.
- **No restoring an old version.** A committed version is readable, not reloadable. Pushing an old
  snapshot back into a live document several people are typing into is genuinely fiddly, and
  nothing in the prototype asks for it.
- **No Word layout.** A `.docx` is converted once, when the document is first opened, and that
  conversion keeps headings, lists and bold while discarding fonts, margins, tables and
  headers/footers. An imported document deliberately looks like the portal, not like Word. There is
  no `.docx` export at all.
- **No re-importing over a live document.** Reading a file in replaces the text for everyone at
  once, with no undo that crosses users and no way to see what was lost — too sharp an edge to
  leave on a toolbar. Importing happens only on first open, when there is nothing to destroy.
- **No track changes, no suggestions, no per-character attribution.** You see who is in the
  document and where their caret is; you do not see who wrote which word.
- **No PDF preview.** Read-only files download.

**On the page**

- **No global search box and no number on the bell.** Both are drawn in the prototype and both are
  left out for the same stated reason: a control that does nothing is a question asked in the demo
  room for no benefit.
- **No `Iets melden` button.** Same rule. The one implementation behind it would belong to the
  `Gesprek` tab, which is not in this slice.
- **No virus-scan claim.** The prototype's footer promised that every new file is scanned and then
  visible only to you and Zorginstituut. Neither half is true here: sharing follows the case, and
  scanning belongs to whoever owns the store — which is Valtimo, not the portal. The copy now says
  what is true: *"U ziet de documenten die bij dit dossier horen."*
- **Only two kinds of tab render.** The tab bar is Valtimo's case-tab configuration, so the portal
  shows whatever a role is permitted to see — but it can only *draw* a `widgets` tab and the
  portal's own `custom` Documenten tab. Anything else (*Samenvatting*, a `formio` tab) says "niet
  beschikbaar in het Partnerportaal" rather than pretending.
- **Case detail itself stays read-only.** A case is acted on through its documents and its tasks;
  there is no "Iets melden" and no editing the case's data directly.
- **No document deletion, renaming, folders, or per-file sharing.** Visibility follows the case.

**On tasks**

- **No handing a task back.** A claimed task stays with whoever claimed it until it is completed;
  releasing it is Valtimo's to do.
- **No comments on a task.** Valtimo's task comments are deprecated; remarks belong on the case
  (section 9).
- **No reading back a completed task's answers.** A completed task is listed under *Afgerond*; its
  answers are in the case, not on a page of their own.
- **Removed attachments are not deleted.** A file removed from the form before *Taak afronden* — or
  left behind by *Annuleren* — stays in Valtimo's registry, attached to nothing.
- **File sizes in the form read in English** ("25.00 kB"): that label is the form renderer's own.

**Around it**

- **Valtimo's Taken tab is empty.** In Valtimo's own UI the Taken tab says *"Het maatwerkcomponent
  dat voor deze widget is geconfigureerd, is niet beschikbaar"*: the custom widget is drawn by the
  portal only, and the stock Valtimo image has no component for it. ZIN sees tasks under **Taken**
  in Valtimo's main menu instead.
- **No notifications.** The bell has no count, on purpose — a fake number is a question you can't
  answer.
- **No persona switcher.** Two browser profiles instead, which shows two partners at once rather
  than alternating.
- **No new case from the portal.** Cases start at ZIN in this slice.
- **Paging.** The list fetches up to 200 cases, so the footer count is exact at demo scale.
- **Nothing sweeps the object store.** Resetting the demo deletes the cases and clears the portal's
  tables, but the bytes of every file those cases referenced stay in the bucket. It is invisible in
  both UIs and bounded by how often a laptop is demoed on; `down -v` is the broom.
- **One backend instance.** Who is in which document is held in memory, so a second instance would
  need a message bus between them. That is a scaling decision a POC should not pretend to have
  made.

It is a proof of concept, and the thing being proved is the architecture — not the code, which is
throwaway.
