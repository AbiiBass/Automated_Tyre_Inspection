# SMRT Fleet Inspection System

A Flask web app for recording and reviewing vehicle tyre-tread, odometer, and
plate-number inspections. Two separate login groups share one database
(Lakebase Postgres on Neon, with photos in Neon Object Storage — see
"Database & photo storage (Neon)" below):

- **Technicians** (phone-first, large-tap UI) — add / view / edit / delete
  inspections. They take photos of the plate and odometer instead of typing.
- **SMRT Staff** (desktop dashboard) — review inspections by vehicle type,
  transcribe the plate/odometer photos into text, and export everything to
  an Excel spreadsheet.

## Setup

```bash
python3 -m venv venv
source venv/bin/activate         # Windows: venv\Scripts\activate
pip install -r requirements.txt
neon env pull                    # writes DATABASE_URL + AWS_* into .env.local
python3 app.py
```

## Database & photo storage (Neon)

> This section supersedes the CSV notes further down: `data/*.csv` is no
> longer read or written by the app. The files are kept only as the source
> for the one-time import.

- **Postgres** holds `vehicles`, `users` and `fleet_history` (see
  `schema.sql`, applied automatically on startup). `db.py` uses a psycopg
  connection pool on the pooled `DATABASE_URL`; schema changes run over
  `DATABASE_URL_UNPOOLED`.
- **Object Storage** (bucket `assets`, private, declared in `neon.ts`) holds
  the plate/odometer photos at `vehicles/<id>/<kind>-<uuid>.<ext>`. Postgres
  stores only the key. Pages load photos through `/vehicle_image/<id>/<kind>`,
  which checks the login before streaming from the bucket.
- **Config**: `.neon` links this folder to the Neon project/branch;
  `neon deploy` provisions what `neon.ts` declares and pulls the env vars
  into `.env.local` (git-ignored — never commit it).
- **Importing the old CSVs**: `python migrate_csv_to_neon.py` (safe to re-run;
  existing rows are skipped).

Then open **http://localhost:5000** in a browser (or on a phone on the same
network, using your computer's local IP, e.g. `http://192.168.1.20:5000`,
so the camera can be used).

> Camera capture requires HTTPS or `localhost` in most mobile browsers. For
> real-device testing over your LAN, either use a tool like `ngrok`, or set
> up a local HTTPS certificate.

## Accounts

Accounts live in **`data/users.csv`**, not in the Python code. Columns:
`username,password,role,name`. This file is **not auto-created** — bring
your own `data/users.csv` (or copy the example row format below into one)
before starting the server. Edit the file directly to add/remove/change
accounts, or use the in-app **Manage Employees** page — changes take
effect on the next login attempt, no restart needed.

Example row format (for reference — not shipped as a starter file):

| Role       | Username | Password  |
|------------|----------|-----------|
| Technician | tech1    | tech123   |
| Technician | tech2    | tech123   |
| SMRT Staff | staff1   | staff123  |
| SMRT Staff | staff2   | staff123  |

Passwords are stored in plain text in the CSV for this demo — replace with
hashed passwords (e.g. `werkzeug.security.generate_password_hash`) and a
real database before deploying anywhere reachable by the public.

## How it works

- **Storage**: `data/vehicles.csv` is the shared database. Each row holds the
  vehicle type, the plate photo and odometer photo (as base64 data URLs),
  the staff-transcribed plate/odometer text, a JSON blob of tyre readings,
  the name of the technician who logged the inspection, and a `last_edited`
  timestamp. `data/users.csv` holds login accounts (see above).
- **Technician flow** (`/technician`): a single page lists all inspections as
  cards (icon, last-edited time, plate photo thumbnail) with a 3-dot menu for
  edit/delete, and a red "Add Vehicle" button opens a step-by-step wizard:
  1. Pick vehicle type (car / bus / double-decker bus — each with its own
     tyre count and layout).
  2. Take a plate photo (guided by an on-screen gold rectangle; the photo is
     cropped to that rectangle before saving).
  3. Take a 4:3 odometer photo.
  4. Enter tyre tread depths (mm, 2dp) next to a live diagram that highlights
     the tyre matching the focused input field — by typing, or by tapping the
     box and measuring with the ESP32 gauge (see "ESP32 tyre gauge" below).
  5. Tap **Complete** — `last_edited` is stamped automatically server-side.
- **Staff flow** (`/staff`): filter by Car / Bus / Double Decker Bus / All,
  see each inspection's photos with a text box underneath to type what the
  photo shows, the name of the technician who entered it, and tyre readings
  in a small table. **Download Spreadsheet** exports the currently filtered
  view to `.xlsx` — the server blocks the download (and the page highlights
  the offending fields) if any plate or odometer text box is still empty.

## Notes / things to harden for production

- Replace the plain-text `data/users.csv` passwords with hashes (e.g.
  `werkzeug.security.generate_password_hash`) and a real user table.
- Move from CSV to a real database (SQLite/Postgres) once concurrent writes
  become a concern — CSV has no locking.
- Add HTTPS termination so the camera API works on real phones off-network.
- Consider compressing/resizing photos client-side further if CSV size
  becomes a concern (currently JPEG quality 0.88, cropped to the guide box).

## Fixed in this update

- **`_csv.Error: field larger than field limit (131072)`** — Python's CSV
  reader defaults to a ~128KB per-field limit, which the base64-encoded
  photos can exceed. `app.py` now raises this limit at startup
  (`csv.field_size_limit(...)`), so large images no longer crash the app on
  the next read after being saved.
