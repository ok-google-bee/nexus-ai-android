# NEXUS AI Ecosystem Contract (v1.0)

**Document Version:** `1.0.1`  
**Canonical Schema Version:** `1.0`  
**Status:** Pre-Finalization Cross-Platform Integration Specification  

**Scope & Parallel Architecture**  
This contract defines the canonical data schemas, identity & token validation model, portable media storage APIs, paginated/idempotent HTTPS synchronization protocol, conflict resolution formats, schema migration rules, verified provider/model capability registry, and security boundaries shared between:
- **Application A — NEXUS AI Web + Windows** (React, TypeScript, Node.js, PWA, Tauri — developed independently by Codex)
- **Application B — NEXUS AI Android** (Kotlin, Jetpack Compose, Firebase, Android APIs — developed independently by Gemini)

Both applications operate **standalone and offline-first** without requiring the other application or a shared backend server to function. Cross-platform synchronization is strictly **optional**, **explicitly user-configured**, **idempotent**, and **non-destructive**.

---

## 1. Shared Authentication, Headers & Firebase UID Verification

### 1.1 Identity Model

| Requirement | Specification |
| :--- | :--- |
| **Primary User Identifier (`userId` / `ownerId`)** | Firebase Authentication `uid` (`^[a-zA-Z0-9_\-]{1,128}$`) |
| **Supported Sign-In Flows** | Google Sign-In via Jetpack `CredentialManager` (Android) / Firebase Google Auth Provider (Web & Tauri) |
| **Cross-Platform Auth Credential** | Short-lived Firebase ID Token (RS256 JWT) obtained from `FirebaseAuth.currentUser.getIdToken(...)` |
| **Multi-Tenant Isolation** | Every Firestore document and Sync API record is strictly scoped to `userId == verifiedToken.uid` (or `ownerId == verifiedToken.uid`). Cross-tenant access MUST return `403 Forbidden`. |
| **Anonymous / Unauthenticated Access** | Strictly **prohibited** on both Firestore and the Sync API. Anonymous auth (`signInAnonymously`) is disabled. |
| **Offline Local Identity** | When offline, clients read/write only local cached records (Android 100 MB `PersistentCacheSettings` + `nexus_offline_queue.json`) bound to the last authenticated `uid`. |

### 1.2 Request Authentication Headers

All authenticated Sync and Media API endpoints (`/api/v1/sync/*`, `/api/v1/media/*`) MUST include:

| Header | Required | Format / Example | Purpose |
| :--- | :--- | :--- | :--- |
| `Authorization` | **Yes** | `Bearer <firebase_id_token>` | Firebase Auth JWT verified server-side |
| `Content-Type` | **Yes** (JSON bodies) | `application/json; charset=utf-8` | Payload encoding |
| `Accept` | Recommended | `application/json` | Response negotiation |
| `Idempotency-Key` | **Yes** (on `/sync/push` & `/media/upload-init`) | UUIDv4 (`550e8400-e29b-41d4-a716-446655440000`) | Prevents duplicate execution on mobile/desktop retries |
| `X-Nexus-Client-Platform` | Recommended | `android` \| `web` \| `windows` | Diagnostic & conflict origin attribution |
| `X-Nexus-Schema-Version` | Recommended | `1.0` | Explicit wire schema negotiation |
| `X-Request-Id` | Optional | UUIDv4 | End-to-end trace correlation |

*(Note: `GET /api/v1/health` MAY be called unauthenticated for readiness probes; `GET /api/v1/providers` MAY be public or authenticated.)*

### 1.3 Server-Side Token & UID Verification Rules

The Sync/Media backend MUST validate every authenticated request using the Firebase Admin SDK (or Google public JWKS for the shared Firebase Project ID) before touching storage:

1. **JWT Signature, Issuer, Audience & Expiry**:
   - Verify `aud` matches the shared Firebase Project ID (`gen-lang-client-0076458171`).
   - Verify `iss` equals `https://securetoken.google.com/gen-lang-client-0076458171`.
   - Reject expired tokens (`exp < now` beyond max 30s clock skew) or revoked tokens (`verifyIdToken(token, true)` on sensitive/delete/media operations) with `401 Unauthorized`.
2. **UID Binding & Anti-Spoofing**:
   - Extract `tokenUid = decodedToken.uid`.
   - Validate `tokenUid` against `^[a-zA-Z0-9_\-]{1,128}$`.
   - For every operation in `POST /api/v1/sync/push` and every record payload (`userId` or `ownerId`), assert `record.userId == tokenUid` (and `op.userId == tokenUid`). If mismatched, reject with `403 UID_MISMATCH`.
   - Never trust a `userId` query parameter or header override; derive tenant scope exclusively from `tokenUid`.
3. **Transport & SSRF Guardrails**:
   - All Sync and Media URLs MUST use `https://`.
   - Android rejects cleartext `http://`, `localhost`, `.local`, `.internal`, RFC1918 (`10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16`), loopback (`127.0.0.0/8`, `::1`), and link-local/metadata IPs (`169.254.0.0/16`, `fe80::/10`), and disables HTTP redirects (`followRedirects(false)`).

### 1.4 Auth Error Responses

```json
{
  "error": {
    "code": "AUTH_TOKEN_EXPIRED",
    "message": "Firebase ID token has expired. Refresh with getIdToken(true) and retry.",
    "retryable": true,
    "details": { "httpStatus": 401 }
  }
}
```
Standard auth error codes: `AUTH_MISSING_BEARER` (401), `AUTH_TOKEN_INVALID` (401), `AUTH_TOKEN_EXPIRED` (401), `AUTH_TOKEN_REVOKED` (401), `UID_MISMATCH` (403).

---

## 2. Canonical Versioned JSON Schemas (`schemaVersion: "1.0"`)

