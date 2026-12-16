# Provider terms review — HD-08

Field audit HD-08 remainder: "Review URLs, attribution links, service terms,
cache and client identification separately for each source before
distribution." The always-visible credit line landed in PR #115; this is the
per-provider paperwork. Reviewed 16 Dec 2026 against `main`
`482712fb9cbcd6e917de6f9b1969c36b30701f12`. Every web source below was
accessed 16 Dec 2026. Anything not verified from a provider page or the code
is labelled **UNVERIFIED** — no terms are invented here. This is an
engineering inventory, not legal advice.

## Verdict up front

**Do not distribute a revenue-generating build (Free with the Pro upgrade, or
Pro) on the current live-tile setup until items 1–3 are closed.** The credit
line is visible, but two of the three credit strings were incomplete (fixed
in this change, see §3), no app-identifying User-Agent is set anywhere, the
tile cache behaviour is unexamined, and the Esri satellite layer is used
unauthenticated with no ArcGIS subscription on record.

Ranked pre-distribution actions:

1. **Esri (Satellite): get licensed or replace the layer.** ArcGIS Location
   Platform licensing says commercial/revenue-generating apps must use access
   tokens from an ArcGIS Location Platform subscription for all service
   requests and ensure all calls are authenticated [E1]. HuntingDog sends no
   token/API key. Either (a) obtain a subscription, authenticate tile
   requests, and keep the attribution in §3, or (b) swap Satellite for a
   provider whose terms clearly allow this use, or (c) get Esri's written
   confirmation that the classic unauthenticated endpoint is exempt for this
   app — that exemption is **UNVERIFIED** (the service's own terms link
   could not be read in this review; see §4.3).
2. **Set a distinct app User-Agent for tile requests** (all three live
   providers). OSMF requires a clear, unique User-Agent naming the app and
   says generic/library-default agents will be blocked [O1]. No User-Agent
   is set in the app today (§2). Spec in §5.1.
3. **Verify the MapLibre tile cache** honours HTTP caching headers (or holds
   tiles ≥ 7 days) and sends no `no-cache` headers [O1]. Currently
   **UNVERIFIED** — the app sets no cache policy (§5.2).
4. **MN DNR seed content: confirm commercial permission.** The bundled Atlas
   seed transcribes DNR regulation pages; DNR's website copyright notice
   requires permission for commercial use in other formats/media, and its
   geographic-data licence bars selling the data without written permission
   [D1][D2]. Get permission or a written determination that transcribed
   facts with attribution are clear, before selling Pro. Spec in §4.4.
5. **Attribution links/details one tap away.** The ⓘ control shows source
   text but no licence link. OSM attribution guidance expects a way to reach
   origin/licence information (e.g. openstreetmap.org/copyright) [O2]. Spec
   in §5.3. (Credit strings themselves are fixed in this change.)
6. **Never point a future tile fetcher at these three providers.**
   `MapDownloadService` has no transport/provider wired today; OSMF prohibits
   bulk/offline downloading from `tile.openstreetmap.org` outright [O1], and
   OpenTopoMap embedding is conditioned on not mass-downloading [T1]. Any
   "download area" feature needs a provider that explicitly allows it (§5.4).
7. **Long offline-pack credit truncation.** The credit line is capped at
   2 lines with ellipsis (`MapScreen.kt`), so a long imported-pack
   attribution can be cut. The audit acceptance check names this case.
   Spec in §5.3.

## 1. Method

- Grepped the full tree at the reviewed commit for `http(s)://` URLs/hosts
  in code, assets, manifests and docs; read the two bundled seed databases
  (`atlas_ref_seed.db`, `layer_catalog_seed.db`) row values for URL/attribution
  fields; traced network call sites (`HttpsURLConnection`, WebView,
  MapLibre `FileSource` transform, Play Billing).
- Read each provider's own policy/licence page (cited per claim). Secondary
  sources are used only where labelled, and never as the sole basis for a
  "compliant" verdict.

## 2. Inventory — every external provider contacted or embedded

### 2.1 Contacted at runtime