- If you were seeing an `ngrok` "endpoint offline" error (`ERR_NGROK_3004`),
  that happens when the local Flask server behind the tunnel isn't running —
  which is exactly what the CSV crash above caused. Restart `python3 app.py`
  and your `ngrok http 5000` tunnel after pulling this update and it should
  stay up through large-image saves.

## What's new in this update

- **Tutorial mode**: both the technician page and the staff dashboard have a
  gold "Tutorial" button in the top bar. It opens a step-by-step walkthrough
  (Back / Next, a progress dial, and a "Close Tutorial" link available on
  every step) explaining each feature in order.
- **Collapsible staff cards**: inspection cards on the staff dashboard now
  load collapsed by default so long lists stay easy to scan. Click a card's
  header to expand or collapse just that one, or use the "Expand All" /
  "Collapse All" button in the toolbar to toggle every card at once. If a
  spreadsheet download is blocked because a text field is empty, the
  relevant card(s) auto-expand so it's obvious what still needs filling in.
- **Formal icons**: the login page (and the app's other icon-only controls —
  logout, the 3-dot menu, download, expand/collapse) now use Font Awesome
  icons loaded from `cdnjs.cloudflare.com` instead of emoji, including a
  proper eye / eye-slash toggle for the password field. The larger vehicle
  pictograms (🚗 🚌 🚎) on the technician and staff pages are left as emoji
  on purpose — they're deliberately large, colourful, and easy to recognise
  for technicians who may not read text quickly.
- **Technician view is "today only"**: the technician home page now only
  lists inspections whose `last_edited` timestamp falls on the current
  calendar date — older entries simply don't show up there. They're not
  deleted; SMRT Staff can still see and export them at any time.
- **Technicians only see their own inspections**: each vehicle record now
  tracks which technician account created it (`added_by_username`). A
  technician's home page — and the edit/view/delete endpoints — are scoped
  to that field, so logging in as `tech1` never shows, or allows editing/
  deleting, anything `tech2` added, and vice versa (enforced server-side,
  not just hidden in the UI). SMRT Staff still see every inspection from
  every technician, with the technician's name shown on each card.
- **Staff date filters**: below the vehicle-type pills, staff can filter by
  **All Dates**, **Today**, or **This Week** (Monday through now). This
  combines with the vehicle-type filter, and the spreadsheet download
  respects both.
- **Clear All Data**: staff can wipe the entire database from the dashboard.
  It's guarded by two steps: (1) a warning dialog explaining the deletion is
  permanent and recommending a spreadsheet backup first, then (2) a password
  re-entry prompt that must match the logged-in staff account before
  anything is actually deleted (`POST /staff/clear_all`).
- **One login page, no role picker**: technicians and staff sign in with
  the same User ID + password form. The role is looked up from
  `data/users.csv` automatically — there's nothing to select.