All timestamps in portable JSON interchange use **ISO-8601 UTC** strings (`YYYY-MM-DDTHH:mm:ssZ`). Inside Android Firestore storage, server timestamps use `FieldValue.serverTimestamp()`. Both `userId` and `ownerId` represent the same Firebase `uid`; clients SHOULD preserve whichever key the entity specifies (`userId` for conversations/memories, `ownerId` for projects/media) and accept either during import.

### A. Conversation Record (`nexus.conversation.v1`)

#### A.1 Complete JSON Schema (Draft 2020-12)

```json
{
  "$schema": "https://json-schema.org/draft/2020-12/schema",
  "$id": "https://nexus-ai.ecosystem/schemas/v1.0/conversation.schema.json",
  "title": "NEXUS Conversation Record (nexus.conversation.v1)",
  "type": "object",
  "additionalProperties": true,
  "required": [
    "schemaVersion",
    "recordType",
    "conversationId",
    "title",
    "mode",
    "modelId",
    "systemPrompt",
    "temperature",
    "maxTokens",
    "memoryEnabled",
    "messages"
  ],
  "properties": {
    "schemaVersion": {
      "type": "string",
      "pattern": "^1\\.[0-9]+$",
      "description": "Schema version; 1.x is backward-compatible."
    },
    "ecosystem": {
      "type": "string",
      "const": "NEXUS_AI"
    },
    "platformOrigin": {
      "type": "string",
      "enum": ["android", "web", "windows"]
    },
    "recordType": {
      "type": "string",
      "const": "conversation"
    },
    "conversationId": {
      "type": "string",
      "minLength": 1,
      "maxLength": 128,
      "pattern": "^[a-zA-Z0-9_\\-]+$"
    },
    "userId": {
      "type": "string",
      "minLength": 1,
      "maxLength": 128,
      "pattern": "^[a-zA-Z0-9_\\-]+$",
      "description": "Required on server sync; optional in offline single-session file exports."
    },
    "title": {
      "type": "string",
      "minLength": 1,
      "maxLength": 120
    },
    "mode": {
      "type": "string",
      "enum": ["rule", "llm", "rag", "agent"]
    },
    "modelId": {
      "type": "string",
      "minLength": 1,
      "maxLength": 80
    },
    "personaId": {
      "type": "string",
      "enum": ["tutor", "coding", "research", "study", "document", "creative"]
    },
    "systemPrompt": {
      "type": "string",
      "maxLength": 4000
    },
    "summary": {
      "type": "string",
      "maxLength": 8000,
      "default": ""
    },
    "messageCount": {
      "type": "integer",
      "minimum": 0,
      "maximum": 10000
    },
    "totalTokens": {
      "type": "integer",
      "minimum": 0,
      "maximum": 10000000
    },
    "temperature": {
      "type": "number",
      "minimum": 0.0,
      "maximum": 2.0
    },
    "maxTokens": {
      "type": "integer",
      "minimum": 128,
      "maximum": 8192
    },
    "memoryEnabled": {
      "type": "boolean"
    },
    "syncVersion": {
      "type": "integer",
      "minimum": 1,
      "maximum": 1000000,
      "default": 1
    },
    "syncStatus": {
      "type": "string",
      "enum": ["local_only", "pending", "synced", "conflict"],
      "default": "local_only"
    },
    "createdAt": {
      "type": ["string", "null"],
      "format": "date-time"
    },
    "updatedAt": {
      "type": ["string", "null"],
      "format": "date-time"
    },
    "deletedAt": {
      "type": ["string", "null"],
      "format": "date-time"
    },
    "messages": {
      "type": "array",
      "maxItems": 10000,
      "items": {
        "$ref": "#/$defs/conversationMessage"
      }
    }
  },
  "$defs": {
    "conversationMessage": {
      "type": "object",
      "additionalProperties": true,
      "required": ["messageId", "role"],
      "anyOf": [
        { "required": ["content"] },
        { "required": ["text"] }
      ],
      "properties": {
        "messageId": {
          "type": "string",
          "minLength": 1,
          "maxLength": 128,
          "pattern": "^[a-zA-Z0-9_\\-]+$"
        },
        "conversationId": {
          "type": "string",
          "minLength": 1,
          "maxLength": 128
        },
        "userId": {
          "type": "string",
          "minLength": 1,
          "maxLength": 128
        },
        "role": {
          "type": "string",
          "enum": ["user", "assistant", "system"]
        },
        "content": {
          "type": "string",
          "maxLength": 60000,
          "description": "Canonical message body text."
        },
        "text": {
          "type": "string",
          "maxLength": 60000,
          "description": "Android compatibility alias for content; importers MUST read text if content is absent."
        },
        "timestamp": {
          "type": ["string", "null"],
          "format": "date-time"
        },
        "mode": {
          "type": "string",
          "enum": ["rule", "llm", "rag", "agent"]
        },
        "modelId": {
          "type": "string",
          "maxLength": 80
        },
        "meta": {
          "type": "string",
          "maxLength": 500
        },
        "sourceBadge": {
          "type": "string",
          "maxLength": 80
        },
        "promptTokens": {
          "type": "integer",
          "minimum": 0,
          "maximum": 1000000
        },
        "outputTokens": {
          "type": "integer",
          "minimum": 0,
          "maximum": 1000000
        },
        "latencyMs": {
          "type": "integer",
          "minimum": 0,
          "maximum": 600000
        },
        "injectedMemoryCount": {
          "type": "integer",
          "minimum": 0,
          "maximum": 100
        },
        "orderIndex": {
          "type": "integer",
          "minimum": 0,
          "maximum": 100000
        },
        "attachments": {
          "type": "array",
          "maxItems": 10,
          "description": "Array of attachment descriptor objects or filename strings.",
          "items": {
            "oneOf": [
              { "type": "string", "maxLength": 260 },
              {
                "type": "object",
                "additionalProperties": true,
                "required": ["name", "mimeType"],
                "properties": {
                  "mediaId": { "type": "string", "maxLength": 128 },
                  "name": { "type": "string", "maxLength": 260 },
                  "mimeType": { "type": "string", "maxLength": 120 },
                  "sizeBytes": { "type": "integer", "minimum": 0 },
                  "storageRef": { "type": "string", "maxLength": 500 },
                  "checksumSha256": { "type": "string", "pattern": "^[a-fA-F0-9]{64}$" }
                }
              }
            ]
          }
        },
        "citations": {
          "type": "array",
          "maxItems": 12,
          "items": {
            "type": "object",
            "additionalProperties": true,
            "properties": {
              "index": { "type": ["integer", "string"] },
              "title": { "type": "string" },
              "url": { "type": "string" },
              "reliability": { "type": "string" },
              "snippet": { "type": "string" }
            }
          }
        },
        "agentSteps": {
          "type": "array",
          "maxItems": 15,
          "items": {
            "type": "object",
            "additionalProperties": true,
            "properties": {
              "stepNumber": { "type": ["integer", "string"] },
              "title": { "type": "string" },
              "toolName": { "type": "string" },
              "toolInput": { "type": "string" },
              "status": { "type": "string" },
              "output": { "type": "string" }
            }
          }
        },
        "metadata": {
          "type": "object",
          "additionalProperties": true,
          "properties": {
            "mode": { "type": "string", "enum": ["rule", "llm", "rag", "agent"] },
            "sourceBadge": { "type": "string", "maxLength": 80 },
            "promptTokens": { "type": "integer", "minimum": 0 },
            "outputTokens": { "type": "integer", "minimum": 0 },
            "latencyMs": { "type": "integer", "minimum": 0 },
            "injectedMemoryCount": { "type": "integer", "minimum": 0 },
            "orderIndex": { "type": "integer", "minimum": 0 },
            "citations": { "type": "array", "maxItems": 12 },
            "agentSteps": { "type": "array", "maxItems": 15 }
          }
        }
      }
    }
  }
}
```

