# NEXUS AI — Stage 6.5: Free-Only Infrastructure Optimization & Security Audit

**Audit Date:** 2026-12-12  
**Firebase Project Reference:** `gen-lang-client-0076458171`  
**Contract Baseline:** `NEXUS_ECOSYSTEM_CONTRACT.md` (`v1.0.1` / `schemaVersion: "1.0"`)  
**Policy Constraint:** Strict Zero-Billing & No-Credit-Card Production Architecture  
**Actions Taken:** Read-only architecture audit (`FREE_INFRASTRUCTURE_AUDIT.md` only; no accounts created, no services deployed, no billing activated, no production code/rules altered).

> **CRITICAL DISCLAIMER — FREE TIERS ARE NOT PERMANENT**  
> Cloud vendors reserve the right to shrink free quotas, introduce inactivity pauses, require credit cards for KYC/anti-abuse, or deprecate free tiers entirely (as already happened with Firebase Cloud Storage default buckets moving off Spark and Heroku ending free dynos). Therefore, NEXUS AI's architecture **must keep local-first storage and portable export/import (`nexus.bundle.v1`) as first-class primitives**, treating every remote free-tier provider as a replaceable adapter behind `NEXUS_ECOSYSTEM_CONTRACT.md`.

---

## Executive Summary & Recommended Architecture

Under a **strict zero-billing / no-credit-card** mandate while preserving **React + TypeScript, Express backend, PWA, Tauri Windows, Kotlin/Compose Android, zero-trust security, and `NEXUS_ECOSYSTEM_CONTRACT.md`**, the optimal NEXUS AI architecture separates **Metadata & Identity (Cloud-Synced on Cardless Spark)** from **Media Blobs (Local-First + Optional User-Owned / P2P / Portable Bundle)** and makes the **Express Sync Backend strictly stateless** when hosted on Render Free:

