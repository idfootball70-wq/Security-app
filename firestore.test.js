const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_owner_123";
const BOB_UID = "bob_other_456";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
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

function pastDate(msAgo = 5000) {
  return new Date(Date.now() - msAgo);
}

test("Unauthenticated users are denied all GuardLink collections", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("devices").get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("commands").get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("audit_logs").get());
});

test("User profile: owner create/update works; cross-user & ghost fields fail", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const t0 = pastDate(10000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Alice Admin",
      email: "alice@example.com",
      preferredMode: "ADMIN",
      twoFactorEnabled: false,
      createdAt: t0,
      updatedAt: t0,
    })
  );

  // Cross-user read & write denied
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).update({ preferredMode: "MANAGED", updatedAt: pastDate(1000) })
  );

  // Owner partial update allowed
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      twoFactorEnabled: true,
      twoFactorPinHash: "abcd1234hash",
      twoFactorSalt: "salt1234",
      updatedAt: pastDate(1000),
    })
  );

  // Ghost field & immutable createdAt denied
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      isAdmin: true,
      updatedAt: pastDate(500),
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      createdAt: pastDate(500),
      updatedAt: pastDate(500),
    })
  );

  // Future timestamp rejected
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      displayName: "Future Alice",
      updatedAt: new Date(Date.now() + 120000),
    })
  );
});

test("Devices: valid telemetry create/update/list succeed; @DocumentId & bad bounds fail", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const t0 = pastDate(10000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("devices").doc("dev_pixel9").set({
      userId: ALICE_UID,
      deviceName: "Pixel 9 Pro",
      model: "Pixel 9 Pro",
      manufacturer: "Google",
      androidVersion: "15",
      sdkInt: 35,
      status: "ONLINE",
      paired: true,
      batteryPercent: 86,
      charging: true,
      batteryTempC: 31.2,
      storageAvailableMb: 94200,
      storageTotalMb: 128000,
      ramAvailableMb: 4820,
      ramTotalMb: 12288,
      networkType: "WIFI",
      networkDetail: "Wi-Fi Connected",
      locationConsent: false,
      cameraConsent: false,
      screenConsent: false,
      clipboardConsent: false,
      cameraActive: false,
      screenSharingActive: false,
      healthScore: 95,
      appVersion: "1.0",
      keyFingerprint: "A1B2C3D4E5F6",
      installedAppsCount: 42,
      installedAppsSummary: ["GuardLink", "Settings", "Chrome"],
      lastActiveAt: t0,
      createdAt: t0,
      updatedAt: t0,
    })
  );

  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("devices").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("devices").get());

  // Partial telemetry update succeeds
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("devices").doc("dev_pixel9").update({
      batteryPercent: 88,
      healthScore: 96,
      lastActiveAt: pastDate(1000),
      updatedAt: pastDate(1000),
    })
  );

  // Reject battery > 100
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("devices").doc("dev_pixel9").update({
      batteryPercent: 150,
      updatedAt: pastDate(500),
    })
  );

  // Reject forbidden redundant `id` key on create
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("devices").doc("dev_bad").set({
      id: "dev_bad",
      userId: ALICE_UID,
      deviceName: "Bad Device",
      model: "X",
      androidVersion: "14",
      status: "ONLINE",
      paired: true,
      batteryPercent: 50,
      charging: false,
      storageAvailableMb: 1000,
      storageTotalMb: 2000,
      ramAvailableMb: 1000,
      ramTotalMb: 2000,
      networkType: "WIFI",
      healthScore: 80,
      lastActiveAt: t0,
      createdAt: t0,
      updatedAt: t0,
    })
  );
});

test("Pairings, Commands, Files, Sessions enforce ownership and field allowlists", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const t0 = pastDate(8000);

  // Pairing create & approve
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("pairings").doc("pair_01").set({
      userId: ALICE_UID,
      code: "GL49X2",
      deviceName: "Office Tablet",
      deviceModel: "Galaxy Tab S9",
      status: "PENDING",
      requestedBy: "admin",
      createdAt: t0,
      updatedAt: t0,
    })
  );
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("pairings").doc("pair_01").update({
      status: "APPROVED",
      updatedAt: pastDate(1000),
    })
  );
  // Cannot mutate pairing code
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("pairings").doc("pair_01").update({
      code: "HACK99",
      updatedAt: pastDate(500),
    })
  );

  // Command create & execute
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("commands").doc("cmd_01").set({
      userId: ALICE_UID,
      targetDeviceId: "dev_pixel9",
      targetDeviceName: "Pixel 9 Pro",
      type: "CAMERA_REQUEST",
      payload: "BACK",
      encrypted: true,
      iv: "base64iv==",
      status: "AWAITING_CONSENT",
      requestedBy: "Alice Admin",
      requiresConsent: true,
      createdAt: t0,
      updatedAt: t0,
    })
  );
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("commands").doc("cmd_01").update({
      status: "EXECUTED",
      responseMessage: "User approved live preview",
      updatedAt: pastDate(1000),
    })
  );
  // Cannot tamper command payload after creation
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("commands").doc("cmd_01").update({
      payload: "TAMPERED",
      updatedAt: pastDate(500),
    })
  );

  // Shared file create & rename
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("files").doc("file_01").set({
      userId: ALICE_UID,
      deviceId: "dev_pixel9",
      name: "report.pdf",
      mimeType: "application/pdf",
      category: "DOCUMENT",
      sizeBytes: 24576,
      folderPath: "/Shared/Docs",
      sha256: "abc123",
      status: "SHARED",
      encrypted: false,
      createdAt: t0,
      updatedAt: t0,
    })
  );
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("files").doc("file_01").update({
      name: "report_final.pdf",
      status: "RENAMED",
      updatedAt: pastDate(1000),
    })
  );

  // Session create & stop
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("sessions").doc("sess_01").set({
      userId: ALICE_UID,
      deviceId: "dev_pixel9",
      kind: "SCREEN",
      cameraFacing: "NONE",
      state: "REQUESTED",
      encryptionTag: "AES-256-GCM",
      recording: false,
      createdAt: t0,
      updatedAt: t0,
    })
  );
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("sessions").doc("sess_01").get());
});

test("Audit logs are strictly append-only and cannot be modified or deleted", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const t0 = pastDate(5000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("audit_logs").doc("log_01").set({
      userId: ALICE_UID,
      deviceId: "dev_pixel9",
      deviceName: "Pixel 9 Pro",
      action: "PAIRING_APPROVED",
      actor: "Alice Admin",
      severity: "INFO",
      details: "Device paired after explicit user confirmation",
      encrypted: false,
      createdAt: t0,
    })
  );

  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("audit_logs").get());
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("audit_logs").doc("log_01").update({
      action: "TAMPERED",
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("audit_logs").doc("log_01").delete()
  );
});