#### A.2 Canonical Example (`nexus.conversation.v1`)

```json
{
  "schemaVersion": "1.0",
  "ecosystem": "NEXUS_AI",
  "platformOrigin": "android",
  "recordType": "conversation",
  "conversationId": "sess_01JXYZ9A2B3C",
  "userId": "firebase_uid_abc",
  "title": "Transformer Architecture Study",
  "mode": "llm",
  "modelId": "gemini-4-hydrogen",
  "personaId": "tutor",
  "systemPrompt": "You are a friendly NEXUS AI tutor who explains concepts clearly and concisely.",
  "summary": "Discussed self-attention and tokenization.",
  "messageCount": 2,
  "totalTokens": 128,
  "temperature": 0.7,
  "maxTokens": 2048,
  "memoryEnabled": true,
  "syncVersion": 3,
  "syncStatus": "synced",
  "createdAt": "2026-12-12T10:00:00Z",
  "updatedAt": "2026-12-12T10:15:30Z",
  "deletedAt": null,
  "messages": [
    {
      "messageId": "msg_01JXYZ9A2B3D",
      "conversationId": "sess_01JXYZ9A2B3C",
      "userId": "firebase_uid_abc",
      "role": "user",
      "content": "Explain attention in 2 sentences.",
      "text": "Explain attention in 2 sentences.",
      "timestamp": "2026-12-12T10:01:00Z",
      "modelId": "gemini-4-hydrogen",
      "attachments": [
        {
          "mediaId": "med_01JXYZ9A2B3E",
          "name": "diagram.png",
          "mimeType": "image/png",
          "sizeBytes": 148200,
          "storageRef": "nexus://media/firebase_uid_abc/med_01JXYZ9A2B3E/diagram.png"
        }
      ],
      "metadata": {
        "mode": "llm",
        "sourceBadge": "USER",
        "promptTokens": 9,
        "outputTokens": 0,
        "latencyMs": 0,
        "injectedMemoryCount": 0,
        "orderIndex": 0,
        "citations": [],
        "agentSteps": []
      }
    }
  ]
}
```

### B. Persistent Memory Record (`nexus.memory.v1`)

```json
{
  "$schema": "https://json-schema.org/draft/2020-12/schema",
  "title": "NEXUS Persistent Memory Record (nexus.memory.v1)",
  "type": "object",
  "additionalProperties": true,
  "required": ["schemaVersion", "recordType", "memoryId", "content", "category", "approved"],
  "properties": {
    "schemaVersion": { "type": "string", "pattern": "^1\\.[0-9]+$" },
    "recordType": { "type": "string", "const": "memory" },
    "memoryId": { "type": "string", "minLength": 1, "maxLength": 128, "pattern": "^[a-zA-Z0-9_\\-]+$" },
    "userId": { "type": "string", "minLength": 1, "maxLength": 128 },
    "content": { "type": "string", "minLength": 1, "maxLength": 1000 },
    "category": { "type": "string", "enum": ["preference", "fact", "project", "instruction"] },
    "approved": { "type": "boolean" },
    "sourceSessionId": { "type": "string", "maxLength": 128 },
    "usageCount": { "type": "integer", "minimum": 0, "maximum": 1000000 },
    "syncVersion": { "type": "integer", "minimum": 1, "maximum": 1000000 },
    "syncStatus": { "type": "string", "enum": ["local_only", "pending", "synced", "conflict"] },
    "createdAt": { "type": ["string", "null"], "format": "date-time" },
    "updatedAt": { "type": ["string", "null"], "format": "date-time" },
    "deletedAt": { "type": ["string", "null"], "format": "date-time" }
  }
}
```

Example:
```json
{
  "schemaVersion": "1.0",
  "recordType": "memory",
  "memoryId": "mem_01J...",
  "userId": "firebase_uid_abc",
  "content": "User prefers concise Kotlin examples.",
  "category": "preference",
  "approved": true,
  "sourceSessionId": "sess_01J...",
  "usageCount": 4,
  "syncVersion": 2,
  "syncStatus": "synced",
  "createdAt": "2026-12-12T09:00:00Z",
  "updatedAt": "2026-12-12T10:12:00Z",
  "deletedAt": null
}
```

