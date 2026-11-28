# 04 — Operations & testing

## Configuration (environment variables, `apps/api/.env`)

| Variable | Purpose |
|---|---|
| `DATABASE_URL` | PostgreSQL connection (the user must own the database; `pg_trgm` is created by the migration) |
| `JWT_SECRET` | Session signing secret, ≥ 32 random characters (enforced in production) |
| `SESSION_HOURS` | Session length (default 12) |
| `ADMIN_USERNAME`, `ADMIN_PASSWORD`, `ADMIN_FULL_NAME` | First administrator — created only when the database has no users |
| `STORAGE_DIR` | Pictures, imports, exports, backups (default `spare-parts/storage`) |
| `CHROMIUM_PATH` | Chromium for server-side PDFs |
| `PG_BIN_DIR` | Folder with `pg_dump` / `pg_restore` 16 for backups |
| `CORS_ORIGIN` | Only needed when the web app is served from another origin |

No secret is hard-coded; `.env` files are git-ignored.

## Storage layout

```
storage/
  images/drawings/   workbook pictures (original + oriented display copy), uploaded drawings
  images/parts/      uploaded part photos (JPG/PNG/WEBP, validated by content)
  images/thumbs/     480 px webp thumbnails
  images/company/    logo
  imports/           every uploaded Excel file, unchanged
  backup/            backup_YYYYMMDD_HHMMSS/{database.dump, files.tar.gz, manifest.json}
```
File names are SHA-256 hashes, so identical files are stored once and never overwritten. The storage driver is an
interface (`apps/api/src/lib/storage.ts`); an S3-compatible driver can be added without touching the rest of the code.

## Backup & restore

- **Settings → Backup & restore → Create backup now** (or `POST /api/backups`). Schedule it with cron, e.g.
  `curl -X POST -H 'x-requested-with: araco-sp' -b cookie.txt https://host/api/backups`, or run `pg_dump` directly.
- Restore requires typing the backup name; a safety backup of the current state is taken first, so a restore can be undone.
- Download the `database.dump` / `files.tar.gz` and keep copies off the server.

## Currency

The company currency is **USD** (Settings → Company → Currency). New parts, suppliers and supplier prices without a
currency get the company currency; purchase requisitions use it; purchase orders use the supplier's currency. Changing
the setting does not convert amounts that were already entered. The migration `currency_usd` switched the setting and every
record **without an amount** from SAR to USD; prices and documents already entered keep their currency.

## Companies

The main company (the first one, **ARACO READY MIX**) is edited in **Settings → Company & documents**. Other companies are
added in **Settings → Other companies** (name, address, phone, email, VAT number, logo); the migration `second_company`
added **Skyline Contracting** to the existing installation. When there is more than one company, the request cart, the PR
edit form and *New PO* ask which company the document is for (default: the main company); a PO created from a PR is always
for the PR's company. The PR, PO (PDF and Excel) and GRN print that company's letterhead, and the PR and PO lists can be
filtered by company. Parts, stock, suppliers, approval workflow and document numbering are shared by all companies.
Existing PRs and POs were assigned to the main company.

## Machines without a parts book (e.g. Caterpillar)

Caterpillar's parts data (SIS, parts.cat.com) needs a Cat login and refuses automated access, and the filter makers'
cross-reference sites do too, so Cat parts cannot be downloaded. Register each Cat machine with **Machines → New machine**
(manufacturer, model, serial number from the plate, location; the code is made automatically, a serial number can only be
used once). Then add its parts from any source (dealer parts manual, invoices, labels) with **Settings → Import from Excel →
Parts**: put the machine's name in the **Equipment** column and *Caterpillar* in **Manufacturer**; the parts appear on the
machine page. A Cat parts manual PDF can also be imported like the SANY books.

## Great Wall Wingle 6

