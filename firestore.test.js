const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_master_123";
const BOB_UID = "bob_master_456";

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

test("Unauthenticated user cannot read or write profiles, projects, or bookmarks", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const now = new Date(Date.now() - 2000);

  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("projects").get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("projects").doc("proj_1").set({
      userId: ALICE_UID,
      title: "Unauthorized",
      sourceType: "CREATED",
      pageCount: 1,
      lastReadPage: 0,
      favorite: false,
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("bookmarks").get());
});

test("Authenticated owner can create and partially update UserProfile; rejects ghost fields & cross-user", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = new Date(Date.now() - 5000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Alice",
      email: "alice@example.com",
      language: "AR",
      themeMode: "DARK",
      stylePalette: "ROYAL_INDIGO",
      createdAt: created,
      updatedAt: created,
    })
  );

  // Partial update of appearance settings
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      language: "EN",
      stylePalette: "EMERALD_ATELIER",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject invalid enum value
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      language: "FR",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Reject ghost field on update
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      isAdmin: true,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Reject Bob reading or updating Alice's profile
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).update({
      displayName: "Hijacked",
      updatedAt: new Date(Date.now() - 500),
    })
  );
});

test("CloudPdfProject: owner create, partial update, list, delete succeed; invalid payloads & cross-user fail", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = new Date(Date.now() - 8000);

  // Exact Kotlin-aligned create payload (no @DocumentId `id` field)
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("projects").doc("proj_01").set({
      userId: ALICE_UID,
      title: "Architecture Spec",
      subtitle: "Draft v1",
      sourceType: "CREATED",
      pageCount: 3,
      lastReadPage: 0,
      favorite: false,
      paperStyle: "EDITORIAL_CLASSIC",
      pageSize: "A4",
      editableBody: "Master PDF cloud project body content.",
      localFileName: "Architecture_Spec.pdf",
      fileSizeBytes: 24512,
      createdAt: created,
      updatedAt: created,
    })
  );

  // List subcollection matches Kotlin observeProjects(uid)
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("projects").get()
  );

  // Partial update: favorite, reading progress, annotationsSummary
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("projects").doc("proj_01").update({
      favorite: true,
      lastReadPage: 2,
      annotationsSummary: "0::1234:0.006:0:0.1,0.1;0.2,0.2",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject immutable createdAt modification
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("projects").doc("proj_01").update({
      createdAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Reject future timestamp
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("projects").doc("proj_future").set({
      userId: ALICE_UID,
      title: "Future Doc",
      sourceType: "SCANNED",
      pageCount: 1,
      lastReadPage: 0,
      favorite: false,
      createdAt: new Date(Date.now() + 60000),
      updatedAt: new Date(Date.now() + 60000),
    })
  );

  // Reject @DocumentId `id` field inside document body
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("projects").doc("proj_bad_id").set({
      id: "proj_bad_id",
      userId: ALICE_UID,
      title: "Has ID",
      sourceType: "SCANNED",
      pageCount: 1,
      lastReadPage: 0,
      favorite: false,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Cross-user isolation
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("projects").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("projects").doc("proj_01").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("projects").doc("proj_01").delete());

  // Owner delete succeeds
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("projects").doc("proj_01").delete()
  );
});

test("CloudBookmark: owner CRUD succeeds; cross-user & immutable projectId change fail", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = new Date(Date.now() - 6000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("bookmarks").doc("bm_01").set({
      userId: ALICE_UID,
      projectId: "proj_01",
      projectTitle: "Architecture Spec",
      pageIndex: 1,
      totalPages: 3,
      label: "Key Diagram",
      note: "Review before release",
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("bookmarks").get()
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("bookmarks").doc("bm_01").update({
      label: "Updated Diagram",
      note: "Approved",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject changing immutable projectId
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("bookmarks").doc("bm_01").update({
      projectId: "proj_99",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Cross-user isolation
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("bookmarks").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("bookmarks").doc("bm_01").delete());

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("bookmarks").doc("bm_01").delete()
  );
});