### C. Project Record (`nexus.project.v1`)

```json
{
  "$schema": "https://json-schema.org/draft/2020-12/schema",
  "title": "NEXUS Project Record (nexus.project.v1)",
  "type": "object",
  "additionalProperties": true,
  "required": ["schemaVersion", "recordType", "projectId", "name", "description", "tags", "files", "syncVersion", "syncStatus"],
  "properties": {
    "schemaVersion": { "type": "string", "pattern": "^1\\.[0-9]+$" },
    "recordType": { "type": "string", "const": "project" },
    "projectId": { "type": "string", "minLength": 1, "maxLength": 128, "pattern": "^[a-zA-Z0-9_\\-]+$" },
    "ownerId": { "type": "string", "minLength": 1, "maxLength": 128 },
    "name": { "type": "string", "minLength": 1, "maxLength": 120 },
    "description": { "type": "string", "maxLength": 2000 },
    "tags": {
      "type": "array",
      "maxItems": 10,
      "items": { "type": "string", "minLength": 1, "maxLength": 32 }
    },
    "files": {
      "type": "array",
      "maxItems": 20,
      "items": {
        "type": "object",
        "additionalProperties": true,
        "required": ["name", "mimeType", "sizeBytes"],
        "properties": {
          "mediaId": { "type": "string", "maxLength": 128 },
          "name": { "type": "string", "maxLength": 120 },
          "mimeType": { "type": "string", "maxLength": 80 },
          "sizeBytes": { "type": "integer", "minimum": 0 },
          "storageRef": { "type": "string", "maxLength": 500 },
          "summary": { "type": "string", "maxLength": 1000 }
        }
      }
    },
    "metadata": { "type": "object", "additionalProperties": true },
    "syncVersion": { "type": "integer", "minimum": 1, "maximum": 1000000 },
    "syncStatus": { "type": "string", "enum": ["local_only", "pending", "synced", "conflict"] },
    "createdAt": { "type": ["string", "null"], "format": "date-time" },
    "updatedAt": { "type": ["string", "null"], "format": "date-time" },
    "deletedAt": { "type": ["string", "null"], "format": "date-time" }
  }
}
```

### D. Media Record (`nexus.media.v1`)

```json
{
  "$schema": "https://json-schema.org/draft/2020-12/schema",
  "title": "NEXUS Media Record (nexus.media.v1)",
  "type": "object",
  "additionalProperties": true,
  "required": ["schemaVersion", "recordType", "mediaId", "mediaType", "title", "mimeType", "storageRef"],
  "properties": {
    "schemaVersion": { "type": "string", "pattern": "^1\\.[0-9]+$" },
    "recordType": { "type": "string", "const": "media" },
    "mediaId": { "type": "string", "minLength": 1, "maxLength": 128, "pattern": "^[a-zA-Z0-9_\\-]+$" },
    "ownerId": { "type": "string", "minLength": 1, "maxLength": 128 },
    "mediaType": { "type": "string", "enum": ["image", "video", "audio", "voice"] },
    "title": { "type": "string", "minLength": 1, "maxLength": 160 },
    "prompt": { "type": "string", "maxLength": 2000 },
    "mimeType": { "type": "string", "minLength": 1, "maxLength": 120 },
    "sizeBytes": { "type": "integer", "minimum": 0 },
    "checksumSha256": { "type": "string", "pattern": "^[a-fA-F0-9]{64}$" },
    "storageRef": { "type": "string", "maxLength": 500 },
    "localPath": { "type": "string", "maxLength": 500, "description": "Client-local hint only; MUST NOT be dereferenced by another device." },
    "durationMs": { "type": "integer", "minimum": 0, "maximum": 36000000 },
    "providerMetadata": {
      "type": "object",
      "additionalProperties": true,
      "required": ["providerId"],
      "properties": {
        "providerId": { "type": "string", "maxLength": 80 },
        "modelId": { "type": "string", "maxLength": 80 },
        "tier": { "type": "string", "enum": ["free", "blaze_required", "local"] }
      }
    },
    "syncVersion": { "type": "integer", "minimum": 1, "maximum": 1000000 },
    "syncStatus": { "type": "string", "enum": ["local_only", "pending", "synced", "conflict"] },
    "createdAt": { "type": ["string", "null"], "format": "date-time" },
    "updatedAt": { "type": ["string", "null"], "format": "date-time" },
    "deletedAt": { "type": ["string", "null"], "format": "date-time" }
  }
}
```

### E. Portable Ecosystem Bundle (`nexus.bundle.v1`)

Used for offline file export/import between NEXUS Android and NEXUS Web + Windows without any sync server:

```json
{
  "schemaVersion": "1.0",
  "ecosystem": "NEXUS_AI",
  "platformOrigin": "android",
  "exportedAt": "2026-12-12T11:30:00Z",
  "userId": "firebase_uid_abc",
  "conversations": [ /* nexus.conversation.v1 */ ],
  "memories": [ /* nexus.memory.v1 */ ],
  "projects": [ /* nexus.project.v1 */ ],
  "mediaItems": [ /* nexus.media.v1 */ ]
}
```
- **Android import limits**: Single conversation JSON `<= 1,000,000` bytes (1 MB, up to 100 messages/session); Ecosystem Bundle JSON `<= 2,000,000` bytes (2 MB, up to 15 conversations, 50 memories, 20 projects).

---

## 3. Media Upload/Download APIs, Portable Storage References, Limits & MIME Types

### 3.1 Portable Storage Reference (`storageRef`) Specification