| # | Provider | Endpoint / mechanism | Where in code | When |
|---|---|---|---|---|
| 1 | OpenStreetMap Foundation raster tiles | `https://tile.openstreetmap.org/{z}/{x}/{y}.png` | `LiveMapStyle.STREET_TILES`; default layer when no activity default applies (`ActivityMapDefaults`) | Street mode, interactive viewing via MapLibre |
| 2 | OpenTopoMap raster tiles | `https://tile.opentopomap.org/{z}/{x}/{y}.png` | `LiveMapStyle.TOPO_TILES`; default for most hunting/trapping/hiking activities (`assets/map/activities.json`) | Topo mode |
| 3 | Esri ArcGIS Online World Imagery | `https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}` | `LiveMapStyle.SATELLITE_TILES`; default for waterfowl/fishing/scout activities | Satellite mode |
| 4 | Minnesota DNR website | `https://www.dnr.state.mn.us/lakefind/index.html` plus per-record `source_url`s from the Atlas seed; host allowlist `dnr.state.mn.us` + subdomains, HTTPS only | `AtlasRepository.LAKEFINDER_URL`, `DnrMiniBrowser.kt` (`DnrUrlPolicy`) | User opens a DNR reference/LakeFinder in the in-app WebView |
| 5 | Hugging Face (model file host) | `https://huggingface.co/LiquidAI/LFM3-1.7B-GGUF/resolve/main/LFM3-1.7B-Q4_K_M.gguf` (one pinned catalog entry; other downloads are user-supplied URLs) | `SharedModelCatalog` in `SharedGgufModels.kt`; fetched by `SharedGgufDownloader` / `GgufModelStore` (`HttpsURLConnection`, no redirects, Range resume, SHA-256 pinned) | User explicitly downloads the recommended GGUF model |
| 6 | Google Play Billing | Play Billing Library 7.1.1 (`billing-ktx`), Free flavour only | `app/src/free/.../PlayBillingGateway.kt` | Free→Pro upgrade purchase flow |

Notes on the runtime surface:

- **No weather, routing, geocoding or search provider is contacted.** Wind
  is manual entry (`HoundToolRouter`: "no live weather is supplied");
  `assets/routing-config.json` has `"engine": null` and no endpoint;
  `RoutingConfig`/`RoutingTilePack` are contracts with no engine or URL.
  HuntCast/IdealWind take forecasts as inputs; nothing fetches one.