- **Tutorial mode is now a real guided tour**: instead of a generic
  slideshow, each step spotlights the actual button, filter, or panel it's
  describing — with a dimmed backdrop, a glowing cutout around the real
  element, and a pointer callout next to it. Where possible it also *runs
  the real feature live* while explaining it: it opens the real Add Vehicle
  wizard and walks through it, cycles the tyre diagram's highlight the same
  way tapping a field does, pops open a real card's 3-dot menu, and
  expands/collapses real cards on the staff dashboard — then cleans
  everything back up when the tour ends or is closed early. The two camera
  steps (which can't be safely auto-triggered) show a small looping
  animation instead, illustrating the plate/odometer sliding into the guide
  rectangle and the shutter flashing.
- **Real vehicle icons**: car/bus/double-decker icons throughout the app are
  the illustrated PNGs in `static/img/` instead of emoji.
- **Bus/Double Decker route type**: after the odometer photo, technicians
  are asked whether the trip is a **Feeder** or **Trunk** route via a real
  toggle switch (default: Feeder). Cars skip this question. Staff can also
  correct it later from the expanded card view.
- **Technicians only see their own inspections**: each vehicle record now
  tracks which technician account created it (`added_by_username`). A
  technician's home page — and the edit/view/delete endpoints — are scoped
  to that field, so logging in as `tech1` never shows, or allows editing/
  deleting, anything `tech2` added, and vice versa (enforced server-side).
  SMRT Staff still see every inspection from every technician.
- **Staff cards are one wide row each**, sized to fill a laptop screen, and
  show plate number, odometer reading, route badge, and every tyre reading
  right on the collapsed header — no need to expand just to see the basics.
  Typing a new plate/odometer value updates the header instantly.
- **Relative or exact time**: a toggle in the top bar (both pages) switches
  every "last edited" timestamp between "3 hours ago" style relative time
  and the exact date/time. The choice is remembered in the browser.
- **Multi-select filters + Feeder/Trunk filter pills**: staff can combine
  multiple vehicle-type pills (e.g. Bus + Double Decker) and combine those
  with the new Feeder/Trunk route pills — filtering is AND between the two
  groups, OR within each group. Selecting Car together with a route filter
  pops up a heads-up explaining cars don't have a route type. A sort
  dropdown reorders the list by newest-first or by license plate, and the
  download respects whatever combination of filters/sort is active.
- **"Ask AI" plate reading**: next to the license plate text box on the
  staff dashboard, an **Ask AI** button sends that vehicle's saved plate
  photo to `license_plate.py` (a separate, standalone OCR module — see
  below) and fills the text box with its best guess. Staff can still edit
  the result before it's saved; it also auto-saves via the normal
  plate-text flow. If the OCR photo can't be read, or the optional OCR
  packages aren't installed on the server, it shows a clear error instead
  of guessing.
- **"Convert All Plates"**: a toolbar button that runs AI plate-reading for
  every currently-visible vehicle that doesn't already have a plate number
  typed in, in one go. It runs as a background job on the server (with a
  progress bar you can dismiss and it keeps going, or check back on later)
  and never overwrites a plate number a staff member already entered. See
  the dedicated section below for how it's built and why.

## AI plate reading ("Ask AI" button)

`license_plate.py` is a standalone module — `app.py` never imports it at
startup, only inside the `/staff/ocr_plate/<id>` route the first time
someone clicks **Ask AI**, and only if it's actually needed. That keeps the
rest of the app fully usable even if these (fairly heavy) OCR packages
aren't installed; the button will just show a friendly "not installed"
error instead of crashing anything.

To enable it:

```bash
pip install -r requirements-ocr.txt
```

This pulls in `paddleocr`, `paddlepaddle`, `opencv-python`, and `numpy`.
The first click after installing will be slow (PaddleOCR downloads and
loads its models); every click after that reuses the already-loaded model
in memory, so it's fast.

The button only appears when a vehicle has a saved plate photo. It reads
that saved photo — not a fresh camera capture — so it works for any
existing inspection, not just newly-added ones.

## "Convert All Plates" — how it's built, and why

**The design question:** batch-converting many plate photos means either
running OCR predictions one after another, or trying to parallelize them.
Here's the reasoning behind the choice made:

- **Not multiprocessing.** Loading the PaddleOCR models (what
  `license_plate.py` does once at import time) is the expensive part —
  several seconds. Every separate *process* would need to reload that
  model independently, so spinning up worker processes would likely make a
  batch *slower* overall for the batch sizes this app deals with (tens of
  vehicles), not faster — you'd be paying the multi-second model-load cost
  repeatedly instead of once.
- **Not multiple threads calling the model concurrently, either.**
  PaddleOCR's pipeline object isn't documented as safe for concurrent
  `predict()` calls from multiple threads at once. Rather than gamble on
  that, `app.py` has a single `ocr_inference_lock` that every OCR call
  goes through — the individual "Ask AI" button and the batch job both
  funnel through it, so **only one OCR prediction ever runs at a time**,
  process-wide. This was verified under real concurrent load: firing the
  individual button from several threads while a batch job was mid-flight
  never showed more than one prediction in flight at once.
- **What actually happens:** "Convert All Plates" starts a single
  background thread (`threading.Thread`) that works through the eligible
  vehicles one at a time, reusing the same already-loaded model instance
  and persisting each result to the CSV as soon as it's read — not all at
  the end, so progress survives even if something goes wrong partway
  through. The browser polls `/staff/ocr_all/status/<job_id>` for progress
  and reflects each result live without re-saving it (the background
  thread already persisted it).
- **A separate `csv_lock`** now guards every read-modify-write cycle
  against `data/vehicles.csv`, since this background thread is the first
  thing in the app that genuinely runs concurrently with normal request
  handling — without it, a staff member editing a field at the exact
  moment the batch job saves a result could silently lose one of the two
  changes.

**Limitation to know about:** the job list and the loaded OCR model both
live in memory in the single running Python process. This works great for
the dev server (even with `threaded=True`, which is now set). If this is
ever deployed behind a production server with multiple *worker processes*
(e.g. `gunicorn -w 4`), a status-poll request could land on a different
worker than the one running the job and report "not found" — that would
need a shared store (Redis, a database row, etc.) instead of the in-memory
dict used here. For a single-process deployment, or the dev server, it
works as-is.

## Manage Employees & My Profile (new staff pages)

A nav bar now sits under the top bar on every staff page — **Dashboard**,
**Manage Employees**, and **My Profile** — built to have more tabs added
later without restructuring anything.

**Manage Employees** (`/staff/employees`) lists every account (full name,
username, position) — passwords are never sent to this page or shown
anywhere. Staff can:
- **Add** an employee (full name, username, Technician/SMRT Staff) — new
  accounts always start with the password `1234`.
- **Edit** another employee's name, username, or position.
- **Delete** another employee (blocked if it would remove the very last
  SMRT Staff account, so nobody can lock everyone out by accident).

You can't edit or delete your *own* account from this page — that row shows
"Edit in My Profile" instead. That's a deliberate boundary: it keeps this
page purely about managing *other* people's accounts, and avoids a subtle
bug where renaming yourself here would silently break your own logged-in
session mid-request.

**My Profile** (`/staff/profile`) is where you change your *own* username
and/or password. Leave the password fields blank to keep your current
password. Submitting shows a warning that this will log you out
immediately — confirming actually does log you out server-side
(`session.clear()`) right after saving, so you sign back in with whichever
of the two you changed.

Both pages reuse the existing `data/users.csv` file and the same
`users_lock` pattern as the rest of the app — every add/edit/delete/profile
change is a locked read-modify-write cycle so it can't collide with another
request touching the same file.

## Odometer AI reading (new: mirrors the plate feature exactly)

`odometer.py` — the file you provided, kept completely separate from
`app.py` just like `license_plate.py` — is now wired up the same way:

- An **Ask AI** button sits next to the odometer text box on every card,
  right beside the existing plate one.
- A **Convert All Odometers** button sits next to **Convert All Plates**
  in the toolbar, with its own confirmation dialog and progress bar. It
  only touches vehicles that have an odometer photo and don't already
  have a reading typed in — exactly the same skip-what's-already-filled
  rule as the plate version.
- Under the hood, `app.py`'s OCR routes were generalized to take a `task`
  ("plate" or "odometer") instead of duplicating the whole pipeline —
  same single background thread, same `csv_lock`, same
  `ocr_inference_lock`. That lock now serializes plate *and* odometer
  predictions together, not just within each type: firing an individual
  "Ask AI" click and a bulk odometer job at the same instant still never
  runs two OCR predictions at once, verified under real concurrent load
  during testing.
- `/staff/ocr_plate/<id>` and the old plate-only behavior of
  `/staff/ocr_all/start` (when no `task` is sent) are unchanged, so
  nothing that already worked had to change to make room for this.

## Your storage/efficiency question, answered directly

**What actually gets installed, and does it double up?**

`pip install -r requirements-ocr.txt` installs the Python packages
(`paddleocr`, `paddlepaddle`, `opencv-python`, `numpy`) once — that part
definitely doesn't duplicate, `pip` just has one copy of each package
regardless of how many scripts import it.

The bigger question is the **model weight files** PaddleOCR downloads the
first time it's actually used. Both `license_plate.py` and `odometer.py`
ask for the exact same two model names (`PP-OCRv5_mobile_det` and
`en_PP-OCRv5_mobile_rec` — the small "mobile" variants, not the larger
"server" ones). PaddleX (which PaddleOCR sits on top of) caches downloaded
models in one shared local directory, keyed by model name. So:

- Whichever of the two scripts runs **first** triggers the one-time
  download onto disk.
- The **second** script to run — even though it's a separate Python
  `import`, in the same process or not — asks for the *same* model names
  and finds them already sitting in that shared cache, so it loads from
  disk instead of downloading again. **Disk usage is shared, not
  doubled.**

**Where it doesn't share: memory.** Each file's top-level
`ocr = PaddleOCR(...)` line creates its *own* Python object the moment
that file is imported. Since our Flask app can end up importing *both*
`license_plate` and `odometer` in the same long-running process (once
each feature has been used once), you end up with **two separate loaded
model instances in RAM** at the same time, even though they're built from
identical weight files on disk. For these small "mobile" models this is a
modest, not dramatic, cost — but it is real, and it's paid once per
process lifetime (each instance loads once, then just sits in memory
answering predict() calls).

**Why I didn't force these two into sharing one instance:** I checked, and
their `PaddleOCR(...)` configs aren't quite identical —
`odometer.py` passes `cpu_threads=CPU_THREADS` explicitly, while
`license_plate.py` doesn't set that parameter at all (it only relies on
the `OMP_NUM_THREADS`-style environment variables). If I silently merged
them into one shared instance, whichever script's config "wins" (created
first) would quietly override the other's setting — and I don't have a
reliable way to prove that's behaviorally identical for models you've
clearly tuned carefully. I didn't want to risk changing either script's
detection behavior without you explicitly asking for that trade-off.