OS-specific file paths (`localPath` such as `/data/user/0/...` or `C:\Users\...`) are strictly local hints and **never portable across devices**. Cross-platform media uses canonical `storageRef` URIs:

| `storageRef` Scheme | Meaning | Cross-Platform Resolvable? |
| :--- | :--- | :--- |
| `nexus://media/{ownerId}/{mediaId}/{safeFilename}` | Canonical portable asset reference managed by the Sync Media API | **Yes** — resolve via `GET /api/v1/media/{mediaId}/download` |
| `gs://{bucket}/users/{ownerId}/media/{mediaId}/{safeFilename}` | Optional Firebase Cloud Storage object reference | **Yes** (same Firebase project, auth-gated) |
| `local://{relativePath}` or empty `""` | Device-local only (not yet uploaded to Sync API) | **No** — show `"Local device only"` badge on other clients |

### 3.2 Media Upload & Download REST Endpoints

All endpoints require `Authorization: Bearer <firebase_id_token>` and enforce `ownerId == tokenUid`.

#### 1) Initialize Upload: `POST /api/v1/media/upload-init`
Headers: `Authorization`, `Idempotency-Key`, `Content-Type: application/json`
```json
{
  "schemaVersion": "1.0",
  "mediaId": "med_01JXYZ...",
  "mediaType": "image",
  "fileName": "neural_mesh.png",
  "mimeType": "image/png",
  "sizeBytes": 412800,
  "checksumSha256": "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
}
```
Response `200 OK`:
```json
{
  "mediaId": "med_01JXYZ...",
  "storageRef": "nexus://media/firebase_uid_abc/med_01JXYZ.../neural_mesh.png",
  "uploadMethod": "PUT",
  "uploadUrl": "https://sync.example.com/api/v1/media/med_01JXYZ.../blob?token=...",
  "uploadHeaders": { "Content-Type": "image/png" },
  "expiresAt": "2026-12-12T12:00:00Z",
  "alreadyExists": false
}
```
*(If an object with matching `ownerId`, `mediaId`, or `checksumSha256` already exists, server MAY return `"alreadyExists": true` to enable deduplicated skip.)*

#### 2) Direct Binary Upload: `PUT /api/v1/media/{mediaId}/blob`
- Accepts raw binary stream (`Content-Length <= 20,971,520` for inline-compatible assets, or `<= 52,428,800` for studio archive blobs when supported by server).
- Verifies `Content-Type` allowlist, magic-bytes signature, and `SHA-256` checksum before marking upload ready.

#### 3) Finalize Upload: `POST /api/v1/media/{mediaId}/complete`
Request: `{ "schemaVersion": "1.0", "checksumSha256": "...", "sizeBytes": 412800 }`  
Response `200 OK`: Returns finalized `nexus.media.v1` descriptor with canonical `storageRef` and `syncVersion`.

#### 4) Download / Stream Media: `GET /api/v1/media/{mediaId}/download`
- Query: `?disposition=inline|attachment`
- Supports HTTP `Range` requests for audio/video playback and returns either `200 OK` / `206 Partial Content` binary stream with `Content-Type`, `ETag` (`checksumSha256`), `Content-Disposition`, and `X-Content-Type-Options: nosniff`, OR `200 OK` JSON `{ "downloadUrl": "https://...", "expiresAt": "..." }` when `?mode=signed-url` is passed (never `302` redirect if Android `followRedirects(false)` is active).

#### 5) Delete Media Blob: `DELETE /api/v1/media/{mediaId}`
- Deletes blob bytes and emits a `nexus.media.v1` tombstone (`deletedAt != null`, `syncVersion + 1`).

### 3.3 File Upload Limits & Supported MIME Types

#### Size & Count Limits (Aligned with Android Client & Firestore Rules)

| Scope | Hard Limit | Notes |
| :--- | :--- | :--- |
| **Chat / Multimodal Studio Attachment** | **20 MiB (`20,971,520` bytes)** per file | Enforced in Android `LabViewModel` & `GeminiAiService` inline limit |
| **Attachments per Chat Message** | **5 files** UI limit (`10` max in Firestore `attachmentNames`) | Metadata-only references stored in Firestore |
| **Project Files per Project** | **20 entries** max | Enforced in `firestore.rules` (`data.files.size() <= 20`) |
| **Text / Markdown Inline Extraction** | **20,000 chars** per chat attachment; **50,000 chars** per RAG KB doc | UTF-8 safe truncation |
| **Media Sync Blob Upload (Sync API)** | **20 MiB** default (`50 MiB` max studio cap if server advertises) | Must reject oversized streams with `413 PAYLOAD_TOO_LARGE` |
| **Single Conversation JSON Import** | **1,000,000 bytes (1 MB)** | Enforced by Android `LabRepository.importSessionFromJson` |
| **Ecosystem Bundle JSON Import** | **2,000,000 bytes (2 MB)** | Enforced by Android `LabRepository.importEcosystemBundleJson` |

#### Supported & Forbidden MIME Types

| Category | Supported MIME Types | Primary Consumer |
| :--- | :--- | :--- |
| **Images** | `image/png`, `image/jpeg`, `image/webp`, `image/heic`, `image/gif` | Chat Vision, Image Studio (upload/edit/PNG export) |
| **Video** | `video/mp4`, `video/webm`, `video/quicktime`, `video/3gpp` | Video Studio (`<= 20 MiB` inline storyboard & transcript) |
| **Audio & Voice** | `audio/wav`, `audio/mpeg`, `audio/mp4`, `audio/aac`, `audio/ogg`, `audio/flac` | Music & Audio Studio (WAV DSP editor produces PCM `audio/wav`) |
| **Documents & Text** | `application/pdf`, `text/plain`, `text/markdown`, `text/csv`, `application/json` | Chat Doc Analyst, RAG Knowledge Base, Project files |
| **Explicitly Blocked** | `application/x-msdownload`, `application/vnd.android.package-archive`, `application/x-sh`, `text/html`, `image/svg+xml` (for active script execution), executables/macros | Must be rejected (`415 UNSUPPORTED_MEDIA_TYPE`) on server upload |