The Great Wall Wingle 6 pickup (2016, VIN LGWDB317XGB600958) is under **Machines → Great Wall Motor**, added from
`source-data/fleet/vehicles.json`. Great Wall's parts catalogue (EPC) is for dealers only and is not in the DT catalogues,
so it has no parts yet: add them like the Cat machines (Excel import with the vehicle's name in the Equipment column), or
send the dealer's parts list. More vehicles: add them to `vehicles.json` (VIN check digit is verified) or use New machine.

## Items not in the system

In the request cart (**Item not in the system**) and when editing a draft PR, a requester can ask for something that
is not in the catalogues: name/description, part number if known, brand, quantity, unit, size and machine. It is created as a
new part (created from *REQUEST*, flag **ADDED_FROM_REQUEST**, and **NO_PART_NUMBER** when none was given, in which case it
gets the next **REQ-000001** number) and goes into the cart or onto the PR, so it follows the normal PR → PO → receiving
flow and can be requested again later. A part number that is already in the system (also as an alias) is refused with a link
to that part, so nothing is duplicated. The store can complete the part (number, supplier, picture) on its page.

## Signatures

Each user adds their own signature with **My signature** (top bar): a photo or scan of the signature on white paper, PNG or
JPG up to 2 MB (a PNG with a transparent background looks best); it can be replaced or removed at any time (audited). The PR
PDF has one signature box for the requester and one for each approval level of the workflow (Settings → Approval workflow).
A box shows the signature, name and date of the person who submitted / approved the PR in the current round; after a return
or revision the PR must be approved again and the boxes start empty. A user without a signature picture gets name and
date only. On the PDF the signature is printed up to about 2.5 cm high, on white (a photo of grey paper is
brightened) and with the blank paper around it cropped off; the uploaded picture itself is kept unchanged.

## Trucks

The MAN trucks are listed in `source-data/fleet/man-trucks.json`, transcribed from the photos of their type plates
(`source-data/original/fleet`). At start-up each truck not yet in the app (matched by VIN) is added under **Machines → MAN**
as its own machine with a copy of the DT catalogue, so a part requested from that page is recorded for that truck. Add the
plate/fleet number and location with **Edit**. More trucks: add them to the JSON file (or use **Copy plant** on the DT
catalogue with the VIN as the serial number).

Each truck has a **model series** (TGA/TGS…), **MAN type code** (VIN characters 4-6) and **engine** (from the engine plate;
not on the type plate; **D 2066 LF** on both trucks as given by the owner, set by the migration `man_trucks_engine`, audited). The truck page marks every DT part from the catalogue's
"Suitable for" text: **Fits** (its series, or its type code where the catalogue restricts a part to type codes, or
universal), **Check engine** (the catalogue names engines only — sorted once the engine is set), **Other model**
(hidden unless *Show all*), **Model not given**. With the engine D 2066: TGA HW3 1,737 fit / 845 other models; TGS 39W 1,467 /
1,115 (13 lines have no model in the catalogue).

## Mercedes-Benz catalogue (Actros, Antos, Arocs, Atron, Axor)

The DT Spare Parts online catalogue for Mercedes-Benz trucks is under **Machines → Mercedes-Benz Actros, Antos, Arocs, Atron,
Axor (DT catalogue)**: 95 sections (e.g. *13 B - Cylinder Head*, main group in the notes), 3,360 lines, 3,344 DT parts with
photo. Each line shows the English name and the catalogue's "Suitable for" text (engines such as OM 457 LA, models such as
Actros 2/3 930/932, or Mercedes-Benz type codes). A part is found by its DT number or its Mercedes-Benz number with or
without spaces or a leading A (`000 131 5519`, `0001315519`, `A0001315519`), or by the Bosch/Knorr/Wabco/… number. The
reference numbers are in the part notes, marked "for comparison only, not for invoices", as the catalogue requires.
"Special DT repair kit" items carry that flag. The 229 DT parts that are also in the MAN catalogue stay one part each (linked, not
duplicated or changed; the Mercedes-Benz numbers are added as search names). The catalogue is not tied to a truck yet: when an Actros/Axor is added, use **Copy plant** with its VIN.

## INGCO pictures from the INGCO websites

INGCO tools that had no picture in the price list or the catalogues get the picture, the key specifications and the English
name from the official INGCO websites (504 of 568; the other 64 are not listed on any INGCO country site). This is applied
once, at the first start after the update, and never replaces anything: a part that already has a picture (also one added
in the app) keeps it, a specification is only filled when empty, the name is not changed (the website name is added as a
search name and in the notes). Each change is in the audit trail.

## INGCO Lebanon range