1. **Primary Cloud Metadata & Auth Backbone — Firebase Spark Plan (No Card Required):**
   - **Firebase Authentication** (Google Sign-In via `CredentialManager` on Android / Firebase Web Auth on React/Tauri; zero phone/SMS auth).
   - **Cloud Firestore** (`ai-studio-android-ailab-...` database, `firestore.rules` owner-isolated `/users/{userId}/...`, hard quota capping on Spark = $0 risk).
   - **Firebase AI Logic / Gemini Developer API Free Tier** + **Firebase App Check** (Play Integrity / reCAPTCHA v3), with `freeTierOnly = true` blocking Blaze-only models (`gemini-4-argon`, Nano Banana image generation).
   - **Firebase Hosting (Spark)** or **Cloudflare Pages / GitHub Pages** for React PWA static delivery (note Hosting Spark's 360 MB/day transfer cap vs Cloudflare Pages/Workers cardless free static hosting).
2. **Optional Express Sync Backend (`NEXUS_ECOSYSTEM_CONTRACT.md` `/api/v1/*`) — Stateless Adapter Pattern on Render Free:**
   - Because Render Free **wipes local disk** on 15-minute spin-down/deploy and **deletes Free Postgres after 30 days (+14d grace)**, Express **MUST NOT** store persistent sync records, idempotency logs, tombstones, or media blobs on Render's filesystem or Render Free Postgres.
   - Instead, Express runs **statelessly** on Render Free (`750 hrs/mo`), verifying Firebase ID Tokens via `firebase-admin` and reading/writing canonical sync records, tombstones, and 24-hour idempotency keys directly against **Cloud Firestore** (or an external cardless persistent DB such as **Turso Free** / **Neon Free** if separating Web/Express storage from Firestore), with clients handling cold starts (~60s) via `WorkManager` / exponential backoff.
3. **Media Binary Storage — Decoupled 3-Tier Zero-Billing Model:**
   - **Metadata sync is mandatory/primary; media binary sync is independently optional.** `nexus.media.v1` descriptors (`mediaId`, `mimeType`, `sizeBytes`, `checksumSha256`, `storageRef`) sync freely via Firestore/Sync API without moving multi-megabyte binaries through paid buckets.
   - **Tier 0 (Default):** Client-local media vault (`filesDir/nexus_media` on Android, `AppData` on Tauri, OPFS/IndexedDB on PWA) with `storageRef = "local://{relativePath}"`.
   - **Tier 1 (Zero-Server Cross-Device):** Portable encrypted/checksummed archive export/import extending `nexus.bundle.v1` + direct Client-to-Client transfer (OS Share/Nearby/Quick Share or authenticated LAN/WebRTC DataChannel).
   - **Tier 2 (Optional Zero-Developer-Cost Cloud Media):** User-owned **Google Drive `drive.appdata`** OAuth folder (uses the user's own 15 GB Google Drive quota, **$0 developer storage/egress billing**) or user-configured self-hosted/cardless object store (Backblaze B2 private bucket ≤ 10 GB, or Supabase Free Storage ≤ 1 GB with 7-day pause awareness).

---

## Detailed 10-Task Audit

### Task 1: Cloud Firestore Free-Tier Capabilities (Spark Plan)

Cloud Firestore on the **Spark Plan** remains viable with **no credit card required** and **hard limit enforcement** (requests return quota-exceeded errors cleanly instead of generating overage charges).

- **Verified Quotas:** **1 GiB** stored data (documents + indexes), **50,000 reads/day**, **20,000 writes/day**, **20,000 deletes/day** (reset ~midnight PT), **10 GiB/month** network egress, 1 free database per project.
- **Fit for NEXUS AI Collections (`firebase-blueprint.json`):**
  - All 8 collections under `/users/{userId}/...` (`sessions`, `messages`, `memories`, `knowledgeDocs`, `benchmarks`, `rules`, `projects`, `mediaItems`) store **text and structured metadata** (typical user dataset = ~1–15 MB).
  - At ~5–10 MB per active user, **1 GiB comfortably supports ~100–200 active heavy users** or thousands of casual sessions on a single Spark project.
- **Quota Protection Strategies Needed in Both Clients:**
  - **No per-keystroke Firestore writes:** Batch message updates at turn completion (`sessions/{id}` summary + message doc), keeping active chat sessions well under ~50–150 writes/user/day.
  - **Enable client persistence caches:** Android already configures `100 MB PersistentCacheSettings`; React PWA + Tauri must enable `persistentLocalCache` (IndexedDB) and query deltas/limits (`limit(...)`, listener reuse) so cold restarts do not burn the 50,000 reads/day pool re-fetching unchanged history.
  - **Keep inline KB docs & message bounds enforced:** `firestore.rules` already caps `text <= 60,000`, `knowledgeDocs.content <= 50,000`, `attachmentNames <= 10`, `files <= 20`, preventing single-document bloat toward Firestore's 1 MiB document ceiling and 1 GiB storage cap.
- **Zero-Trust Security:** `firestore.rules` enforces `isOwner(userId)`, `isValidId()`, `hasAll`/`hasOnly` field allowlists, `createdAt` immutability, and server timestamps (`<= request.time`) at **zero additional cost**.

---

### Task 2: Firebase Cloud Storage Billing Requirements

- **Hard Billing Blocker:** **Cloud Storage for Firebase is NOT available on the Spark plan** for projects provisioned under current Google Cloud Storage / Firebase billing rules (`402` / `403` errors unless upgraded to the pay-as-you-go **Blaze plan** with an active credit card / Cloud Billing account).
- **Audit Conclusion:** Even though Cloud Storage on Blaze advertises small baseline allowances in certain legacy/regional tiers, **activating Blaze violates the strict zero-billing & no-credit-card constraint** and opens the project to uncapped egress/storage charges if an abuse spike or runaway retry loop occurs.
- **Action:** **Do NOT provision or depend on Firebase Storage (`gs://`).** Keep the `gs://` scheme in `NEXUS_ECOSYSTEM_CONTRACT.md` (`Section 3.1`) documented strictly as *optional/inactive under Zero-Billing mode*, and keep `storageRef` defaulting to `local://...` or Tier 1/Tier 2 alternatives.

---

### Task 3: Alternative Media-Storage Architectures Within Genuinely Free Plans

Evaluating object/file storage providers against **strict no-credit-card + zero unexpected billing**:

| Candidate | Card Required? | Storage / Bandwidth Cap | Verdict for Zero-Billing NEXUS AI |
| :--- | :--- | :--- | :--- |
| **User-Owned Google Drive (`drive.appdata`)** | **No** (OAuth only) | **15 GB/user** (user's own Drive quota); Drive API requests free within per-user/project rate limits | **RECOMMENDED Cloud Media Option.** Developer storage/egress liability = **$0** at any user count; hidden app-isolated folder; preserves privacy inside user's own Google account. |
| **Backblaze B2 (Free Tier, Private Bucket)** | **No** (for standard B2 signup; public access/overages if enabled) | **10 GB always free**; free egress up to **3x monthly avg storage**; free Class A/B/C ops | **Viable Developer-Hosted Option (with Cap Guardrails)** for small deployments, *only* if private bucket + strict hard storage cap (`<= 9.5 GB`) and egress guard (`<= 25 GB/mo`) are enforced in Express. Note: Partnered CDN zero-egress (Cloudflare) generally requires adding Cloudflare, and exceeding 10 GB or 3x egress triggers billing if a card is added. |
| **Supabase Free (Storage + Postgres)** | **No** | **1 GB Storage** + **500 MB DB**; **5 GB cached + 5 GB uncached egress/mo**; 2 projects max | **Viable with Caveat:** Pauses automatically after **7 consecutive days** of inactivity (requires manual dashboard unpause; data kept up to 1 year). Suitable for personal/low-user deployments, poor for unattended multi-user production. |
| **Client-Local + Portable Bundles / P2P** | **No** | Device storage only; **0 server bandwidth** | **RECOMMENDED Default Tier.** Zero third-party dependency, immune to provider policy shifts. |
| **Cloudflare R2** | **YES (Credit Card or PayPal mandatory upfront)** | 10 GB-mo, 0 egress, 1M Class A / 10M Class B | **DISQUALIFIED** under strict no-card rule (usage-based billing active if free cap is exceeded). |
| **Firebase Cloud Storage** | **YES (Blaze plan mandatory)** | Fails on Spark (`402`/`403`) | **DISQUALIFIED** under strict no-card rule. |

---

### Task 4: Evaluating Decoupled Media Sync vs. Metadata Sync

**Recommendation: Strongly YES — Media binary sync MUST be optional and decoupled from metadata sync.**

1. **Cost & Quota Isolation:** Chat history, system prompts, RAG notes, memories, project specs, and `nexus.media.v1` descriptors represent `<1%` of byte volume compared to PNG/WAV/MP4 studio files. Coupling them causes a single 20 MiB video/audio clip to block metadata sync or exhaust free egress quotas.
2. **Contract Compatibility (`schemaVersion: "1.0"`):**
   - `nexus.conversation.v1` attachments and `nexus.media.v1` records already separate descriptive metadata (`mediaId`, `mimeType`, `sizeBytes`, `checksumSha256`, `storageRef`, `syncStatus`) from `localPath` (`"MUST NOT be dereferenced by another device"`).
   - When metadata syncs without blob upload, clients set `storageRef = "local://{deviceIdOrRelPath}"` (or omit blob upload) and display `"Metadata synced • Media stored on origin device"`—preserving full conversation context, prompts, and transcripts everywhere without paying for blob hosting.
3. **Resilience:** If a free cloud media provider pauses (e.g., Supabase 7-day sleep) or hits monthly egress limits, conversations, projects, memories, and offline queues continue syncing uninterrupted via Firestore / Metadata Sync API.

---

### Task 5: Client-to-Client (P2P / Direct) Media Transfer Alternatives

For transferring large studio assets (WAV audio, PNG renders, MP4 clips up to 20–50 MiB) between **NEXUS Android** and **NEXUS Web + Windows (Tauri)** at **$0 server bandwidth**:

1. **Option A — Authenticated Local Network (LAN) Direct Transfer (Tauri Windows <-> Android):**
   - **Mechanism:** Tauri desktop (or Android foreground service) exposes an ephemeral TLS/HTTPS or pairing-pinned local transfer endpoint advertised via **QR code** (containing LAN IP:port, ephemeral 256-bit session key, `mediaId`, and expected `checksumSha256`).
   - **Security Compatibility:** Android's `NexusSyncEngine` strictly blocks RFC1918/private IPs on the *configured cloud Sync URL* to prevent SSRF. **Keep that SSRF ban intact**; implement LAN P2P exclusively via a separate, explicit user-triggered `"LAN Direct Share"` flow authenticated by one-time QR pairing secret + SHA-256 verification (not reusing `NexusSyncClient`).
   - **Pros:** Gigabit-speed local Wi-Fi, zero internet/cloud egress, zero NAT issues on same subnet, works completely offline.
   - **Cons:** Fails across separate networks (cellular vs home Wi-Fi) or strict client-isolation APs.
2. **Option B — WebRTC DataChannel (PWA <-> Tauri <-> Android):**
   - **Mechanism:** Direct encrypted DTLS/SCTP peer-to-peer stream. Uses free public STUN (e.g., `stun:stun.l.google.com:19302`) for NAT discovery, plus a tiny ephemeral SDP offer/answer exchange via **Firestore signaling doc** (`/users/{userId}/p2pSignals/{sessionId}` — ~2 KB per transfer) or QR copy-paste.
   - **Pros:** Works in standard browsers (PWA) without opening OS firewall ports; end-to-end DTLS encrypted.
   - **Cons:** Symmetric NAT / corporate firewalls fail without a **TURN relay server** (paid/bandwidth-heavy); adds WebRTC dependency (`webrtc` / `libwebrtc`) on Android (~10–15 MB APK impact).
3. **Option C — Native OS Proximity / Share Channels (Zero Infra):**
   - Android **Quick Share** / Share Sheet (`FileProvider`) + Windows Quick Share / Bluetooth / USB MTP + manual import in NEXUS Web/Tauri. Zero code maintenance for NAT/STUN, 100% immune to firewall blocks.
- **Recommendation:** Use **Option C (OS Share + Portable Bundle) immediately**, add **Option A (QR-Authenticated LAN Transfer)** between Tauri + Android as the best zero-server direct UX, and defer **WebRTC DataChannel** unless cross-network P2P without a TURN server is proven necessary (since failed symmetric-NAT connections require TURN billing).

---

### Task 6: Local Media Storage with Portable Export/Import

- **Current Baseline:** `nexus.bundle.v1` already exports conversations, memories, projects, and `nexus.media.v1` metadata in JSON (`<= 2 MB` cap on Android JSON import).
- **Recommended Enhancement (`nexus.archive.v1` / `.nexuspkg` ZIP Container — Backward-Compatible Additive Spec):**
  - Keep JSON-only `nexus.bundle.v1` (`<= 2 MB`) untouched for lightweight metadata sharing.
  - Add an optional ZIP container (`application/zip`, `.nexuspkg`) containing:
    - `manifest.json` (`nexus.bundle.v1` payload, `schemaVersion: "1.0"`, plus optional `"archiveVersion": "1.0"`)
    - `media/{mediaId}/{safeFilename}` raw binary files verified on import against `nexus.media.v1.checksumSha256` and `BLOCKED_MIMES` allowlist (`NexusSyncEngine.isSupportedMimeType`).
  - **Size & DoS Guardrails:** Stream-unzip with strict zip-bomb limits (`MAX_MEDIA_SYNC_BYTES = 50 MiB` per entry, max 200 MiB total archive, path-traversal `../` sanitization, magic-bytes check).
  - **Outcome:** Full cross-platform portability across Android (`SAF` `CreateDocument`/`OpenDocument`), Tauri Windows (native file dialog), and PWA (File System Access API / `<input type="file">`) with **zero cloud storage cost and zero vendor lock-in**.

---

### Task 7: Render Free Tier Limitations (Express Sync Backend)

Verifying the Express backend target on **Render Free**:

| Limitation | Verified Render Free Behavior | Impact on Express Sync Backend |
| :--- | :--- | :--- |
| **Compute Quota** | **750 free instance hours/month** (shared across all free web services in workspace; ~1 month = 720–744 hrs). | Supports **1 single Express service** continuously per workspace; running 2+ services exhausts 750h early and suspends all free services until month reset. |
| **15-Minute Spin Down** | Spins down after **15 min** with no inbound HTTP/WebSocket traffic; **~45–60s cold start** on wake. | Interactive UI buttons or Android `WorkManager` sync must use generous connect/read timeouts (or retry with backoff) and treat `/api/v1/health` as a wakeup probe—not an instant availability guarantee. |
| **No Persistent Disk** | **Zero free persistent disks.** Local container filesystem is **ephemeral** (wiped on every spin-down, restart, or redeploy). | **CRITICAL:** Writing `sync.db`, `tombstones.json`, `idempotency.json`, or uploaded `/media` blobs to Express local disk causes **silent data loss every 15+ minutes**. |
| **Render Free Postgres** | 1 GB storage, 100 max connections, **strictly expires 30 days after creation** (+14-day grace period before **permanent deletion**). | **UNSUITABLE** for persistent production metadata, tombstones, or user records. |
| **Outbound Bandwidth** | Baseline workspace allowance (typically **100 GB/month** on Hobby/Free); exceeding suspends service until next month (no surprise charge if no card is attached). | Must NOT proxy 20–50 MiB media blobs through Express unless rate-limited; metadata JSON traffic uses minimal bandwidth (~KBs per sync). |
| **Credit Card Policy** | **No card required** to deploy Free Hobby services (a $1 hold applies only if you later add a card). | Complies with zero-billing rule **only if** local disk and 30-day Postgres are completely avoided. |

---

### Task 8: Persistent-Storage Requirements & Durable Mapping

Evaluating every persistent state domain in NEXUS AI:

| State Domain | Retention / Durability Need | Recommended Free-Only Backing Store |
| :--- | :--- | :--- |
| **User Profiles / Auth State** | Permanent while account exists | **Firebase Authentication (Spark)** — Google Sign-In UID (`50,000 MAU` free). |
| **Conversations, Messages, Memories, KB Docs, Rules, Benchmarks, Projects, Media Descriptors** | Permanent, multi-device, strict owner isolation | **Client Local (`100 MB` Firestore Cache / IndexedDB / Tauri AppData)** + **Cloud Firestore (Spark, 1 GiB)** as primary durable cloud store. |
| **Sync Tombstones (`deletedAt != null`)** | **Minimum 30 days** (`NEXUS_ECOSYSTEM_CONTRACT.md` §5.1) to prevent offline zombie resurrection | **Firestore** (`deletedAtIso` / tombstone subcollection) or **Turso Free (`5 GB`) / Neon Free (`1 GB`)** if Express uses a separate relational store. Never Render ephemeral disk or Render 30-day Postgres! |
| **Idempotency Keys (`Idempotency-Key` + `opId` + body SHA-256)** | **Minimum 24 hours** (`NEXUS_ECOSYSTEM_CONTRACT.md` §4.2) | **Firestore TTL collection** (`/syncIdempotency/{uid}_{key}`, Firestore TTL cleanup is included on Spark) or **Turso/Neon** table with `expires_at` index. |
| **Offline Mutation Outbox** | Local device durability across app kills/reboots | **Android:** `filesDir/nexus_offline_queue_<uidHash>.json` (max 200 ops) + `WorkManager`. **Web/Tauri:** IndexedDB / local JSON queue. |
| **Conflict Queue** | Until user resolves (`Keep Local`, `Use Remote`, `Fork Copy`) | **Device-local persistent storage** (no server storage bloat). |
| **Media Binaries (PNG/WAV/MP4/PDF)** | Durable on creator device; optional cross-device | **Local device vault** (default) + **`.nexuspkg` export/import** + optional **Google Drive `drive.appdata`** (user's 15 GB quota). |

*Note on Optional Relational DBs for Express (if Codex prefers SQL over Firebase Admin -> Firestore):*
- **Turso Free (LibSQL):** **No credit card**, **5 GB** total storage, **500M row reads/mo**, **10M row writes/mo**, no 30-day expiry, no 7-day pause. Ideal if Express needs SQLite-compatible persistence for sync logs/tombstones.
- **Neon Free (Serverless Postgres):** **No credit card**, **1 GB/project** (20 GB account cap), **100 CU-hours/mo**, **5 GB egress/mo**, scales compute to zero after 5 min idle (data preserved persistently, blocked gracefully if CU hours exhausted).

---

### Task 9: Authentication Costs, Quotas & App Check

- **Firebase Authentication (Spark Plan):**
  - **Free Quota:** **50,000 Monthly Active Users (MAUs)** across Google Sign-In, Email/Password, and social providers — **no credit card required**.
  - **Hard Trap — Phone/SMS Auth:** SMS OTP & SMS MFA are **never free** and immediately require the **Blaze plan** (billed per SMS). **NEXUS AI must keep Phone Auth disabled.**
  - **Contract Rule:** Anonymous auth (`signInAnonymously`) remains strictly disabled per zero-trust requirements.
- **Firebase Admin SDK Token Verification (Express Backend):**
  - **Cost:** **$0.** Standard `verifyIdToken(token)` verifies RS256 signatures against Google's public JWKS cached in memory (no per-call Firebase billing).
  - **Revocation Guardrail:** Calling `verifyIdToken(token, true)` checks token revocation against Firebase Auth servers; cache short-term revocation checks or reserve `checkRevoked=true` for sensitive delete/account actions to avoid extra latency/rate spikes.
- **Firebase App Check (Anti-Abuse for `Firebase.ai` & Firestore):**
  - **Android (Play Integrity):** Free tier covers standard Play Integrity verification (`10,000` daily requests standard tier without billing; sufficient for early/moderate usage).
  - **Web / PWA (`reCAPTCHA v3` vs `reCAPTCHA Enterprise`):** **CRITICAL QUOTA WATCH!** Google Cloud **reCAPTCHA Enterprise** only grants **10,000 assessments/month free** org-wide, and App Check's default **1-hour token TTL** triggers refreshes every ~30 minutes of active use!
  - **Optimization:** Use **reCAPTCHA v3** where supported or increase App Check **Token TTL from 1 hour to 24 hours–7 days** in Firebase Console so active Web/Android sessions consume 10x–20x fewer attestation calls.

---

### Task 10: Gemini API & Firebase AI Logic Free-Tier Limitations

- **Billing Status:** Firebase AI Logic using the **Gemini Developer API (Free Tier)** works on the **Spark Plan without a credit card**, powered by Firebase App Check (zero `GEMINI_API_KEY` shipped in APK or client bundle).
- **Verified Free-Tier Constraints:**
  - **Strict Rate Limits (RPM / TPM / RPD):** Free tier imposes tight per-project limits (low single-digit to ~15 RPM and daily RPD caps resetting midnight PT; exceeding any dimension returns `HTTP 429 Resource Exhausted`).
  - **Model Restrictions (`NEXUS_ECOSYSTEM_CONTRACT.md` §7.1):**
    - **Available Free:** `gemini-4-hydrogen`, `gemini-3.8-flash`, `gemini-3.5-flash-lite` (auto-failover target).
    - **Blaze / Paid Required (Blocked by Android `freeTierOnly = true`):** `gemini-4-argon`, `gemini-nano-banana-2.1`, `gemini-3.1-flash-lite-image`, `gemini-3-pro-image`.
  - **CRITICAL PRIVACY IMPLICATION (Free Tier vs. Paid Tier):**
    - On the unpaid **Gemini Developer API Free Tier**, Google's terms state that **prompts, system instructions, uploaded attachments (images/PDFs/audio/video), and model outputs may be logged, reviewed by human reviewers (stripped of account/project identifiers), and used to improve Google products and ML models** (outside EEA/UK/CH statutory exemptions).
    - **Required Mitigation in NEXUS AI:**
      1. Keep **Rule-Based Mode** and **On-Device Processing** (`SpeechRecognizer`, `TextToSpeech`, local WAV DSP, local RAG keyword/TF-IDF search) as genuine privacy-preserving offline alternatives.
      2. Display a clear **Privacy Notice** before enabling Cloud Gemini on Free Tier warning users **not to upload sensitive PII, secrets, medical/financial records, or confidential files**.
      3. Enforce client/server exponential backoff on `429`, automatic failover to `gemini-3.5-flash-lite`, and prompt caching/token budgeting (`maxTokens`, context-window trimming) to preserve RPD/TPM headroom.

---

## Comprehensive Service Audit Matrix (All 8 Required Attributes)

| Service | Free Quota | Storage Limits | Bandwidth Limits | Sleep / Expiry Restrictions | Auth Requirements | Billing / Card Requirement | Data Persistence | Privacy Implications |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| **Cloud Firestore (Spark)** | 50k reads/day, 20k writes/day, 20k deletes/day (reset PT) | **1 GiB** stored data (1 DB/project) | **10 GiB/mo** network egress | **None** (always warm; hard-caps on quota exceeded) | Firebase Auth UID + `firestore.rules` + App Check | **No card** (Spark) | **Durable** + 100 MB Android / IndexedDB offline cache | Encrypted in transit/at rest by Google; zero-trust `/users/{uid}/` isolation |
| **Firebase Cloud Storage** | **0 on Spark** (fails `402`/`403`) | Paid Blaze required | Paid Blaze required | N/A | Firebase Auth + Storage Rules | **CARD REQUIRED (Blaze mandatory)** | Durable (if Blaze) | **DISQUALIFIED** for Zero-Billing mode |
| **Firebase Auth (Spark)** | **50,000 MAU/mo** (Google, Email) | Auth metadata only | Negligible | **None** | Google Sign-In (`CredentialManager` / OAuth) | **No card** (Phone/SMS auth **excluded** — Blaze only) | **Durable** | Standard Google OAuth profile metadata; no anonymous auth |
| **Firebase App Check** | Play Integrity (~10k req/day); reCAPTCHA Enterprise (**10k/mo org-wide**) | N/A | Negligible | **None** (increase TTL to 24h–7d to save quota) | Device/Browser attestation | **No card** within free limits | Stateless tokens | Device/browser integrity signals sent to Google/Play |
| **Gemini API / Firebase AI Logic (Free)** | Strict per-project RPM/TPM/RPD (reset midnight PT); Flash/Hydrogen only | Temporary context/file handling | Tied to token/inline limits (`20 MiB` Android) | **None** (`429` throttle on burst) | Firebase App Check (no client key needed) | **No card** for free Flash/Hydrogen (`Argon` & `Nano Banana` require Blaze) | Transient inference only | **HIGH CAUTION:** Free-tier prompts/files may be reviewed & used by Google to improve models (warn users against PII) |
| **Render Free (Web Service)** | **750 instance hrs/mo** (workspace-wide) | **0 persistent disk** (ephemeral container FS) | **~100 GB/mo** workspace outbound | **Spins down after 15 min idle** (~60s cold start) | Custom Firebase Admin `verifyIdToken` | **No card** (suspends on limit hit) | **NONE (Wiped on sleep/deploy)** | Processes bearer JWTs & payloads in RAM; stateless HTTPS only |
| **Render Free PostgreSQL** | 100 connections | **1 GB** | Included in workspace | **DELETED after 30 days** (+14d grace) | DB credentials | **No card** | **TEMPORARY (30-day wipe)** | **UNSUITABLE** for production persistence |
| **Firebase Hosting (Spark)** | Unlimited deploys | **10 GB** hosted static files | **360 MB/day** (~10 GB/mo split daily) | **None** (hard cutoff for rest of day if >360 MB) | Public HTTPS CDN | **No card** | Durable static assets | Standard CDN access logs |
| **Google Drive (`drive.appdata`)** | Standard Drive API project QPM/QPD limits | **15 GB/user** (user's own Drive quota) | User's own Drive quota | **None** (deleted only if user uninstalls app from Drive) | Google OAuth `drive.appdata` + Brand Verification | **No card ($0 dev cost)** | **Durable in user's Drive** | **Best Privacy:** App-hidden folder inside user's personal Google Drive; dev never holds files |
| **Supabase Free** | 50k MAU, 500k edge calls, 2 active projects | **1 GB File Storage** + **500 MB DB** | **5 GB cached + 5 GB uncached egress/mo** | **Pauses after 7 days inactivity** (manual unpause; 1 yr retention) | Supabase Auth or signed URLs | **No card** | Durable while unpaused (no auto-backups) | Third-party multi-tenant host; requires RLS/signed URLs |
| **Backblaze B2 (Free Tier)** | Standard Class A/B/C API ops free | **10 GB always free** | Free egress up to **3x monthly avg storage** | **None** | App Keys + Express signed proxy | **No card** for standard B2 free testing (public/overages require care) | **Durable** | Stored on developer B2 account; requires server-side UID prefixing & encryption if sensitive |
| **Cloudflare R2** | 1M Class A, 10M Class B ops/mo | 10 GB-mo | Zero egress | **None** | S3 API keys | **CARD / PAYPAL REQUIRED upfront** | Durable | **DISQUALIFIED** under strict no-card rule |
| **Turso Free (LibSQL)** | 500M reads/mo, 10M writes/mo, 100 DBs | **5 GB** total | Included in plan limits | **None** (auto-sleeps idle DBs cleanly without deleting) | Auth JWT / DB token | **No card** | **Durable** | Developer-managed SQLite cloud; requires `userId` query scoping |
| **Neon Free (Postgres)** | 100 CU-hrs/mo, 100 projects | **1 GB/project** (20 GB total) | **5 GB/mo** egress | Scales compute to 0 after **5 min idle**; blocks if CU-hrs exhausted | TLS Postgres role | **No card** | **Durable** (never auto-deletes) | Developer-managed Postgres; requires `userId` isolation |

---

## Target Architecture Diagram & Implementation Plan (Zero-Billing Compliant)

```text
+-------------------------------------------------------------------------+
|                        NEXUS AI CLIENT ECOSYSTEM                        |
|  [Android Kotlin/Compose]   [React + TS PWA]   [Tauri Windows Desktop]  |
|   - 100 MB Firestore Cache   - IndexedDB Cache  - AppData Local Vault   |
|   - Offline Queue (JSON)     - OPFS Media Vault - Local File System     |
|   - Local Audio/DSP/RAG      - Export/Import    - QR LAN Share Host     |
+--------+----------------------------+------------------------+----------+
         |                            |                        |
         | 1. Identity & Metadata     | 2. Free Cloud AI       | 3. Optional Media
         v                            v                        v
+-------------------+       +-------------------+    +--------------------+
| Firebase Spark    |       | Firebase AI Logic |    | Tier 0: Local Only |
| ($0 / No Card)    |       | (Gemini Free Tier)|    | Tier 1: .nexuspkg  |
| - Auth (50k MAU)  |       | - App Check       |    |         + LAN QR   |
| - Firestore (1GiB)|       | - Hydrogen/Flash  |    | Tier 2: GDrive     |
| - Zero-Trust Rules|       | - FreeOnly Guard  |    |   drive.appdata    |
+--------+----------+       +-------------------+    |   (User's 15 GB)   |
         ^                                           +--------------------+
         | (Stateless Read/Write via Firebase Admin OR Turso Free 5 GB)
+--------+----------------------------------------------------------------+
| OPTIONAL: Express Sync API on Render Free (750 hrs/mo, 0 Disk, No Card) |
| - /api/v1/health (wakeup probe)     - /api/v1/providers (free catalog)  |
| - /api/v1/sync/pull & /push (backed by Firestore or Turso, NOT disk)    |
| - Media endpoints disabled/501 unless external zero-card store attached |
+-------------------------------------------------------------------------+
```

### Concrete Non-Breaking Action Items for Next Engineering Stages

1. **Preserve Express + `NEXUS_ECOSYSTEM_CONTRACT.md` Compatibility (Stateless Render Mode):**
   - Audit Codex's Express backend so `/api/v1/sync/pull`, `/api/v1/sync/push`, tombstones (`>= 30d`), and idempotency keys (`>= 24h`) persist **exclusively to Firebase Admin -> Firestore** (preferred, shares one source of truth with Android!) or **Turso Free (`5 GB`)** — **zero writes to Render container disk or Render Free Postgres**.
   - Return clear `503`/`501` JSON (`"MEDIA_STORAGE_DISABLED_FREE_TIER"`) from Express media blob endpoints when running in metadata-only zero-billing mode so Android/Web/Tauri gracefully keep `storageRef = "local://..."` and never mark metadata sync as failed.
2. **Decouple Media vs. Metadata Sync in Clients (Contract `v1.0` Compatible):**
   - Ensure `NexusSyncEngine` (Android) and Web/Tauri sync workers treat media binary upload failures or `"local://"` descriptors as **non-blocking** for `conversation`, `memory`, `project`, and `media` metadata sync.
3. **Add `.nexuspkg` Portable Media Bundle + QR LAN Share (Optional Stage 7 Feature):**
   - Extend `nexus.bundle.v1` with optional ZIP packaging (enforcing `<= 50 MiB` entry caps, SHA-256 verification, and `BLOCKED_MIMES` rejection) and an explicit user-initiated QR-authenticated LAN share flow between Tauri Windows and Android, keeping SSRF blocks on `validateSyncEndpoint()` 100% intact.
4. **Tune App Check & Gemini Privacy Disclosures:**
   - Set Firebase App Check token TTL to **24h–7d** to stay safely inside reCAPTCHA Enterprise's 10k/month free ceiling (or use reCAPTCHA v3 on Web).
   - Keep `freeTierOnly = true` enforced by default on Android, Web, and Tauri, and surface the free-tier Gemini data-review notice clearly in AI settings.