- **No tile bulk-download transport exists.** `MapDownloadService` /
  `PackDownloadQueue` plan, budget and checkpoint downloads but own no
  transport and name no provider ("the tile fetcher … are follow-up
  wiring"). Offline packs are user-imported MBTiles/PMTiles files
  (`LocalMapStyle`, `OfflineMapPackManager`); the app does not fetch them.
- **Live-tile egress is host-pinned.** `NativeMapCanvas` installs a MapLibre
  `FileSource` resource transform that only passes `asset://`, `file://`,
  `pmtiles://file://`, `mbtiles:///` and — only when live tiles are allowed
  (not Offline mode) — URLs whose host is exactly one of the three tile
  hosts above (`LiveMapStyle.isAllowedLiveTileUrl`, HTTPS, no userinfo).
  Everything else is rewritten to a blocked local resource. Glyphs/sprites
  are bundled; no style JSON, font or sprite is fetched.
- **No client identification is set.** There is no `User-Agent` header, API
  key, access token or client ID anywhere in `app/src/main` (grep-verified).
  The two `HttpsURLConnection` downloaders set only `Accept-Encoding:
  identity` and `Range`. MapLibre is initialised with
  `MapLibre.getInstance(context)` and no HTTP customisation, so tile
  requests carry whatever MapLibre Native 11.8.0 sends by default —
  **UNVERIFIED** what that string is (see §5.1). The DNR WebView sets no
  custom user-agent either, so it presents the platform WebView default.
- **No cache policy is set.** Nothing configures MapLibre's ambient/offline
  cache size, TTL or header handling; no `Cache-Control`/`Pragma` headers
  are added by app code. Resulting behaviour is MapLibre-default and
  **UNVERIFIED** against provider cache rules (§5.2).
- Speech recognition/TTS use on-device Android engines
  (`AndroidOfflineVoiceBackend`, on-device recognizer required); no cloud
  speech provider. DJI is a key-shaped stub only (`DJI_APP_KEY` from
  gitignored `local.properties`, no DJI SDK dependency, bridge reports
  unavailable) — no DJI service is contacted.

### 2.2 Embedded content / data (no runtime contact)

| Content | Source | Terms surface |
|---|---|---|
| Atlas seed DB (`atlas_ref_seed.db`): 4 hunting seasons, 3 fishing regs, 2 public lands, 14 survival guides | Transcribed from MN DNR pages; per-row `source_url`, all rows `UNVERIFIED`, "Verify with MN DNR" in UI | §4.4 — commercial-permission question |
| Layer catalog seed (`layer_catalog_seed.db`): 12 layers / 10 sources | Seed only; **every `url_template` is NULL** ("served from offline packs or unwired, never invented URLs") | No provider contacted. Attribution strings name USGS topo / Terrarium DEM / aerial imagery as *future* pack sources — if packs are ever built from those, their terms must be reviewed then. USGS National Map data is public domain with a requested acknowledgment [U1], but nothing USGS is fetched or bundled today |
| User-imported offline packs (MBTiles/PMTiles) | User-supplied files; attribution read from pack metadata (`AndroidMapPackInspector`, capped 4096 chars) and shown in the credit line | Provider unknown by construction; app shows the pack's own credit (truncation caveat, action 7). Redistribution of packs is the user's act; the app must not bundle third-party packs without their own review |
| User-supplied GGUF URLs | User enters URL + expected SHA-256; HTTPS-only, no userinfo/fragment | Model licence is the user's/publisher's; Pro flavour refuses entries not cleared for commercial use (`GgufModelStore`) |
| LFM3-1.7B model weights (downloaded, not bundled) | Liquid AI via Hugging Face (row 5 above) | LFM Open License v1.0, §4.5 |
| Bundled libraries (MapLibre Native 11.8.0 BSD-2-Clause, llama.cpp fetched at build time from GitHub, AndroidX etc.) | Maven Central / Google Maven / GitHub at build time only | Already inventoried in `THIRD_PARTY_LICENSES.md` / `NOTICE` / `manifests/third_party_dependencies.json`; out of HD-08 scope except MapLibre's runtime behaviour (§5). MapLibre removed end-user telemetry tracking [M1] — secondary source, **UNVERIFIED** for 11.8.0 specifically; no telemetry endpoint appears in app code |

Namespace URIs that are identifiers, not fetches (GPX `topografix.com`,
KML/WPML namespaces, Android schema) and test-only hosts (`models.test`,
`example.invalid`, …) are not providers.

## 3. Credit strings — fixed in this change

`LiveMapStyle.attribution()` before → after (always-visible line in
`MapScreen.mapCreditLine`, MapLibre's own attribution control stays off):

| Mode | Before | After | Why |
|---|---|---|---|
| Street | `© OpenStreetMap contributors` | unchanged | Matches OSMF's typical credit [O1][O2] |
| Topo | `© OpenTopoMap contributors` | `Map data: © OpenStreetMap contributors, SRTM \| Map style: © OpenTopoMap (CC-BY-SA)` | OpenTopoMap's prescribed licence text credits OSM contributors + SRTM for data and OpenTopoMap (CC-BY-SA) for rendering [T1]; the old string credited neither the data sources nor the licence |
| Satellite | `Esri, Maxar, Earthstar Geographics` | `Powered by Esri \| Source: Esri, Vantor, Earthstar Geographics, and the GIS User Community` | Esri requires "Powered by Esri" plus data-source attribution [E1][E2]; the service's current `copyrightText` reads "Source: Esri, Vantor, Earthstar Geographics, and the GIS User Community" [E3] — Maxar is now Vantor and the GIS User Community was missing |

`LiveMapStyleTest.attributionIsPresentForLiveModes` now asserts the SRTM /
CC-BY-SA / Powered-by-Esri / Vantor / GIS User Community elements so the
strings cannot silently regress. The longer Topo/Satellite lines must be
eyeballed on device at large text / landscape (audit acceptance check) —
they share the 2-line ellipsis cap noted in action 7.

## 4. Per-provider terms and compliance

### 4.1 OpenStreetMap Foundation — `tile.openstreetmap.org` (Street)

Terms (OSMF Tile Usage Policy [O1], accessed 16 Dec 2026):

- Use exactly `https://tile.openstreetmap.org/{z}/{x}/{y}.png`. **App: yes.**
- Visible licence attribution on the map, not hidden behind toggles;
  typically "© OpenStreetMap contributors". **App: yes** since #115
  (always-visible line; built-in control off). Attribution guidance also
  expects access to origin/licence info, e.g. a link to
  openstreetmap.org/copyright [O2]. **App: gap** — ⓘ shows text only, no
  link (action 5).
- Valid, distinct User-Agent naming the app (contact URL/email optional);
  library defaults "will be blocked"; `X-Requested-With` app ID acceptable
  but a real User-Agent still recommended. **App: gap** — none set;
  MapLibre default **UNVERIFIED** (action 2).
- Cache per HTTP headers, or ≥ 7 days if headers can't be read; never send
  `no-cache` headers. **App: UNVERIFIED** — no cache config (action 3).
- No bulk downloading, prefetch, or offline-use features against this host.
  **App: compliant today** — interactive viewport tiles only; offline packs
  are imported files; no fetcher exists. Must stay that way (action 6).
- Best-effort, no SLA; access may be blocked/withdrawn without notice;
  commercial services are warned they may lose access. Recommended: don't
  hard-code the URL, publish a contact email, add a "report a map issue"
  link. **App: risk accepted only if** Street is treated as a convenience
  layer that can vanish — it is currently the fallback default. Before
  distribution, decide: keep with eyes open, or move Street to a contracted
  / self-hosted OSM-derived provider. No prior-permission requirement
  appears in the current policy text [O1] (older versions had one for heavy
  use); volume-based blocking remains possible at any scale.
- No API key / client ID exists for this service. Referer rules are
  web-only; native apps need none [O1]. Rate limits: none published —
  enforcement is by blocking abusive patterns (**UNVERIFIED** thresholds).

Verdict: **GAP — actions 2, 3, 5; distribution risk decision required.**

### 4.2 OpenTopoMap — `tile.opentopomap.org` (Topo)

Terms (OpenTopoMap about/usage page [T1], accessed 16 Dec 2026; German,
translated here):

- Tiles under CC-BY-SA: free use including commercial use, with attribution
  and share-alike on redistribution; prescribed visible credit is the
  Kartendaten/Kartendarstellung line adopted in §3. **App: fixed in this
  change** (was incomplete).
- Embedding in a web project or app is welcome provided the server is not
  heavily loaded, e.g. by mass downloads; no availability guarantee; a short
  note about the use is appreciated. The OSM wiki summary adds: contact
  them for bigger projects [T2]. **App: compliant for interactive use**;
  before a public/commercial launch, send the courtesy note and treat
  Topo as best-effort (it is the default for most activities, so an outage
  or block hits the primary experience). What counts as a "bigger project"
  is **UNVERIFIED**.
- Published tile path is `https://{a|b|c}.tile.opentopomap.org/{z}/{x}/{y}.png`
  [T1]; the app uses the bare `tile.opentopomap.org` host (also listed on
  the wiki [T2]). Whether the bare host is a supported, load-balanced
  endpoint or a single box is **UNVERIFIED** — confirm, and consider
  rotating a/b/c subdomains (allowlist + style change; §5.4).
- No User-Agent, cache, rate-limit, API-key or client-ID terms are
  published on the usage page (**UNVERIFIED** whether any exist elsewhere).
  Applying the OSMF identification/cache discipline (actions 2–3) is the
  safe default for a volunteer-run server.
- Share-alike: redistributed map imagery derived from these tiles (e.g.
  exported/shared map screenshots or printed maps, if ever added) must be
  CC-BY-SA with attribution. The app currently has no map-image export;
  keep this constraint attached to any future export feature.

Verdict: **GAP (small) — credit fixed here; courtesy contact + bare-host
confirmation + actions 2–3 before distribution.**

### 4.3 Esri ArcGIS Online — World Imagery (Satellite)

Terms (ArcGIS Location Platform licensing [E1] and Esri attribution
requirements [E2], accessed 16 Dec 2026):

- Commercial/revenue-generating apps may deploy on ArcGIS Location
  Platform, but must use access tokens from their subscription for all
  service requests, follow the platform agreement, and ensure all calls are
  authenticated [E1]. **App: gap** — no subscription, token, API key or
  authentication of any kind; tiles are fetched anonymously from the
  classic `server.arcgisonline.com` endpoint. HuntingDog is
  revenue-generating by design (Free→Pro billing, Pro edition), so this is
  the single largest distribution blocker in this review.
- Attribution: "Powered by Esri" clearly displayed, plus data-source names
  always visible at the bottom of the map, kept current as providers change
  [E2]. **App: fixed in this change** to the service's current
  `copyrightText` [E3]; re-check that string before each release (it
  already changed once: Maxar → Vantor).
- Open-source libraries (MapLibre explicitly listed) may be used, but
  licensing/attribution duties remain [E1]. Using MapLibre instead of an
  ArcGIS SDK does not exempt the app.
- **UNVERIFIED:** whether the classic unauthenticated World Imagery
  endpoint carries separate terms that permit anonymous use in a commercial
  app. The service description points to its terms of use [E3]; that page
  could not be read in this review (fetch returned no extractable text),
  so no exemption is assumed. Also **UNVERIFIED**: tile caching/offline
  rights, rate/transaction limits, and User-Agent requirements for this
  endpoint — none were found on the pages read, and none are assumed
  permissive. Do not bulk-download or cache-extract Esri tiles into packs.

Verdict: **ACTION NEEDED BEFORE DISTRIBUTION — action 1.** Options, in
order of certainty: (a) ArcGIS Location Platform subscription + token-
authenticated requests; (b) replace Satellite with a provider whose
published terms clearly allow commercial app use; (c) written Esri
confirmation for the classic endpoint. Shipping as-is relies on an
unverified exemption.

### 4.4 Minnesota DNR — website, LakeFinder, Atlas seed

Two distinct uses:

**(a) In-app browsing (runtime).** The mini-browser loads official DNR
HTTPS pages at the user's request, host-allowlisted, no scraping, no
caching beyond WebView defaults, no content republished. DNR's site terms
grant individuals permission to view/print for personal use and ask linkers
not to pull text without attribution or graphics/PDFs without permission
[D1]. Viewing live pages in a browser frame is the use the site is
published for; no term found prohibits it. **UNVERIFIED:** any DNR
requirement about in-app WebView framing or user-agent identification —
none was found on the pages read. Keep the allowlist and the "official MN
DNR" labelling; do not add offline caching/scraping of DNR pages.
Verdict: **COMPLIANT as built**, with the framing point unverified.

**(b) Bundled Atlas seed (embedded).** Season/regulation rows transcribed
from DNR pages, shipped in both editions, labelled UNVERIFIED with per-row
source URLs and "Verify with MN DNR" UI copy. DNR claims copyright in site
material; commercial use "in other formats or media" requires permission
(contact: intellectualproperty.dnr@state.mn.us) [D1]. Its General
Geographic Data License Agreement — the licence the seed manifest cites —
is non-exclusive/non-sublicensable, requires acknowledging MNDNR as data
contributor in products built from the data, and bars selling the data
commercially or privately without written MNDNR permission [D2]. Lake
data specifically: commercial re-publication requires agreeing to the DNR
General Data and Software License Agreement [D3] (the app links LakeFinder
live rather than bundling lake data — good).
**App gaps:** no recorded DNR permission for commercial distribution of
the transcribed seed; the in-app acknowledgement is "Verify with MN DNR"
safety copy, not a data-contributor credit. Whether short factual
regulation summaries (dates/limits) are even copyrightable, and whether
the geographic-data licence reaches regulation text at all, is
**UNVERIFIED** — the seed manifest itself notes no dataset-specific
licence was issued and the geographic licence is "the closest published
DNR data licence."
Verdict: **ACTION NEEDED BEFORE COMMERCIAL DISTRIBUTION — action 4:**
request permission/determination from DNR IP, add an explicit
"MNDNR contributed data" acknowledgement in Atlas/About, and keep the
UNVERIFIED/verify copy. Free, non-commercial distribution is lower-risk
but still unpapered.

### 4.5 Hugging Face + Liquid AI LFM3-1.7B (model download)

- The app downloads one pinned file from the publisher's HF repo, only on
  explicit user action, SHA-256-verified, no account/token. HF is a host;
  the governing licence is the model's. No HF term found in this review
  prohibits anonymous public-file download by an app; published rate
  limits exist per plan/IP (**UNVERIFIED** current values — secondary
  sources only; a single 1.1 GB user-initiated download is not a bulk
  pattern). Handle HTTP 429 gracefully if it ever appears.
- LFM Open License v1.0 [L1][L2]: commercial use free below $10M annual
  revenue (legal-entity-wide); at/above, a paid commercial licence is
  required; redistribution must include the licence, retain notices, and
  mark modifications. **App: compliant as built** — weights are not
  bundled or redistributed by the app; the catalog entry records the
  licence name + revenue-threshold note, and the download flow asks the
  user to confirm commercial use. Keep that confirmation; if weights are
  ever bundled/preinstalled, the licence-copy/notice duties attach.
- Functional caveat (**UNVERIFIED**, not a terms issue): both downloaders
  refuse redirects (`instanceFollowRedirects = false`, direct 200/206
  only). Whether the HF `resolve` URL answers 200 directly or redirects to
  CDN storage must be device-verified; if it redirects, the pinned
  download fails closed and needs a redirect policy (allowlist HF/CDN
  hosts, re-verify hash — hash pinning already makes this safe).

Verdict: **COMPLIANT**, with the redirect behaviour to verify on device.

### 4.6 Google Play Billing (Free flavour)

Play Billing Library use is governed by Google's developer/Play terms and
the Android SDK licence (already recorded in
`manifests/third_party_dependencies.json`). No HD-08-specific gap found in
code: billing is Free-only, Pro has no billing SDK (CI-enforced isolation),
and no payment data touches app servers (there are none). Store-listing,
privacy-policy and data-safety declarations for distribution are outside
HD-08 and remain release work. Verdict: **NO ACTION under HD-08.**

### 4.7 Not providers (verified absent)

Weather/forecast (manual wind only), routing/geocoding/search (no engine,
no endpoint), USGS/Terrarium/aerial catalog sources (NULL URLs, seed
text only), DJI (no SDK, no contact), cloud speech (on-device only),
analytics/telemetry (no endpoint in code; MapLibre telemetry removal is
secondary-sourced [M1], **UNVERIFIED** for 11.8.0 — confirm before making
a "no telemetry" store claim). Any of these becoming real re-opens this
review for that provider.

## 5. Specs for the gaps (not implemented here)

Behaviour changes are specced, not snuck in. Only the §3 credit strings +
their test landed with this review.

### 5.1 App-identifying User-Agent (actions 2)

- Set a stable tile-request User-Agent naming the app and version, with a
  contact URL/email Glenn controls, e.g.
  `HuntingDog/<versionName> (+<contact URL>; contact: <email>)` per OSMF's
  example shape [O1]. Apply to all three tile hosts (one HTTP stack).
- Implementation route is **UNVERIFIED** for MapLibre Native 11.8.0 Android
  (HTTP client customisation API / `FileSource` options must be checked
  against that version's docs/source before coding). Acceptance: packet/
  server-log proof on device that tile requests to all three hosts carry
  the new UA and no library-default UA; JVM test pinning the UA format if
  it is built in app code. Same UA (or a browser-like one DNR accepts)
  should be considered for the DNR WebView — decide explicitly, don't
  drift.
- Also set the same identification on the GGUF downloaders
  (`HttpsURLConnection.setRequestProperty("User-Agent", …)`) — polite to
  HF/user hosts and trivial.

### 5.2 Tile cache verification (action 3)

- Determine MapLibre 11.8.0's default ambient cache: location, size cap,
  whether it honours `Cache-Control`/`Expires`/`ETag`, conditional
  revalidation, and eviction. Configure explicitly if defaults fall short
  of OSMF's rule (honour headers or ≥ 7-day TTL; no `no-cache` request
  headers) [O1].
- Acceptance: repeat-view test on device (airplane-mode revisit of a
  viewed area within TTL renders from cache; no tile re-download in logs),
  plus a written note of the configured cache size/TTL in this doc.
- Offline mode must keep blocking live hosts (existing transform) so
  cached live tiles never masquerade as an offline pack.

### 5.3 Attribution presentation (actions 5, 7)

- ⓘ detail: add tappable licence/source links per mode — Street:
  openstreetmap.org/copyright; Topo: opentopomap.org/about + CC-BY-SA;
  Satellite: Esri terms/attribution page; Offline: pack attribution in
  full. Links open in the system browser (not the DNR-allowlisted
  WebView). Keep the always-visible short line as-is.
- Long pack credit: raise/remove the 2-line cap for the credit line (or
  shrink-to-fit), and verify with a synthetic 500-char pack attribution at
  320 dp, landscape, and 200% text — the audit's acceptance case. The full
  credit must remain readable without a toggle; the ⓘ expansion is for
  links/details, not for hiding the credit itself.
- Add an About/Data-sources surface listing all providers in §2 with
  credits + links (also the natural home for the MNDNR contributor
  acknowledgement in §4.4 and the LFM licence note).

### 5.4 Provider-switch readiness (actions 1, 6)

- Make live tile templates/attribution data-driven (remote-config or at
  least a single reviewed config file) so a provider can be swapped
  without an app release — OSMF recommends not hard-coding [O1], and Esri
  may force a swap. Until then, any template change must update
  `LIVE_TILE_HOSTS`, attribution, this review, and `LiveMapStyleTest`
  together.
- OpenTopoMap a/b/c subdomain rotation, if adopted, needs the allowlist
  extended to exactly those three hosts (never a wildcard).
- Hard rule for any future download-area/offline-tile feature: provider
  terms must explicitly permit bulk/offline use, recorded in this doc
  before wiring a transport into `MapDownloadService`. OSMF tiles are
  prohibited for this [O1]; OpenTopoMap mass downloads breach its embedding
  condition [T1]; Esri offline rights are **UNVERIFIED** (§4.3).

## 6. Sources (all accessed 16 Dec 2026)

- [O1] OSMF Tile Usage Policy — https://operations.osmfoundation.org/policies/tiles/
- [O2] OSMF Attribution Guidelines (2021-06-04 draft, accepted by OSMF) —
  https://wiki.OpenStreetMap.org/wiki/Attribution_guidelines/2021-06-04_draft
- [T1] OpenTopoMap — Verwendung/FAQ (usage + licence) —
  https://opentopomap.org/about#verwendung
- [T2] OpenStreetMap Wiki: OpenTopoMap (usage summary, tile licence) —
  https://wiki.openstreetmap.org/wiki/OpenTopoMap
- [E1] ArcGIS Location Platform — Licensing and attribution —
  https://location.arcgis.com/help/licensing-and-attribution/
- [E2] Esri and data attribution —
  https://developers.arcgis.com/terms/attribution/
- [E3] World_Imagery MapServer service description / Copyright Text —
  https://server.arcgisonline.com/arcgis/rest/services/World_Imagery/MapServer
- [D1] Minnesota DNR — Disclaimers, Legal Notices and Policies (copyright
  notice, linking requests) — https://www.dnr.state.mn.us/accessibility.html
- [D2] MNDNR General Geographic Data License Agreement —
  https://www.dnr.state.mn.us/wmas/gps/license.html
- [D3] Minnesota DNR LakeFinder (commercial use of lake maps/data) —
  https://www.dnr.state.mn.us/lakefind/index.html
- [L1] Liquid AI — LFM License (summary + full text) —
  https://www.liquid.ai/lfm-license
- [L2] LFM Open License v1.0 text in the model repo —
  https://huggingface.co/LiquidAI/LFM3-1.7B/raw/main/LICENSE
- [U1] USGS — Terms of Use/Licensing for The National Map (public domain,
  requested acknowledgment) —
  https://www.usgs.gov/faqs/what-are-terms-uselicensing-map-services-and-data-national-map?qt-news_science_products=0
- [M1] MapLibre GL Native announcement (telemetry removed) — secondary —
  https://www.maptiler.com/news/2021/06/maplibre-gl-native-open-source-mobile-sdk-for-android-and-ios/

Code references are to `main` `482712fb` unless noted as changed here.
Re-run this review before first commercial distribution and whenever a
provider, endpoint, credit string, or download feature changes.