All 955 products of the INGCO Lebanon website (www.ingco.com/lb-en) are in **Parts**: 304 were already there from the price
list and catalogues, the other 651 are added as new INGCO parts with name, category (e.g. *Tools - Hand tools*), key data
as specification and the website picture (description "On the INGCO Lebanon website, not in the 2024/2026 price list or
the catalogues"). Added once at start-up; an existing part is never changed.

## Volvo, DAF, Scania, Renault Trucks and Iveco Daily catalogues

The DT Spare Parts online catalogues for these makes are under **Machines**, one machine per catalogue (manufacturer =
the truck make), read and checked like the Mercedes catalogue:

| Catalogue | Lines | DT parts | Sections |
|---|---|---|---|
| Volvo FH/FM/FMX/NH 9/10/11/12/13/16 | 3,779 | 3,779 | 117 |
| DAF | 2,596 | 2,591 | 65 |
| Scania P-/G-/R-/T-Series | 2,607 | 2,607 | 104 |
| Renault Trucks | 3,699 | 3,699 | 103 |
| Iveco Daily | 914 | 914 | 59 |

Search finds a part by DT number or by the maker's number (Volvo, DAF, Scania, Renault, Iveco, and Bosch/Knorr/Wabco/…).
A DT part in several catalogues is one part, linked to each. The first start after this update loads about 13,600 lines
with photos and can take 30–60 minutes; later starts skip it.

## Rebuild speed

The Dockerfile pins the Node base image by digest (`NODE_IMAGE`), so a rebuild after `git pull` reuses the installed
system packages (Chromium, PostgreSQL client) and production packages; only the changed app code is rebuilt (a few
minutes). To update the base image on purpose, change
the digest in `NODE_IMAGE`.

## Start-up speed and computer load

Every importer is idempotent, but it used to re-read and hash all source files (about 900 MB) at every start, which made
each start slow and the computer busy. Now the start-up first takes a quick fingerprint of the source files (name, size,
date) and of the importer code — under a second — and skips the import when nothing changed since the last complete
import (log line "Source data unchanged since the last import; import skipped"). After a `git pull` that adds or changes
source files, or a new app version, the full import runs once as before. To force it: set `FORCE_IMPORT=1` for the app
container or run `npm run import:source -- --full`. Each fingerprint is kept as one row (kind `STARTUP_CHECK`) in
`source_files`; it is not shown in the source-file list.

The PDF engine (Chromium) starts for the first PDF and closes again after 5 minutes without one
(`PDF_BROWSER_IDLE_MS`, in milliseconds; `0` keeps it running).

On Windows, Docker Desktop's WSL 2 engine may take up to half the computer's memory. To cap it, create
`%UserProfile%\.wslconfig` with

```
[wsl2]
memory=4GB
processors=2
```

then run `wsl --shutdown` and start Docker Desktop again. Docker Desktop → Settings → General → "Start Docker Desktop
when you sign in" controls whether the app starts with Windows.

## Roles

ADMIN (everything) · STORE_MANAGER (inventory, receiving, issues, 1st approval) · REQUESTER (catalogue, cart, own PRs) ·
PROCUREMENT (suppliers, POs, approved PRs, 2nd approval) · APPROVER (management approval, PO approval) · VIEWER (read-only).
The permission matrix can be changed in **Users → Role permissions**; approval levels in **Settings → Approval workflow**.

## Continuous integration

`.github/workflows/spare-parts.yml` runs on every pull request and push to `main` that touches `spare-parts/`:
typecheck → API integration tests (PostgreSQL 16 service) → build → start the compiled app on a fresh database with the
workbook imported → browser acceptance scenario → page smoke test. Screenshots and the app log are uploaded as the
`spare-parts-e2e` artifact.

## Test results (2026-09-28)

### API integration tests — `npm test` → **81 / 81 passed**

Run on a freshly reset `araco_spares_test` database with the real workbook (254 parts, 289 rows, 34 drawings) and the four
IMER books (1,894 lines, 89 drawings) imported.

| File | Covers |
|---|---|
| `acceptance.test.ts` | Section 30 scenario 1–20 through the HTTP API: search, part + picture + specs, qty 10 to cart, 2 more parts, PR number, submit (locked), 3-level approval (wrong role refused), 2 POs grouped by supplier, PO PDF + Excel, approve/send, over-receipt refused, receive 8 (stock +8, 2 remaining, PARTIALLY_RECEIVED), receive 2 (stock 10, RECEIVED), purchase history with 2 receipts and price statistics, audit trail for PR/PO/GRN, audit rows and ledger cannot be modified in the database |
| `companies.test.ts` | second company added (duplicate name and non-admin refused, audited); editing it; saving the main company settings does not rename it; PR from the cart for the chosen company (unknown company refused, default = main); PR/PO lists filtered by company; PO from the PR is for the PR's company; manual PO for a chosen company; letterhead per company |
| `concurrency.test.ts` | 60 parallel PRs → 60 unique consecutive numbers; failed transaction releases its number; 100 parallel allocations unique; 15 parallel issues against 10 in stock → exactly 10 succeed, stock never negative, ledger = balance; 8 parallel receipts on a 5-unit PO line → exactly 5 |
| `permissions.test.ts` | item not in the system (new REQ- part flagged for review, in the cart and on the PR, existing number refused, viewer refused); new machine by manufacturer name/model/serial (automatic code, serial unique, audited, viewer refused); own signature upload (image only, audited, removable); PR signature boxes signed on submit / approval for the current round only, PR PDF; anonymous/bad password/missing CSRF header refused; weak passwords refused; deactivated user loses access immediately; each role's allowed/forbidden actions; own-PR visibility; self-approval blocked; reject needs a comment; revise an approved PR (reason required, requester/admin only, back to draft, version +1, audited, all approvals again); return → edit → audited old/new values |
| `data.test.ts` | SANY SY5295THB 38 pump book: all 3,553 lines with position, part no., wording, colour remark and qty, 195 sections, 250 drawings, colour variants continuing from the previous page keep their position, import not repeated; Mercedes-Benz DT online catalogue: an item for every DT link box on every catalogue page (3,360, incl. "SP" numbers), all imported under one machine with section, name, suitable-for text and Mercedes-Benz numbers as aliases, names and reference numbers confirmed by the catalogue text, search by Mercedes-Benz number with/without spaces or leading A, photo, import not repeated; INGCO: all 484 price-list rows and every catalogue product as parts (category, specification, list-price note, price-list, catalogue or INGCO website picture (791 + 504), website key data only where the specification was empty, never added twice, EAN alias, flags), no machine, search, import not repeated; SANY upper-structure book: added to the same mixer truck (no second machine, model/notes updated and audited), all 747 lines after the chassis sections, 84 sections, 89 drawings, "-" descriptions flagged; SANY pump book: all 3,670 lines incl. colour remarks, colour variants as alternatives, 223 sections, 340 drawings, parts shared with the mixer book linked once; SANY mixer book: all 2,394 lines with source ref, part no., index, wording and qty in book order, 191 sections, 266 drawings, sub-assembly links, leaf spring printed twice, search by SANY number, PDFs unchanged, import not repeated; which parts fit which truck: "Suitable for" text with series, MAN type codes, engines, universal, OCR `TGU`; every truck line finds its catalogue text; engine sorts engine-specific parts; MAN trucks: each truck from the type plates is a machine with VIN, type and a full copy of the DT catalogue, never imported twice; DT catalogue: every item imported with DT number, section, MAN numbers as aliases, OCR flag; ≥ 95% of DT numbers confirmed by QR code; search by MAN number with and without dots; photo; file-by-file import never repeated; books 76/77/79: every line present with code, wording, position, plant and yellow highlighting, drawings per plant, shared parts linked across plants, gearbox transcription reused only for identical scans, Italian names searchable; every IMER book line present with page, position, code, wording and quantity; transcribed gearbox parts flagged, `#` spares, left/right gearbox difference; info-only lines; 22 drawings; PDF unchanged and import idempotent; copy to another plant (serial required/unique, viewer refused, identical sections/positions/drawings); every workbook row/code/name/quantity present with provenance; 34 pictures byte-identical to the workbook; import idempotent and original file unchanged; data-quality flags; Excel import wizard (new/existing/duplicate/error detection, correction, *fill empty* does not overwrite, stock via ledger); exports xlsx/csv/pdf for parts, inventory, suppliers, PRs, POs, GRNs, audit, reports; CSV formula injection neutralised; literal + typo-tolerant search; validation/404/path traversal/non-image upload errors; multi-picture upload with thumbnails; backup → change → restore (change gone, safety backup kept) |

### Browser acceptance scenario — `npm run e2e` → **passed**

Real Chromium against the production build, five different users, on a fresh database:
`PR-2026-000001 → PO-2026-000001`, 20/20 steps. Screenshots: `docs/screenshots/01…20-*.png`, generated PO PDF:
`docs/screenshots/PO-2026-000001.pdf`.

### Page smoke test — `npm run e2e:smoke` → **passed**

All 23 pages/tabs load as administrator without JavaScript errors, 5xx responses or error states; inventory,
part, supplier dialogs and the role matrix open; the IMER plant shows its serial number, sections and info-only lines,
and the *Add another plant* / *Edit* dialogs open. Screenshots: `docs/screenshots/21-imer-plant.png`,
`22-imer-positions-and-kits.png`.

## Known limitations / next steps

- Prices, suppliers, stock and locations are **not in the workbook**; they start empty and are entered or imported.
- Recommended spares are applied to minimum stock only when an administrator confirms (Inventory → Suggested minimum stock).
- Excel's picture effects (sharpen/brightness) are not re-applied; the pictures are shown as stored, with Excel's rotation.
- Part-level photos: the workbook only has assembly drawings; upload photos per part on the part page.
- Book 79's yellow rows are shown yellow but not treated as recommended spares (the book has no legend).
- IMER gearbox lists (sections 21–23 of books 74 and 77) were typed from scanned pages; check those codes against the drawing before the
  first order (the parts carry the review flag). The other IMER pages are read from the PDF text.
- Reserved stock is tracked in the schema but no module reserves stock yet (issues post directly).
- Multi-currency totals are shown per currency; there is no exchange-rate conversion in reports.
- The existing ARACO fleet app is untouched; linking vehicles to `equipment` is a possible next step.