---

## 4. Sync Pagination, Idempotency Keys, Push/Pull Formats & Conflicts

### 4.1 Sync Pull with Pagination & Continuation Cursors (`POST /api/v1/sync/pull`)

Request:
```json
{
  "schemaVersion": "1.0",
  "sinceIso": "2026-12-12T00:00:00Z",
  "cursor": null,
  "limit": 50,
  "includeDeleted": true,
  "recordTypes": ["conversation", "memory", "project", "media"]
}
```
- `sinceIso`: Inclusive/exclusive lower bound on `serverUpdatedAt` (`null` performs full initial catch-up).
- `cursor`: Opaque base64url token encoding `(serverUpdatedAt, recordType, recordId)`. Pass `null` for page 1; pass `nextCursor` from prior response until `hasMore == false`.
- `limit`: Integer `1..200` (default `50`).
- Server MUST return records sorted deterministically ascending by `(serverUpdatedAt, recordType, recordId)` so no item is skipped or duplicated between pages.

Response `200 OK`:
```json
{
  "schemaVersion": "1.0",
  "serverTime": "2026-12-12T12:05:00Z",
  "serverWatermarkIso": "2026-12-12T12:04:58Z",
  "hasMore": true,
  "nextCursor": "eyJ0cyI6IjIwMjYtMTItMTJUMTI6MDQ6NThaIiwiaWQiOiJwcm9qXzAxSiJ9",
  "records": [
    {
      "schemaVersion": "1.0",
      "recordType": "project",
      "recordId": "proj_01J...",
      "userId": "firebase_uid_abc",
      "version": 4,
      "updatedAt": "2026-12-12T12:04:58Z",
      "deletedAt": null,
      "syncStatus": "synced",
      "checksumSha256": "...",
      "payload": { }
    }
  ]
}
```

### 4.2 Idempotency Keys & Sync Push Format (`POST /api/v1/sync/push`)

Headers: `Authorization: Bearer <firebase_id_token>`, `Idempotency-Key: <uuid_v4>`, `Content-Type: application/json`

Request (matches Android `NexusSyncEngine.pushQueuedOperations`):
```json
{
  "schemaVersion": "1.0",
  "clientId": "android",
  "idempotencyKey": "550e8400-e29b-41d4-a716-446655440000",
  "operations": [
    {
      "schemaVersion": "1.0",
      "opId": "a1b2c3d4-0000-4000-8000-000000000001",
      "recordType": "project",
      "recordId": "proj_01J...",
      "userId": "firebase_uid_abc",
      "action": "upsert",
      "baseVersion": 1,
      "updatedAt": "2026-12-12T11:10:00Z",
      "checksumSha256": "9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08",
      "payload": {
        "name": "NEXUS Research Vault",
        "description": "Notes, papers, and prompt experiments."
      }
    }
  ]
}
```
**Idempotency Rules**:
1. The server caches the result of `(tokenUid, Idempotency-Key)` and/or `(tokenUid, opId)` for at least **24 hours**.
2. If an identical request (`Idempotency-Key` + matching SHA-256 of body) is retried after a dropped connection, the server MUST return the original `200 OK` / `409 Conflict` response without re-applying mutations or incrementing `syncVersion`.
3. Reusing the same `Idempotency-Key` with a different body MUST return `422 IDEMPOTENCY_KEY_REUSE_MISMATCH`.
4. Android pushes `baseVersion` (`>= 1`). Note: If `recordId` does not yet exist on server and `action == "upsert"`, server creates it at `newVersion = 1` (or `max(1, baseVersion)`).

#### Push Success Response (`200 OK` or `207 Multi-Status`)

```json
{
  "schemaVersion": "1.0",
  "serverTime": "2026-12-12T12:06:00Z",
  "idempotencyKey": "550e8400-e29b-41d4-a716-446655440000",
  "appliedCount": 1,
  "applied": [
    {
      "opId": "a1b2c3d4-0000-4000-8000-000000000001",
      "recordType": "project",
      "recordId": "proj_01J...",
      "status": "applied",
      "newVersion": 2,
      "serverUpdatedAt": "2026-12-12T12:06:00Z"
    }
  ],
  "duplicates": [],
  "conflicts": [],
  "rejected": []
}
```
- `status` in `applied[]`: `"applied"`.
- `duplicates[]`: operations skipped cleanly because `opId` was already processed or `checksumSha256` matches current remote state.
- `rejected[]`: validation errors (`{ "opId", "recordType", "recordId", "code", "message" }`).

### 4.3 Conflict Response Format (`409 Conflict`)

When `remote.version > op.baseVersion` and `remote.checksumSha256 != op.checksumSha256` (or a delete conflicts with a newer remote edit), the server MUST NOT silently overwrite remote data. It returns HTTP **`409 Conflict`** with **both** the top-level `conflicts` array (parsed directly by Android `NexusSyncEngine.parseConflicts`) and the standard `error` object:

```json
{
  "schemaVersion": "1.0",
  "serverTime": "2026-12-12T12:06:15Z",
  "error": {
    "code": "SYNC_CONFLICT",
    "message": "1 operation conflicted with newer remote state.",
    "retryable": false,
    "details": { "conflictCount": 1 }
  },
  "applied": [],
  "conflicts": [
    {
      "opId": "a1b2c3d4-0000-4000-8000-000000000001",
      "recordType": "project",
      "recordId": "proj_01J...",
      "title": "NEXUS Research Vault",
      "localVersion": 1,
      "remoteVersion": 3,
      "remoteUpdatedAt": "2026-12-12T12:04:00Z",
      "remoteSummary": "Modified on NEXUS Windows (3 files updated).",
      "remoteChecksumSha256": "...",
      "remotePayload": {
        "name": "NEXUS Research Vault",
        "description": "Updated on desktop",
        "syncVersion": 3,
        "deletedAt": null
      }
    }
  ]
}
```
**Client Resolution Options**:
- **Keep Local (Force Override)**: Client updates `baseVersion = remoteVersion + 1` (Android sets `op.version = conflict.remoteVersion + 1`) and re-pushes with a fresh `Idempotency-Key`.
- **Use Remote**: Client discards the queued local operation and overwrites local state with `remotePayload`.
- **Fork Copy**: Client generates a new `recordId`, saves local edits as a copy at `syncVersion = 1`, and accepts `remotePayload` on the original `recordId`.