**If you do want the memory deduplicated**, the fix is small and doesn't
require touching either file's detection logic: a tiny third module (e.g.
`ocr_shared.py`) that both scripts check on startup — "has anyone already
built a PaddleOCR instance? If so, hand me that one; if not, I'll build it
myself" — with a clear decision up front about which config wins (or
unifying both scripts to request the same `cpu_threads` value explicitly).
That would take both scripts down to one shared model instance in memory,
at the cost of both being forced onto identical thread-count settings.
Happy to build that if you'd like it — just wanted to flag the trade-off
rather than make that call for you.

## Branding & account menu (latest update)

- The real SMRT logo (`static/img/smrt-logo.png`) now appears on the login
  page and in the top bar of every page (technician, staff dashboard,
  Manage Employees, My Profile), replacing the earlier placeholder mark.
- **Log Out** is no longer its own button — click your name in the top
  right to open a small dropdown with the Log Out option, on every page.
- `data/users.csv` is no longer auto-created on startup — bring your own
  file (see "Accounts" above).

## Staff dashboard: four more additions

- **Scroll-to-top button**: a floating arrow button appears bottom-right
  once you've scrolled down 300px, and smooth-scrolls back to the top of
  the list when clicked.
- **Split downloads by vehicle type**: when no vehicle-type pill is
  selected (i.e. "All" types), **Download Spreadsheet** now returns a
  `.zip` containing three separate workbooks — `car.xlsx`, `bus.xlsx`,
  `doubledecker.xlsx` — instead of one mixed file. Pick a specific type
  pill and it goes back to a single `.xlsx` as before. The existing
  "every row needs plate + odometer text" rule still blocks the whole
  export if anything in range is incomplete, and date/route filters and
  sort order are still respected inside each split file.
- **Delete a specific selection of rows**: each card now has a checkbox in
  its header. Checking any card reveals a **Delete Selected (N)** button
  next to **Clear All Data** — a lighter-weight option for removing just a
  handful of rows without wiping everything.
- **Select Range date filter**: alongside All Dates / Today / This Week,
  a new **Select Range** pill opens a small popover with two date pickers
  (From / To). Applying it reloads the dashboard showing only inspections
  whose last-edited date falls within that range (inclusive), and the
  spreadsheet download respects the same range.

## Also in this update

- **SMRT logo**: the placeholder red-circle/gold-border mark on the login
  page and in every top bar is now the real SMRT logo image
  (`static/img/smrt-logo.png`).
- **Logout moved into a name dropdown**: clicking your name in the top bar
  (any logged-in page) now opens a small menu with **Log Out** in it,
  instead of a separate always-visible Log Out button.
- **`ensure_users_csv()` removed**: `data/users.csv` is no longer
  auto-created/seeded by the app at startup — it's now a real file you
  manage directly (the Manage Employees page still reads/writes it the
  same way). Because of this, **`data/users.csv` must exist** before the
  app will start handling logins; the demo accounts are shipped in this
  package's copy of that file. If you ever delete it, recreate it with at
  least the `username,password,role,name` header row and one account.

## Two refinements to the dashboard's danger zone

