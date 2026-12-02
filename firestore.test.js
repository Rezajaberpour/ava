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

test("Unauthenticated user cannot read or write tasks, lexicon, or settings", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const now = new Date(Date.now() - 1000);

  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("tasks").get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("tasks").doc("t1").set({
      title: "Unauthorized",
      description: "",
      category: "WORK",
      priority: "HIGH",
      status: "TODO",
      subtasks: [],
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("lexicon").get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("settings").doc("preferences").get());
});

test("Owner can list empty tasks/lexicon and create/update/delete valid tasks", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 10000);

  // Empty collection list query must succeed
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("tasks").get());

  // Mirror Kotlin TaskRepository create payload (no @DocumentId id field, optional dueTimeLabel included)
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("tasks").doc("task_1").set({
      title: "تماس با پزشک",
      description: "هماهنگی وقت معاینه ساعت چهار عصر",
      category: "HEALTH",
      priority: "HIGH",
      status: "TODO",
      dueTimeLabel: "۱۶:۰۰",
      subtasks: ["0|آماده‌سازی دفترچه", "1|پرسش درباره دارو"],
      createdAt: created,
      updatedAt: created,
    })
  );

  // Partial status toggle update
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("tasks").doc("task_1").update({
      status: "DONE",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Partial subtasks update
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("tasks").doc("task_1").update({
      subtasks: ["1|آماده‌سازی دفترچه", "1|پرسش درباره دارو"],
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Full task edit without optional dueTimeLabel
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("tasks").doc("task_2").set({
      title: "مطالعه کتاب صوتی",
      description: "",
      category: "STUDY",
      priority: "MEDIUM",
      status: "IN_PROGRESS",
      subtasks: [],
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("tasks").doc("task_2").delete());
});

test("Task validation rejects invalid enum, @DocumentId id field, future timestamp, ghost field, and immutable createdAt change", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 10000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("tasks").doc("task_1").set({
      title: "خرید روزانه",
      description: "",
      category: "ERRANDS",
      priority: "LOW",
      status: "TODO",
      subtasks: [],
      createdAt: created,
      updatedAt: created,
    })
  );

  // Reject immutable createdAt modification
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("tasks").doc("task_1").update({
      createdAt: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject ghost field
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("tasks").doc("task_ghost").set({
      title: "Ghost",
      description: "",
      category: "WORK",
      priority: "HIGH",
      status: "TODO",
      subtasks: [],
      isVerified: true,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Reject id field in body
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("tasks").doc("task_id").set({
      id: "task_id",
      title: "With ID",
      description: "",
      category: "WORK",
      priority: "HIGH",
      status: "TODO",
      subtasks: [],
      createdAt: created,
      updatedAt: created,
    })
  );

  // Reject invalid priority enum
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("tasks").doc("task_bad_enum").set({
      title: "Bad Enum",
      description: "",
      category: "WORK",
      priority: "URGENT",
      status: "TODO",
      subtasks: [],
      createdAt: created,
      updatedAt: created,
    })
  );

  // Reject future timestamp
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("tasks").doc("task_future").set({
      title: "Future",
      description: "",
      category: "WORK",
      priority: "HIGH",
      status: "TODO",
      subtasks: [],
      createdAt: new Date(Date.now() + 60000),
      updatedAt: new Date(Date.now() + 60000),
    })
  );
});

test("Cross-user isolation: Alice cannot read or modify Bob's tasks, lexicon, or settings", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    const db = context.firestore();
    const now = new Date(Date.now() - 5000);
    await db.collection("users").doc(BOB_UID).collection("tasks").doc("bob_task").set({
      title: "Bob Private Task",
      description: "",
      category: "PERSONAL",
      priority: "MEDIUM",
      status: "TODO",
      subtasks: [],
      createdAt: now,
      updatedAt: now,
    });
    await db.collection("users").doc(BOB_UID).collection("lexicon").doc("lex_1").set({
      term: "TTS",
      pronunciation: "تبدیل متن به گفتار",
      createdAt: now,
      updatedAt: now,
    });
  });

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  await assertFails(aliceDb.collection("users").doc(BOB_UID).collection("tasks").get());
  await assertFails(aliceDb.collection("users").doc(BOB_UID).collection("tasks").doc("bob_task").get());
  await assertFails(
    aliceDb.collection("users").doc(BOB_UID).collection("tasks").doc("bob_task").update({
      status: "DONE",
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(aliceDb.collection("users").doc(BOB_UID).collection("lexicon").get());
  await assertFails(aliceDb.collection("users").doc(BOB_UID).collection("settings").doc("preferences").get());
});

test("Owner can manage lexicon entries and accessibility preferences", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 5000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("lexicon").doc("lex_1").set({
      term: "UI",
      pronunciation: "رابط کاربری",
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("settings").doc("preferences").set({
      speechRate: 0.95,
      speechPitch: 1.0,
      highContrast: true,
      largeTextScale: true,
      autoReadNewTask: true,
      fluentPauseMode: true,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Reject out-of-bounds speechRate
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("settings").doc("preferences").update({
      speechRate: 5.0,
      updatedAt: new Date(Date.now() - 500),
    })
  );
});
