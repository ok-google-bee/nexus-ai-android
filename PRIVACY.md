# NEXUS AI Android — Privacy & Data Handling Policy

**Effective Version:** 1.1.0 (Build 2)  
**Platform:** Native Android (Kotlin / Jetpack Compose)

## 1. Account & Data Isolation
- **Authentication:** NEXUS AI uses Google Sign-In via Android Jetpack Credential Manager and Firebase Authentication.
- **Zero-Trust Cloud Isolation:** All user sessions, messages, approved memories, knowledge documents, projects, benchmark runs, and media metadata stored in Cloud Firestore are strictly scoped to `/users/{uid}/...` and protected by Firebase security rules enforcing `request.auth.uid == userId`.
- **Per-Account Local Queue Isolation:** Pending cross-platform sync operations on the device are separated per Firebase user ID so switching accounts never exposes or uploads another user's queued changes.

## 2. On-Device vs. Cloud Processing
- **On-Device Features (Zero Network Upload):**
  - Rule-Based Chatbot evaluation, Tokenization & Context Budget accounting, Safe Calculator & Isolated Script Sandbox, Local Knowledge Base search (TF-IDF / BM25), Local Offline Vault Search, WAV audio recording & PCM DSP editing, Bitmap filters/crop/resize, and Video keyframe extraction all run locally on your Android device.
- **Cloud AI Features:**
  - When online and using LLM, RAG, Agent, Vision, Video/Audio Analysis, or Nano Banana Image Studio (when Free-Only Safeguard is disabled), selected prompts and attachments are transmitted via **Firebase AI Logic + Firebase App Check** without embedding client API keys.
- **Public Research Connectors:**
  - RAG Web Research queries only `https://en.wikipedia.org` and `https://export.arxiv.org` over HTTPS.
- **Optional Cross-Platform Sync Server:**
  - Disabled by default (standalone mode). When you explicitly configure an HTTPS sync URL, only your authenticated user records and chosen media files are synchronized with SHA-256 verification and Firebase ID token authorization.

## 3. Permissions & Least Privilege
- **Internet & Network State:** Required for cloud AI, authentication, sync, and automatic connectivity recovery.
- **Camera & Microphone (Runtime Optional):** Requested only when you tap Camera capture, WAV Recorder, or Voice Studio.
- **Notifications (Runtime Optional on Android 13+):** Requested only if you enable background sync/task completion alerts.
- **Media Selection:** Uses Android's zero-permission Photo Picker and Document Picker (`OPEN_DOCUMENT`); broad storage permissions are never requested.

## 4. Backups, Logs & Deletion Controls
- Device backups (`allowBackup="false"` and exclusion rules) exclude local offline queues, private media, preferences, and crash diagnostics.
- Crash diagnostics are stored locally in sanitized form (stripped of tokens, emails, and file paths) and can be inspected or cleared anytime in **Hub → Settings → Diagnostics**.
- You may delete individual chats, memories, knowledge documents, projects, or sign out at any time inside the app.