---

## 5. Cross-Platform Deletion & Offline Synchronization

### 5.1 Deletion & Tombstone Lifecycle

1. **Soft Delete Propagation**: When a user deletes a synced record (`conversation`, `memory`, `project`, or `media`), the client MUST emit a delete operation (`action: "delete"`, `version = localVersion + 1`, `payload: { "deletedAt": "<ISO-8601 UTC>" }`) before/alongside removing active UI visibility.
2. **Firestore Alignment**: In Android Firestore, `NexusProject` supports `deletedAtIso` (nullable; omitted when active) and immediate Firestore document deletion for user-initiated purges, while `NexusSyncEngine` enqueues the `delete` tombstone into `nexus_offline_queue.json` so Web/Windows receives the deletion on next sync.
3. **Server Tombstone Retention**: The Sync backend MUST retain tombstone markers (`deletedAt != null`) for **at least 30 days** so offline devices returning online receive deletions via `/api/v1/sync/pull`.
4. **Resurrection Prevention**: Any `upsert` targeting a tombstoned record with `baseVersion <= tombstoneVersion` MUST yield a `409 Conflict` (`remoteSummary: "Record was deleted on another device"`). Only an explicit **Keep Local** (`version > tombstoneVersion`) or **Fork Copy** may restore it.
5. **Account / Hard Purge**: If `deletedAt` is older than 30 days and all active sync watermarks have passed, the server may garbage-collect the tombstone and associated blob bytes.

### 5.2 Offline Synchronization Guarantees

1. **Dual Offline Persistence (Android)**:
   - **Firestore Vault**: `100 MB` `PersistentCacheSettings` enables instant offline reads and writes for sessions, messages, memories, KB docs, rules, projects, and media metadata.
   - **Cross-Platform Outbox**: `nexus_offline_queue.json` (app-private `filesDir`, bounded to last `200` operations) stores pending `upsert` and `delete` operations.
2. **Queue Coalescing**: Enqueuing a mutation for `(recordType, recordId)` replaces any unsent earlier queued operation for the same `(recordType, recordId)` (preserving latest `action`, `version`, and `payload`—if created & deleted offline before ever syncing, no remote zombie need remain).
3. **Background Flush**: Android `WorkManager` (`NexusSyncWorker`) schedules `NetworkType.CONNECTED` sync with exponential backoff and persists conflicts for interactive user review—never dropping local work silently.

---

## 6. Schema Migration & Backward Compatibility

1. **Versioning Policy (`MAJOR.MINOR`)**:
   - **Minor bumps (`1.0` -> `1.1`)**: Additive optional fields only. Clients MUST NOT break when encountering unknown properties (Android enforces `@IgnoreExtraProperties` on Firestore models and tolerant `optString`/`optLong` JSON parsing).
   - **Major bumps (`1.x` -> `2.0`)**: Breaking renames, removed required fields, or structural changes. Requires explicit `schemaVersion` routing and a dual-read migration adapter.
2. **Canonical Alias Handling (1.x Compatibility)**:
   - **Message body**: Producers SHOULD emit both `"content"` and `"text"` (or `"content"` on Web, `"text"` on Android); consumers MUST read `text` with fallback to `content` (and vice versa).
   - **Owner field**: Consumers MUST accept either `"userId"` or `"ownerId"`.
   - **Deletion timestamp**: Consumers MUST accept either `"deletedAt"` (wire JSON) or `"deletedAtIso"` (Firestore project field).
   - **Attachments**: Conversation `attachments[]` may contain either rich attachment objects or plain filename strings (from Firestore `attachmentNames`).
3. **Client Behavior on Newer Schemas**:
   - If `schemaVersion` has the same major version (`1.*`) and newer minor version, import known fields safely and preserve unknown fields in pass-through metadata where applicable.
   - If `schemaVersion` has an unsupported major version (`>= 2.0`), reject gracefully with a user-visible `"Update app to import v2.0 schema"` error (`422 UNSUPPORTED_SCHEMA_VERSION`) rather than corrupting data.

---

## 7. Verified Provider & Model Capability Registry

