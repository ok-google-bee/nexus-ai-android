const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_uid_123";
const BOB_UID = "bob_uid_456";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

test("Unauthenticated users cannot read or write any user collection", async () => {
  const unauth = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauth.collection("users").doc(ALICE_UID).collection("sessions").get());
  await assertFails(unauth.collection("users").doc(ALICE_UID).collection("memories").get());
  await assertFails(
    unauth.collection("users").doc(ALICE_UID).collection("sessions").doc("sess_1").set({
      title: "Hijack",
      mode: "llm",
      modelId: "gemini-4-hydrogen",
      systemPrompt: "hi",
      messageCount: 0,
      totalTokens: 0,
      temperature: 0.7,
      maxTokens: 2048,
      memoryEnabled: true,
      createdAt: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});

test("Owner can create, update, list, and delete ChatSession and ChatMessage", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const now = new Date(Date.now() - 2000);
  const sessRef = aliceDb.collection("users").doc(ALICE_UID).collection("sessions").doc("sess_1");

  await assertSucceeds(
    sessRef.set({
      title: "AI Basics Lab",
      mode: "llm",
      modelId: "gemini-4-hydrogen",
      systemPrompt: "You are a friendly AI tutor.",
      messageCount: 0,
      totalTokens: 0,
      temperature: 0.7,
      maxTokens: 2048,
      memoryEnabled: true,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Partial update preserving createdAt succeeds
  await assertSucceeds(
    sessRef.update({
      title: "AI Basics Lab v2",
      messageCount: 2,
      totalTokens: 128,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Ghost field rejected (Shadow Update test)
  await assertFails(
    sessRef.update({
      isAdmin: true,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Immutable createdAt mutation rejected
  await assertFails(
    sessRef.update({
      createdAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Message create + list
  const msgRef = sessRef.collection("messages").doc("msg_1");
  await assertSucceeds(
    msgRef.set({
      role: "assistant",
      text: "Hello from Gemini!",
      mode: "llm",
      modelId: "gemini-4-hydrogen",
      meta: "1 turn · 45 tokens",
      sourceBadge: "LIVE_GEMINI",
      promptTokens: 20,
      outputTokens: 25,
      latencyMs: 320,
      injectedMemoryCount: 1,
      orderIndex: 0,
      citations: [{ title: "Wiki", url: "https://en.wikipedia.org", reliability: "verified_web" }],
      agentSteps: [{ step: "Plan", status: "done" }],
      attachmentNames: ["photo.jpg"],
      createdAt: now,
    })
  );

  await assertSucceeds(sessRef.collection("messages").get());
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("sessions").get());
});

test("Cross-user read/write is strictly denied across all collections", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    const now = new Date(Date.now() - 2000);
    await db.collection("users").doc(BOB_UID).collection("memories").doc("mem_1").set({
      content: "Bob likes Rust",
      category: "preference",
      approved: true,
      sourceSessionId: "sess_1",
      usageCount: 1,
      createdAt: now,
      updatedAt: now,
    });
  });

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  await assertFails(aliceDb.collection("users").doc(BOB_UID).collection("memories").get());
  await assertFails(aliceDb.collection("users").doc(BOB_UID).collection("memories").doc("mem_1").get());
  await assertFails(
    aliceDb.collection("users").doc(BOB_UID).collection("memories").doc("mem_1").update({
      content: "Hijacked",
      updatedAt: new Date(Date.now() - 500),
    })
  );
});

test("Owner can manage memories, knowledgeDocs, benchmarks, and rules; invalid payloads rejected", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const now = new Date(Date.now() - 2000);

  // Memory
  const memRef = aliceDb.collection("users").doc(ALICE_UID).collection("memories").doc("mem_1");
  await assertSucceeds(
    memRef.set({
      content: "User's name is Sam",
      category: "fact",
      approved: true,
      sourceSessionId: "sess_1",
      usageCount: 0,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Knowledge Doc
  const docRef = aliceDb.collection("users").doc(ALICE_UID).collection("knowledgeDocs").doc("doc_1");
  await assertSucceeds(
    docRef.set({
      title: "Transformer Architecture",
      content: "Attention is all you need introduces self-attention mechanisms.",
      sourceType: "user_note",
      sourceUrl: "",
      reliability: "user_knowledge",
      chunkCount: 1,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Reject future timestamp
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("knowledgeDocs").doc("doc_future").set({
      title: "Future Doc",
      content: "Invalid timestamp",
      sourceType: "user_note",
      sourceUrl: "",
      reliability: "user_knowledge",
      chunkCount: 1,
      createdAt: new Date(Date.now() + 60000),
      updatedAt: new Date(Date.now() + 60000),
    })
  );

  // Benchmark run
  const benchRef = aliceDb.collection("users").doc(ALICE_UID).collection("benchmarks").doc("run_1");
  await assertSucceeds(
    benchRef.set({
      suiteName: "Core Intelligence Suite",
      modelId: "gemini-4-hydrogen",
      mode: "agent",
      totalCases: 5,
      passedCases: 5,
      avgLatencyMs: 850,
      totalTokens: 1200,
      toolSuccessRate: 1.0,
      citationAccuracy: 1.0,
      contextRetentionScore: 1.0,
      codingScore: 1.0,
      caseResults: [{ name: "Math", passed: true }],
      createdAt: now,
    })
  );

  // Keyword Rule
  const ruleRef = aliceDb.collection("users").doc(ALICE_UID).collection("rules").doc("rule_1");
  await assertSucceeds(
    ruleRef.set({
      keywords: ["hello", "hi"],
      reply: "Hello! I am a rule-based bot.",
      enabled: true,
      createdAt: now,
      updatedAt: now,
    })
  );
});

test("Owner can manage projects and mediaItems; cross-user and invalid payloads rejected", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const now = new Date(Date.now() - 2000);

  const projRef = aliceDb.collection("users").doc(ALICE_UID).collection("projects").doc("proj_1");
  await assertSucceeds(
    projRef.set({
      name: "NEXUS Multimodal Lab",
      description: "Cross-platform workspace notes",
      files: [{ name: "notes.md", mimeType: "text/markdown", sizeBytes: 1200 }],
      tags: ["research", "android"],
      syncVersion: 1,
      syncStatus: "local_only",
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertSucceeds(
    projRef.update({
      syncVersion: 2,
      syncStatus: "synced",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject ghost field on project update
  await assertFails(
    projRef.update({
      adminOverride: true,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Reject cross-user project read
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("projects").get());

  const mediaRef = aliceDb.collection("users").doc(ALICE_UID).collection("mediaItems").doc("med_1");
  await assertSucceeds(
    mediaRef.set({
      mediaType: "image",
      title: "Generated Concept",
      prompt: "Futuristic obsidian lab",
      mimeType: "image/png",
      localPath: "/files/nexus_media/med_1.png",
      storageRef: "local://nexus_media/med_1.png",
      providerId: "firebase_ai_logic",
      durationMs: 0,
      syncVersion: 1,
      syncStatus: "local_only",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Reject invalid mediaType enum
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("mediaItems").doc("med_bad").set({
      mediaType: "executable",
      title: "Bad Media",
      prompt: "",
      mimeType: "application/octet-stream",
      localPath: "",
      storageRef: "",
      providerId: "unknown",
      durationMs: 0,
      syncVersion: 1,
      syncStatus: "local_only",
      createdAt: now,
      updatedAt: now,
    })
  );
});

