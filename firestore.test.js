const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_123";
const BOB_UID = "bob_456";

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

test("Unauthenticated user cannot read or write preferences or conversations", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("settings").doc("preferences").get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("conversations").get());
});

test("Authenticated owner can create and update preferences matching Kotlin model", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const now = new Date(Date.now() - 1000);
  const prefRef = aliceDb.collection("users").doc(ALICE_UID).collection("settings").doc("preferences");

  await assertSucceeds(
    prefRef.set({
      userId: ALICE_UID,
      selectedModel: "deepseek-v4-1-flash-1017-",
      executionMode: "PROPOSE",
      directWriteEnabled: false,
      googleSearchEnabled: true,
      themeMode: "DARK",
      accentPalette: "SAPPHIRE",
      workerBaseUrl: "",
      githubClientId: "",
      updatedAt: now,
    })
  );

  await assertSucceeds(
    prefRef.update({
      executionMode: "AUTO",
      themeMode: "LIGHT",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Reject ghost field / invalid enum
  await assertFails(
    prefRef.update({
      executionMode: "INVALID_MODE",
      updatedAt: new Date(Date.now() - 500),
    })
  );
});

test("Authenticated owner can create, list, update conversations and create messages", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 5000);
  const convRef = aliceDb.collection("users").doc(ALICE_UID).collection("conversations").doc("conv_1");

  await assertSucceeds(
    convRef.set({
      userId: ALICE_UID,
      title: "إعداد مشروع جديد",
      repoFullName: "alice/smart-repo",
      branchName: "main",
      totalTokens: 0,
      lastMessagePreview: "مرحباً",
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("conversations").get()
  );

  await assertSucceeds(
    convRef.update({
      totalTokens: 320,
      lastMessagePreview: "تم فحص المستودع",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject immutable createdAt overwrite
  await assertFails(
    convRef.update({
      createdAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Create message without optional fields
  await assertSucceeds(
    convRef.collection("messages").doc("msg_1").set({
      userId: ALICE_UID,
      role: "USER",
      content: "افحص المستودع",
      createdAt: new Date(Date.now() - 500),
    })
  );

  // Create assistant message with optional thoughtSummary & tokensUsed
  await assertSucceeds(
    convRef.collection("messages").doc("msg_2").set({
      userId: ALICE_UID,
      role: "ASSISTANT",
      content: "تم الفحص بنجاح",
      thoughtSummary: "تحليل شجرة الملفات",
      tokensUsed: 150,
      createdAt: new Date(Date.now() - 400),
    })
  );

  // Reject @DocumentId 'id' leakage
  await assertFails(
    convRef.collection("messages").doc("msg_3").set({
      id: "msg_3",
      userId: ALICE_UID,
      role: "USER",
      content: "Bad payload",
      createdAt: new Date(Date.now() - 300),
    })
  );
});

test("Cross-user access is strictly denied", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = new Date(Date.now() - 5000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("conversations").doc("conv_private").set({
      userId: ALICE_UID,
      title: "خاص",
      repoFullName: "alice/private",
      branchName: "main",
      totalTokens: 0,
      lastMessagePreview: "",
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("conversations").doc("conv_private").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("conversations").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("settings").doc("preferences").get());
});