Optional Sync/Config servers expose `GET /api/v1/providers` returning this registry format, and both clients enforce matching capability gates (including Android's **Free-Only Safeguard**, `freeTierOnly = true` by default).

### 7.1 Registry JSON Format (`GET /api/v1/providers`)

```json
{
  "schemaVersion": "1.0",
  "registryUpdatedAt": "2026-12-12T00:00:00Z",
  "providers": [
    {
      "providerId": "firebase_ai_logic_gemini",
      "displayName": "Firebase AI Logic (Gemini)",
      "authType": "firebase_app_check",
      "freeTierAvailable": true,
      "requiresBilling": false,
      "models": [
        {
          "modelId": "gemini-4-hydrogen",
          "displayName": "Gemini 4 Hydrogen",
          "tier": "free",
          "requiresBlaze": false,
          "contextWindowTokens": 1000000,
          "maxOutputTokens": 8192,
          "defaultThinkingLevel": "LOW",
          "latencyTier": "Balanced",
          "capabilities": ["chat", "streaming", "structured_json", "vision", "pdf", "audio_understanding", "video_understanding"]
        },
        {
          "modelId": "gemini-3.5-flash-lite",
          "displayName": "Gemini 3.5 Flash-Lite",
          "tier": "free",
          "requiresBlaze": false,
          "contextWindowTokens": 1000000,
          "maxOutputTokens": 8192,
          "defaultThinkingLevel": "MINIMAL",
          "latencyTier": "Ultra Fast",
          "capabilities": ["chat", "streaming", "structured_json", "vision", "pdf", "audio_understanding", "video_understanding", "auto_failover_target"]
        },
        {
          "modelId": "gemini-3.8-flash",
          "displayName": "Gemini 3.8 Flash",
          "tier": "free",
          "requiresBlaze": false,
          "contextWindowTokens": 1000000,
          "maxOutputTokens": 8192,
          "defaultThinkingLevel": "LOW",
          "latencyTier": "Fast",
          "capabilities": ["chat", "streaming", "structured_json", "vision", "pdf", "audio_understanding", "video_understanding"]
        },
        {
          "modelId": "gemini-4-argon",
          "displayName": "Gemini 4 Argon",
          "tier": "blaze_required",
          "requiresBlaze": true,
          "contextWindowTokens": 1000000,
          "maxOutputTokens": 8192,
          "defaultThinkingLevel": "MEDIUM",
          "latencyTier": "Deep",
          "capabilities": ["chat", "streaming", "structured_json", "vision", "pdf", "audio_understanding", "video_understanding", "deep_stem_reasoning"]
        },
        {
          "modelId": "gemini-nano-banana-2.1",
          "displayName": "Nano Banana 2.1",
          "tier": "blaze_required",
          "requiresBlaze": true,
          "contextWindowTokens": 32768,
          "defaultThinkingLevel": "MINIMAL",
          "latencyTier": "Studio",
          "capabilities": ["image_generation", "image_editing"]
        },
        {
          "modelId": "gemini-3.1-flash-lite-image",
          "displayName": "Nano Banana 2 Lite",
          "tier": "blaze_required",
          "requiresBlaze": true,
          "contextWindowTokens": 32768,
          "defaultThinkingLevel": "MINIMAL",
          "latencyTier": "Fast Studio",
          "capabilities": ["image_generation", "image_editing"]
        },
        {
          "modelId": "gemini-3-pro-image",
          "displayName": "Nano Banana Pro",
          "tier": "blaze_required",
          "requiresBlaze": true,
          "contextWindowTokens": 32768,
          "defaultThinkingLevel": "MEDIUM",
          "latencyTier": "Pro Studio",
          "capabilities": ["image_generation", "image_editing", "high_fidelity_text_rendering"]
        }
      ]
    }
  ]
}
```

### 7.2 Verified Provider & Feature Matrix (Android Stage 2)

| Provider ID | Auth / Transport | Free Tier | Capabilities Active | Explicit Limits / Guardrails |
| :--- | :--- | :--- | :--- | :--- |
| `firebase_ai_logic_gemini` (`gemini_text`) | Firebase App Check (`Firebase.ai`, zero client key) | **Yes** | Streaming chat, RAG, Agent planning, Vision, PDF, Audio & Video understanding, Structured JSON | 25s primary / 35s `gemini-3.5-flash-lite` failover; 55s media timeout; Blaze models gated by Free-Only Safeguard |
| `nano_banana_image` | Firebase AI Logic + App Check (`ResponseModality.IMAGE`) | **No** (Blaze) | Text-to-image, reference bitmap editing | 60s timeout; **blocked when `freeTierOnly == true`** |
| `firestore_vault` | Google Sign-In (`CredentialManager`) | **Yes** | Real-time encrypted-in-transit sync + 100 MB offline cache for all 8 collections | Zero-trust `/users/{userId}/...` rules, `hasOnly(...)` schema checks |
| `web_research` | Public HTTPS allowlist (`en.wikipedia.org`, `export.arxiv.org`) | **Yes** | Grounded web search, citations, reliability tiers | Strict domain allowlist; SSRF blocked |
| `android_device` | Android runtime permissions (`CAMERA`, `RECORD_AUDIO`, `POST_NOTIFICATIONS`) + Photo Picker/SAF | **Yes** (Local) | `AudioRecord` WAV capture, pure-Kotlin PCM DSP (trim/gain/fade), `SpeechRecognizer` + `TextToSpeech`, `FileProvider` camera, `WorkManager` | 100% on-device; zero network cost |
| `nexus_sync_api` | Optional HTTPS + Firebase ID Token Bearer JWT | Optional | Paginated pull, idempotent push, conflict surfacing, portable `nexus://` media | Disabled in standalone mode unless user configures valid HTTPS endpoint |
| Cloud Video & Music Synthesis | — | **Unavailable** | Storyboarding, transcription, audio analysis, music prompt sheets, local WAV DSP | **No cloud video/music synthesis API in Firebase AI Logic**; UI explicitly discloses unavailability (zero fake output) |

---

## 8. Android Security Architecture Summary

- **Zero Client Secrets**: No `GEMINI_API_KEY` is shipped in the APK; Gemini calls route through `Firebase.ai` protected by Firebase App Check (`DebugAppCheckProviderFactory` in debug, `RecaptchaAppCheckProviderFactory` in release).
- **Zero-Trust Firestore Rules**: Owner-only isolation under `/users/{userId}/...` with `isValidId()`, per-entity validators, `hasOnly(...)` key allowlists, `FieldValue.serverTimestamp()` bounds, and immutable `createdAt`.
- **Prompt-Injection Framing**: Untrusted web/RAG chunks, memories, and tool outputs are wrapped in delimited XML tags (`<retrieved_evidence>`, `<user_memories>`) with explicit system boundary instructions.
- **Sandboxed Agent Tools**: Pure-Kotlin math parser and bounded mini-script interpreter (`<= 1,000` instructions, `250 ms` ceiling, zero OS shell, reflection, or dynamic code loading).