- **Clear All Data now respects your filters.** It used to wipe the whole
  database regardless of what was on screen. Now it only deletes whatever
  currently matches your active date/route/vehicle-type filters — the
  confirmation dialog shows exactly how many vehicles that is before you
  type your password. Leave every filter at its default ("All") and it
  behaves like before (clears everything); narrow it down first and only
  that subset is removed.
- **Row-selection checkboxes are now opt-in, not always-on.** Right-click
  (or long-press-equivalent on touch) a card's header and choose **To
  Delete** from the small menu that appears — that reveals a checkbox on
  every card (and pre-checks the one you right-clicked), after which you
  can tick others and use **Delete Selected (N)** as before. A **Cancel
  Selection** link next to it exits selection mode and unchecks everything
  without deleting anything.

## New page: Fleet Overview (historical trends, not just current state)

The live Dashboard only ever holds *current* state — one row per vehicle,
overwritten every time it's edited, with no record of what it used to be.
**Fleet Overview** (a new tab) fills that gap by building a history out of
the spreadsheets staff already produce with **Download Spreadsheet**.

**How it works:**
- Upload one or more `.xlsx` files (or the `.zip` the split-download option
  produces) via the upload card at the top. Each file is parsed using the
  exact column layout this app's own exports use — "Vehicle Type",
  "Route Type", "Plate Number", "Odometer Reading (km)", any
  "Tyre _code_ (mm)" columns, "Entered By", "Last Edited" — so anything
  downloaded from this app can be re-uploaded here.
- Every row becomes one historical **snapshot** keyed by plate + vehicle
  type + date, stored in `data/fleet_history.csv` (completely separate
  from the live `data/vehicles.csv`). Uploading the same file twice is
  safe — duplicate snapshots (same plate + type + date) are silently
  skipped, so re-uploading an export you already added just does nothing.
- Three tables (Car / Bus / Double Decker Bus) show one row per plate —
  whichever is that plate's *most recent* uploaded snapshot — with just
  the plate number, route (Bus/Double Decker only), and latest-updated
  date, per your spec.
- **Click any row** to open a detail view: the latest odometer reading and
  tyre tread depths (tyres over 3.2mm flagged red, matching the Dashboard's
  convention), plus two trend charts — odometer over time, and tyre tread
  depth over time, one line per tyre position — built from every snapshot
  ever uploaded for that plate, via [Chart.js](https://www.chartjs.org/)
  (loaded from its CDN, the same pattern as Font Awesome elsewhere in this
  app).
- A **Clear Fleet History** button (password-protected, same pattern as
  Clear All Data) wipes the uploaded history without touching the live
  Dashboard data at all.

This was tested end-to-end: uploading a real export from this app, the
dedup logic on re-upload, editing a vehicle and uploading a second
snapshot to confirm the chart actually shows two distinct points in the
right order, the split `.zip` path, and the detail view's math (correctly
distinguishing "latest" from "history").

## Fixed: "Chart is not defined" on Fleet Overview

Fleet Overview's detail modal was pinned to Chart.js version `4.4.4` via
cdnjs — but that exact version was never published there (cdnjs lagged
behind npm/jsDelivr for that release; see
[chartjs/Chart.js#11892](https://github.com/chartjs/Chart.js/issues/11892)).
That made the CDN `<script>` tag 404 silently, so `Chart` was never
defined, and clicking any vehicle row threw `Chart is not defined` the
moment the detail modal tried to draw its charts.

Fixed by pinning to `4.4.1` instead — a version confirmed to actually
exist on cdnjs. As a safety net for the future, `fleet_overview.js` now
also checks `typeof Chart === 'undefined'` before using it: if the CDN
ever fails to load for any reason (offline, a blocked domain, a future
CDN hiccup), the detail modal still opens and still shows the latest
odometer/tyre readings — it just shows a plain-language message in place
of the charts instead of crashing.

## Fleet Overview: Download All Data (Excel with real charts)

A **Download All Data** button on Fleet Overview exports everything that's
been uploaded into one `.xlsx` file:

- **One sheet per vehicle type** — `Car`, `Bus`, `Double Decker Bus` — each
  named exactly that and holding only that type's history.
- **One block per plate** within each sheet: a red plate-number header, a
  metadata line (route, last updated, entered by), and a bordered history
  table (one row per uploaded snapshot, in chronological order) with
  columns for Date, Odometer, and every tyre position seen for that
  vehicle.
- **Two native Excel charts per vehicle** — an Odometer Over Time line
  chart and a Tyre Tread Depth Over Time line chart (one line per tyre
  position) — built with `openpyxl`'s chart support, so they're real
  interactive Excel/LibreOffice/Google Sheets charts referencing that
  vehicle's own table, not static images. They open and work the same way
  whether or not the reader has this app running.
- Vehicle types with no uploaded history yet show a plain "No history
  uploaded yet for this vehicle type" line instead of an empty, confusing
  sheet.
- Blocked (with a clear message) if nothing has been uploaded at all yet.

This was tested by actually opening the generated workbook back up with
openpyxl and checking it from the inside: correct sheet names, each
vehicle's table has the right values in the right chronological order,
and — most importantly — the exact number of embedded charts per sheet
with the correct per-vehicle titles, confirming the charts are wired to
the right vehicle's data rather than just looking right.

## Fixed: split-download files inside the .zip now have unique names

When Dashboard's **Download Spreadsheet** splits into per-type files (no
vehicle-type filter selected), the three files inside the `.zip` used to
be named plainly — `car.xlsx`, `bus.xlsx`, `doubledecker.xlsx`. Downloading
twice and extracting both into the same folder would silently overwrite
the first download's files with the second's.

Each file now carries the same date/time stamp as the `.zip` itself, e.g.
`car_20261004_160138.xlsx`, `bus_20261004_160138.xlsx`,
`doubledecker_20261004_160138.xlsx` — so every download's files are
uniquely named and safe to extract alongside earlier ones without
conflicts.

## Tutorial updates: right-click-to-delete, and a new Fleet Overview tour

**Dashboard tutorial** now includes three new steps between "Download the
Spreadsheet" and "Clear All Data": it right-clicks a real card to pop open
the actual context menu, chooses "To Delete" to turn on real selection
mode (checkboxes genuinely appear, with the right-clicked card pre-ticked),
then points at the real Delete Selected / Cancel Selection controls —
cleaning itself up (closing the menu, exiting selection mode) before
moving on, consistent with how the rest of the tour works.

**Fleet Overview now has its own guided tour** (a Tutorial button in its
top bar, same as the Dashboard) covering: uploading spreadsheets, the
three per-type tables, clicking a row (it actually opens a real vehicle's
detail view if one exists), the latest readings + trend charts, Download
All Data, and Clear Fleet History. If nothing's been uploaded yet, the
steps that need real data gracefully fall back to a plain explanation
instead of highlighting something invisible.

Both were tested against three scenarios — the Dashboard tour, the Fleet
Overview tour with real uploaded data, and the Fleet Overview tour with
nothing uploaded yet — confirming every step finds its real target when
one exists, falls back cleanly when it doesn't, and leaves no stray state
behind afterward (no open context menus, no leftover selection mode, no
checked boxes, no modal left open).


## ESP32 tyre gauge (any number of readings + the average per tyre)

Tyres can now be recorded two ways, per tyre, on the same vehicle:

| Method | What is stored |
|---|---|
| Typed by hand | One value in `tyres_json` (exactly as before). No entry in `tyre_readings_json`. |
| ESP32 gauge | The **average** in `tyres_json` (so the spreadsheet export, Fleet Overview, chips and flags keep working unchanged) **plus** every value in the `tyre_readings_json` column: `{"FL": [r1, r2, ... rN, avg]}` - N can be **any number** (at least 1 reading + the average, at most 99) and the **last value is always the average**. |

Old rows that predate the column load fine (they are simply "manual").

### Choosing a device (technician home page)

The technician home page has an **ESP32 Gauge** panel with a drop-down:
**Device 1 / Device 2 / Device 3** (`ESP_001` / `ESP_002` / `ESP_003`). It is
chosen **once** there - not when adding a vehicle - and then applies to every
vehicle the technician adds. It is kept in the login session, and the browser
also remembers it so it is re-applied automatically at the next login on the
same phone (the drop-down always shows what is active). Each ESP32 publishes on
a topic that carries its own `DEVICE_ID`, and the server delivers it **only to
technicians who selected that device**, so several technicians can work with
different gauges at the same time. Tapping a tyre box with no device selected
shows a hint and does not listen (typing still works).

Under the drop-down is a **link light** (the same one as in the Android app):
green **"Server is running"**, gold **"Connecting..."**, red **"Server error"**
(tap it to retry). It shows whether the server's connection to the MQTT broker
is up. Hover it for the reason when it is red.

To add or rename devices edit `ESP_DEVICES` in `app.py`.

### How the gauge talks to the app: MQTT (replaces the old HTTPS POST)

The gauges no longer POST to the web server. They **publish to an MQTT broker**,
exactly like they do for the SMRT Technician Android app, so one gauge works with
the phone app and the web app alike:

```
topic     <prefix>/ESP_00N/measurement      N = 1, 2 or 3
payload   r1;r2;...;rN;avg                   e.g.  1.10;1.15;1.12;1.08;1.11;1.11   (any N; the LAST value is the average)
reply     <prefix>/ESP_00N/ack              {"success":true,"tyre":"FL","average":1.11}
                                            {"success":false,"error":"Expected 6 values ..."}
```

A browser cannot speak MQTT to a TCP broker, so **the Flask server is the MQTT
client** (`esp_mqtt.py`): it stays subscribed to `<prefix>/+/measurement` and the
technician's page still polls `/technician/esp/poll` once a second, as before.

1. Technician taps a tyre box. The page calls `POST /technician/esp/arm` and shows
   a pulsing **"Listening for ESP32..."** under that box.
2. The ESP32 publishes its values (any number of readings, then the average) to `<prefix>/ESP_00N/measurement`.
3. The server uses a message **only if a box is armed for that device**; otherwise
   it is ignored silently (no reply, so a phone and the web app can share a broker
   without sending conflicting replies). If several technicians selected the same
   device, the one who tapped a box most recently gets it. The page fills the box
   with the **last value (the average) only** and shows a green **✔ Received**. Every value
   is sent back on **Complete** and saved.
4. The server publishes the ack. A bad message (fewer than 2 numbers, more than 100, a value
   outside 0-30 mm, text instead of a number) is **rejected with an error ack** and
   never reaches the page.
5. **The box keeps listening after it has received a value.** While the
   technician stays in the box, every new message *replaces* the previous
   readings. Listening stops when the technician types in the box, taps another
   tyre, taps away from a box that already holds an ESP32 value, or closes/completes
   the wizard. Typing over an ESP32 value turns that tyre into a manual entry.

Accepted payload forms (same tolerance as the Android app): the raw text, a quoted
string, a trailing `;`, spaces around the numbers, or JSON such as `{"value": "..."}`,
`{"values": [..numbers..]}` or any field holding the `r1;r2;...;avg` string.

**Settings** (`.env.local`, or the environment variables on Render; the same names as
the Android app's `smrt.properties`):

| Variable | Meaning |
|---|---|
| `MQTT_URI` | `tcp://host:1883` or `ssl://host:8883`. **Blank = Eclipse's free public test broker** (`test.mosquitto.org`, no login), built in, so it works with nothing configured. |
| `MQTT_USER` / `MQTT_PASSWORD` | Only for your own broker. |
| `MQTT_TOPIC_PREFIX` | Topic prefix. Default on the public broker: `smrt-2d736b85`. Use `smrt` with the `broker/acl.conf` in this project. |
| `MQTT_ENABLED` | `0` switches the gauge link off (offline work). The light then shows "Gauge link is switched off". |

> **Public broker = anyone can read and publish.** The private topic prefix is your
> only privacy, so keep it unique and use the **same** value in the web app, the
> Android app and the simulator. For real use run your own broker: see
> `broker/SETUP.md` (Mosquitto with TLS on 8883, a login for the gauges and one for
> the apps, and an access-control list so a gauge login can only publish readings
> and the app login can only listen for them and reply).

**Connection behaviour:** the link opens on the first technician page load (never at
import time, so Flask's debug reloader and tests don't open a second one), retries
every 4 seconds if the broker is unreachable, renews its subscription after every
reconnect, and uses MQTT 3.1.1 with a clean session and a 30 s keep-alive, like the
Android app. It only needs **outbound** access to the broker (fine on Render or
behind ngrok).

**Run a single server process.** The arming state and the MQTT connection live in
memory: two processes would both receive every reading. Use one gunicorn worker
(`gunicorn app:app --workers 1 --threads 8`) or the default `python3 app.py`.
While a page is open it polls once a second, which keeps its box armed; if the page
goes away (tab closed, phone asleep) the box is dropped after 120 s without a poll
(`ESP_IDLE_TIMEOUT_SECONDS`).

**Test without hardware:**

```bash
python3 tools/esp32_simulator.py                      # Device 2: press Enter to publish a random reading
python3 tools/esp32_simulator.py 3                    # Device 3
python3 tools/esp32_simulator.py -n 9                 # random message with 9 readings + the average
python3 tools/esp32_simulator.py ESP_002 1.1 1.2 1.3 1.2 1.1 1.18   # values exactly as given (last = average)
python3 tools/esp32_simulator.py ESP_002 1.0 1.2 1.1                # any count: 2 readings + average
python3 tools/esp32_simulator.py ESP_002 -a 1.1 1.2 1.3             # -a: the average is computed for you
python3 tools/listen_test.py                          # second window: prints every reading reaching the broker
```

Both tools read the same `MQTT_*` settings as the app and print the app's ack. Select
the same device on the home page, tap a tyre box ("Listening..."), then run one.
The old `esp_test_sender.py` and the `/api/esp/measurement` endpoint (and its
`ESP_API_KEY`) are gone: any firmware that still POSTs over HTTPS must publish to MQTT instead.

### Staff dashboard: range bars

In an expanded card, every ESP32-measured tyre shows a range bar:

- The line runs **exactly from the lowest reading to the highest reading** —
  both ends of the line are checkpoints, and nothing extends beyond them.
- Each **gold point** is a reading. Readings with the **same value share one
  point**, with a ×2 / ×3… badge; clicking it names which readings they are
  (e.g. "Readings 3, 4 and 5: 12.00 mm"). If all the readings are identical
  there is a single point and no line.
- The **red diamond** above the line is the average (it never covers a point).
- **Every individual reading is also listed as a chip** (R1 … RN, however many the gauge sent) under the
  bar. Hovering a chip lights up its point; clicking a chip or a point shows
  the exact value in a floating label (click again, Esc, or click elsewhere to
  close).
- Manually typed tyres show a "Manual entry" tag instead, since they only
  have one value.

### Tutorials

Technician tutorial: the **"Choose Your Device"** step now has a hands-and-phone
animation (same as the Android app): a thumb presses the gauge's button, a message
travels over the internet, and the tyre box on the phone fills in with the reading.
It is drawn by `static/js/device_demo.js` (any tutorial step can start such an
animation with a `data-demo="..."` container; see `_tutStartDemos` in `tutorial.js`),
and it shows one still frame if the system has "reduce motion" switched on.
The tyre step now mentions both methods, plus two new
steps ("Measure with the ESP32 Gauge" with a live listening-to-received demo
that also explains re-measuring replaces the old value, and "Typing Still
Works"). Staff tutorial: new "ESP32 Range Bars" step with a sample bar that
includes two identical readings merged into one point.

### Other small fixes made along the way

- Number-input spinner arrows are hidden on tyre boxes (a click on a spinner
  typed a stray `0`, which would cancel listening).


## Staff dashboard: expanded card layout (two columns)

Opening a vehicle card no longer fills the screen with the photos:

- **Left column (270 px):** the **license plate** photo on top and the
  **odometer** photo underneath, both shown small (plate max 78 px tall,
  odometer max 135 px tall), each with its text box and *Ask AI* button right
  below it.
- **Right column:** the **Route Type** switch (buses / double deckers only) at
  the top, then **Tyre Tread Depth** - one row per tyre with its range bar,
  a chip for every reading and the average.
- Screens narrower than about 720 px stack the columns (photos side by side
  when they fit); on phones each tyre becomes "name + average" on one line
  with its range bar full width underneath.
- Staff tutorial: the photo, route type, tyre and range-bar steps now point at
  the new positions.

Layout lives in `templates/staff.html` (`ic-body-layout` > `ic-media-col` /
`ic-detail-col`) and the last block of `static/css/style.css`.


## Fleet Overview: wear-rate chart

Opening a vehicle in **Fleet Overview** now shows three line charts (same
card style, same per-tyre colours in the two tyre charts):

1. Odometer Over Time (km)
2. Tyre Tread Depth Over Time (mm)
3. **Tyre Wear Rate Over Time (mm/km)** - new

How the wear rate is calculated (`compute_wear_rates()` in `app.py`, returned
by `/staff/fleet_overview/vehicle` as `history[i].wear` and `wear_summary`):

- For each tyre, each snapshot is compared with that tyre's previous valid
  snapshot: `(previous depth - depth) / (odometer - previous odometer)`.
  The rate is plotted at the later snapshot, so the first snapshot has none.
- An interval is skipped (a gap in the line) when the odometer did not go up,
  or when the tread got deeper (a replaced tyre or a mis-keyed value). After a
  replacement the new depth becomes the baseline for the next interval.
- Under the chart, **Average wear rate** chips show each tyre's total tread
  lost divided by total km over its valid intervals.
- With fewer than two usable snapshots (or no numeric odometer readings) the
  chart is replaced by a short "not enough data yet" note.

The downloaded Excel workbook is unchanged (still odometer + tread charts).


## Fleet Overview now syncs from the Dashboard (no more uploads)

- **Upload removed.** The upload card and `/staff/fleet_overview/upload` are gone.
  Opening Fleet Overview (and its vehicle detail / Download All Data) syncs
  `fleet_history` from the Dashboard automatically (`sync_fleet_from_dashboard()`
  in `app.py`).
- **What syncs:** every Dashboard vehicle with **both** a plate number and an
  odometer reading becomes one snapshot, dated by its `last_edited` time. Each
  snapshot stores the Dashboard `vehicle_id` (new `fleet_history.vehicle_id`
  column, added by `schema.sql` on startup), so correcting a plate/odometer later
  *updates* that snapshot instead of leaving a stale one. Old snapshots from the
  upload era are adopted (linked) when they match a Dashboard vehicle on
  type + plate + date, so nothing is duplicated.
- **Pending count:** vehicles missing a plate and/or odometer can't sync. The page
  shows how many are "yet to be updated" (split by vehicle type and by what's
  missing) with a **Fill in on Dashboard** button that opens `/staff?incomplete=1`.
- **Fleet Overview mirrors the Dashboard.** It only shows vehicles that exist on the
  Dashboard right now: deleting a vehicle there (Delete Selected, Clear All Data, a
  technician deleting their own inspection, or the Android app deleting in the
  database) removes its snapshot here the next time the page loads, and a vehicle that
  is no longer complete (plate or odometer cleared) drops out too. Old snapshots from
  the spreadsheet-upload era that match no Dashboard vehicle are removed the first time
  the page loads, so **download a copy first** (Download All Data) if you still need them.
  The **Fleet-only** removals below ("Delete Selected" / "Clear Fleet History") still just
  hide vehicles from this page while they stay on the Dashboard.

## Dashboard filters

- **New "Incomplete" pill:** shows only vehicles missing a plate or odometer. Combines
  (AND) with type/route filters; **All** clears it. Its count updates live as you fill
  fields; a card you just completed stays visible until the next filter change.
  Download and Clear All Data honour it too (`incomplete` param), so "what's shown"
  still equals "what's exported/deleted".
- **Feeder / Trunk are now mutually exclusive:** clicking one deselects the other;
  clicking the active one turns both off.


## Fleet Overview: delete specific vehicles

- **Same flow as the Dashboard.** Right-click a row in any of the three tables and choose
  **To Delete**. Checkboxes appear and that row is pre-ticked; tick more (clicking a row
  also ticks it), then **Delete Selected (n)**. **Cancel Selection** backs out.
- **One row = one plate**, so deleting a row removes that plate's *entire* history (every
  snapshot). The confirmation shows how many vehicles and snapshots will go. The
  Dashboard itself is never touched. Route: `POST /staff/fleet_overview/delete_selected`.
- **Removals stick.** Because Fleet Overview re-syncs from the Dashboard on every load, a
  deleted snapshot would otherwise reappear immediately. Removals are recorded in the new
  `fleet_history_excluded` table (type + plate + snapshot date) and the sync skips them.
  A *new* inspection of the same plate has a new date, so it syncs normally.
- **Clear Fleet History now stays cleared** (it records exclusions too, instead of being
  re-filled by the next page load).
- **Undo:** when any Dashboard vehicles are being skipped, the sync card shows
  "N Dashboard vehicles you removed from this page are being skipped -
  **Restore removed vehicles**" (`POST /staff/fleet_overview/restore`), which clears the
  exclusions and re-syncs.


## Technician side: "Received" vs "Manually Added", confirmation, clickable tyres

Each tyre box now says where its value came from:

| Value | Shown under the box | Saved as |
|---|---|---|
| Sent by the gauge over MQTT (any number of readings, last = average) | green **✔ Received** (plus "average of N readings") | the average in `tyres_json` and every value in `tyre_readings_json` |
| Typed by hand | orange **✔ Manually Added** | one number in `tyres_json`, no readings |
| Empty | nothing | - |

- Typing over a gauge value turns that tyre into **Manually Added** (its readings are discarded); emptying
  the box clears the label. When an existing inspection is opened for editing, each box shows its label too.
- **Complete** asks before saving if any tyre was added manually: a pop-up "Values added manually" lists those
  tyres (e.g. *Front Left: 3.40 mm*) and asks "Are you sure you want to continue?" with **Cancel** (stay and
  keep editing) and **Confirm** (save). No pop-up when every tyre came from the gauge, and the usual
  "enter the tread depth for ..." checks still come first.
- **The tyres in the diagram are buttons.** Tapping a tyre selects that tyre's text box (same as tapping the
  box: the tyre lights up gold and the page starts listening for the gauge). They also work from the keyboard
  (Tab to a tyre, Enter or Space).
- The technician tutorial mentions all of this (diagram tyres, Received, Manually Added, the confirmation).
