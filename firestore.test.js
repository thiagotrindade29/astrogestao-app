const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");
const firebase = require("firebase/compat/app");
require("firebase/compat/firestore");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_uid_001";
const BOB_UID = "bob_uid_002";
const CHARLIE_UID = "charlie_uid_003";
const HOUSEHOLD_ID = "hh_alice_family_001";
const INVITE_CODE = "ASTRO7K9";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function pastDate(msAgo = 5000) {
  return new Date(Date.now() - msAgo);
}

function futureDate(msAhead = 60000) {
  return new Date(Date.now() + msAhead);
}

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

async function seedUserProfile(uid, name) {
  const ts = pastDate(20000);
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("users").doc(uid).set({
      uid,
      displayName: name,
      email: `${name.toLowerCase()}@example.com`,
      activeHouseholdId: `hh_${uid}`,
      createdAt: ts,
      updatedAt: ts,
    });
  });
}

// Mirrors FirestoreAstroRepository.joinHouseholdByInviteCode
function joinBatch(db, uid, inviteCode) {
  const batch = db.batch();
  batch.update(db.collection("users").doc(uid), {
    joinInviteCode: inviteCode,
    updatedAt: pastDate(1000),
  });
  batch.update(db.collection("households").doc(HOUSEHOLD_ID), {
    memberUids: firebase.firestore.FieldValue.arrayUnion(uid),
    updatedAt: pastDate(1000),
  });
  return batch.commit();
}

async function seedAliceHouseholdWithData() {
  const ts = pastDate(20000);
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(ALICE_UID).set({
      uid: ALICE_UID,
      displayName: "Alice",
      email: "alice@example.com",
      activeHouseholdId: HOUSEHOLD_ID,
      createdAt: ts,
      updatedAt: ts,
    });
    await db.collection("households").doc(HOUSEHOLD_ID).set({
      ownerUid: ALICE_UID,
      name: "Casa da Alice",
      inviteCode: INVITE_CODE,
      memberUids: [ALICE_UID],
      nextProductSeq: 2,
      createdAt: ts,
      updatedAt: ts,
    });
    await db.collection("householdInvites").doc(INVITE_CODE).set({
      householdId: HOUSEHOLD_ID,
      householdName: "Casa da Alice",
      ownerUid: ALICE_UID,
      createdAt: ts,
      updatedAt: ts,
    });
    await db.collection("households").doc(HOUSEHOLD_ID).collection("members").doc(ALICE_UID).set({
      householdId: HOUSEHOLD_ID,
      memberUids: [ALICE_UID],
      uid: ALICE_UID,
      localId: 1001,
      name: "Alice",
      email: "alice@example.com",
      role: "Administrador",
      createdAtMillis: 1700000000000,
      createdAt: ts,
      updatedAt: ts,
    });
    await db.collection("households").doc(HOUSEHOLD_ID).collection("categories").doc("10").set({
      householdId: HOUSEHOLD_ID,
      memberUids: [ALICE_UID],
      localId: 10,
      name: "Despensa",
      colorHex: 0xff5b3df5,
      sectorNote: "Armários secos",
      createdAt: ts,
      updatedAt: ts,
    });
    await db.collection("households").doc(HOUSEHOLD_ID).collection("products").doc("100").set({
      householdId: HOUSEHOLD_ID,
      memberUids: [ALICE_UID],
      localId: 100,
      uniqueCode: "AST-0001",
      code: "7891000100103",
      name: "Arroz 5kg",
      categoryId: 10,
      unit: "un",
      quantity: 2.0,
      minStock: 1.0,
      unitPrice: 24.9,
      notes: "",
      updatedAtMillis: 1700000000000,
      createdAt: ts,
      updatedAt: ts,
    });
    await db.collection("appConfig").doc("android").set({
      latestVersionName: "1.2.0",
      minSupportedVersionName: "1.0.0",
      releaseNotes: "Melhorias no estoque e notificações",
      downloadUrl: "https://example.com/releases/v1.2.0",
      updatedAt: ts,
    });
  });
}

test("Unauthenticated users: denied on all collections", async () => {
  await seedAliceHouseholdWithData();
  const unauthDb = testEnv.unauthenticatedContext().firestore();

  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(unauthDb.collection("appConfig").doc("android").get());
  await assertFails(unauthDb.collection("households").doc(HOUSEHOLD_ID).get());
  await assertFails(unauthDb.collection("householdInvites").doc(INVITE_CODE).get());
  await assertFails(
    unauthDb
      .collection("households")
      .doc(HOUSEHOLD_ID)
      .collection("products")
      .where("memberUids", "array-contains", ALICE_UID)
      .get()
  );
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).set({
      uid: ALICE_UID,
      displayName: "Hacker",
      email: "hacker@example.com",
      activeHouseholdId: HOUSEHOLD_ID,
      createdAt: pastDate(),
      updatedAt: pastDate(),
    })
  );
});

test("User profiles: strict PII isolation and immutable uid/createdAt", async () => {
  await seedAliceHouseholdWithData();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const ts = pastDate();

  // Owner read & partial update succeed
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).get());
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      displayName: "Alice Silva",
      updatedAt: pastDate(1000),
    })
  );

  // Bob cannot read or write Alice's private user profile
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).update({
      displayName: "Pwned",
      updatedAt: pastDate(1000),
    })
  );

  // Alice cannot mutate immutable uid or createdAt or inject ghost field
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      uid: BOB_UID,
      updatedAt: pastDate(1000),
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      createdAt: pastDate(500),
      updatedAt: pastDate(500),
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      isAdmin: true,
      updatedAt: pastDate(500),
    })
  );

  // Bob can create his own valid profile, but not with future timestamp
  await assertFails(
    bobDb.collection("users").doc(BOB_UID).set({
      uid: BOB_UID,
      displayName: "Bob",
      email: "bob@example.com",
      activeHouseholdId: "hh_bob_001",
      createdAt: futureDate(),
      updatedAt: ts,
    })
  );
  await assertSucceeds(
    bobDb.collection("users").doc(BOB_UID).set({
      uid: BOB_UID,
      displayName: "Bob",
      email: "bob@example.com",
      activeHouseholdId: "hh_bob_001",
      createdAt: ts,
      updatedAt: ts,
    })
  );
});

test("Households & subcollections: cross-user isolation + Kotlin query filter enforcement", async () => {
  await seedAliceHouseholdWithData();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const charlieDb = testEnv.authenticatedContext(CHARLIE_UID).firestore();

  // Filtered Kotlin queries succeed for Alice
  await assertSucceeds(
    aliceDb
      .collection("households")
      .doc(HOUSEHOLD_ID)
      .collection("products")
      .where("memberUids", "array-contains", ALICE_UID)
      .get()
  );
  await assertSucceeds(
    aliceDb
      .collection("households")
      .doc(HOUSEHOLD_ID)
      .collection("categories")
      .where("memberUids", "array-contains", ALICE_UID)
      .get()
  );

  // Membership is checked against the household document, so unfiltered queries work for members
  await assertSucceeds(
    aliceDb.collection("households").doc(HOUSEHOLD_ID).collection("products").get()
  );
  await assertFails(aliceDb.collection("householdInvites").get());

  // Non-member Charlie cannot read/query/write Alice's household or products
  await assertFails(charlieDb.collection("households").doc(HOUSEHOLD_ID).get());
  await assertFails(
    charlieDb.collection("households").doc(HOUSEHOLD_ID).collection("products").doc("100").get()
  );
  await assertFails(
    charlieDb
      .collection("households")
      .doc(HOUSEHOLD_ID)
      .collection("products")
      .where("memberUids", "array-contains", ALICE_UID)
      .get()
  );
  await assertFails(
    charlieDb
      .collection("households")
      .doc(HOUSEHOLD_ID)
      .collection("products")
      .doc("101")
      .set({
        householdId: HOUSEHOLD_ID,
        memberUids: [CHARLIE_UID],
        localId: 101,
        uniqueCode: "AST-0002",
        code: "",
        name: "Injected",
        unit: "un",
        quantity: 1.0,
        minStock: 1.0,
        unitPrice: 5.0,
        notes: "",
        updatedAtMillis: 1700000000000,
        createdAt: pastDate(),
        updatedAt: pastDate(),
      })
  );
});

test("Kotlin-mirrored creates & partial updates succeed and reject shadow/invalid payloads", async () => {
  await seedAliceHouseholdWithData();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const ts = pastDate();

  // Valid create for Product, Alias, Movement, MarketCheckout (no "id" key, optional nulls omitted)
  await assertSucceeds(
    aliceDb.collection("households").doc(HOUSEHOLD_ID).collection("products").doc("102").set({
      householdId: HOUSEHOLD_ID,
      memberUids: [ALICE_UID],
      localId: 102,
      uniqueCode: "AST-0002",
      code: "7891000200202",
      name: "Café 500g",
      unit: "un",
      quantity: 3.0,
      minStock: 1.0,
      unitPrice: 18.5,
      notes: "",
      updatedAtMillis: 1700000001000,
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Reject extra @DocumentId "id" key or negative quantity or shadow ghost field
  await assertFails(
    aliceDb.collection("households").doc(HOUSEHOLD_ID).collection("products").doc("103").set({
      id: "103",
      householdId: HOUSEHOLD_ID,
      memberUids: [ALICE_UID],
      localId: 103,
      uniqueCode: "AST-0003",
      code: "",
      name: "Leite",
      unit: "un",
      quantity: 1.0,
      minStock: 1.0,
      unitPrice: 5.0,
      notes: "",
      updatedAtMillis: 1700000001000,
      createdAt: ts,
      updatedAt: ts,
    })
  );
  await assertFails(
    aliceDb.collection("households").doc(HOUSEHOLD_ID).collection("products").doc("104").set({
      householdId: HOUSEHOLD_ID,
      memberUids: [ALICE_UID],
      localId: 104,
      uniqueCode: "AST-0004",
      code: "",
      name: "Negativo",
      unit: "un",
      quantity: -1.0,
      minStock: 1.0,
      unitPrice: 5.0,
      notes: "",
      updatedAtMillis: 1700000001000,
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Partial update on product succeeds (including clearing optional nullable fields to null); shadow ghost field or localId change fails
  await assertSucceeds(
    aliceDb.collection("households").doc(HOUSEHOLD_ID).collection("products").doc("102").update({
      quantity: 4.0,
      unitPrice: 19.0,
      lastPaidPrice: 18.5,
      updatedAtMillis: 1700000002000,
      updatedAt: pastDate(1000),
    })
  );
  await assertSucceeds(
    aliceDb.collection("households").doc(HOUSEHOLD_ID).collection("products").doc("102").update({
      categoryId: null,
      lastPaidPrice: null,
      expiryDateMillis: null,
      updatedAtMillis: 1700000002500,
      updatedAt: pastDate(900),
    })
  );
  await assertFails(
    aliceDb.collection("households").doc(HOUSEHOLD_ID).collection("products").doc("102").update({
      quantity: 5.0,
      isVerified: true,
      updatedAt: pastDate(1000),
    })
  );
  await assertFails(
    aliceDb.collection("households").doc(HOUSEHOLD_ID).collection("products").doc("102").update({
      localId: 999,
      updatedAt: pastDate(1000),
    })
  );

  // Alias, Movement, MarketCheckout creates
  await assertSucceeds(
    aliceDb.collection("households").doc(HOUSEHOLD_ID).collection("productAliases").doc("201").set({
      householdId: HOUSEHOLD_ID,
      memberUids: [ALICE_UID],
      localId: 201,
      productId: 102,
      externalCode: "INT-CAF-99",
      marketName: "Angeloni",
      createdAtMillis: 1700000002000,
      createdAt: ts,
      updatedAt: ts,
    })
  );
  await assertSucceeds(
    aliceDb.collection("households").doc(HOUSEHOLD_ID).collection("stockMovements").doc("301").set({
      householdId: HOUSEHOLD_ID,
      memberUids: [ALICE_UID],
      localId: 301,
      productId: 102,
      productNameSnapshot: "Café 500g",
      productUnitSnapshot: "un",
      type: "ENTRADA",
      quantityDelta: 1.0,
      previousBalance: 3.0,
      newBalance: 4.0,
      unitPrice: 19.0,
      totalValue: 19.0,
      reason: "Compra semanal",
      authorName: "Alice",
      timestampMillis: 1700000002000,
      createdAt: ts,
      updatedAt: ts,
    })
  );
  await assertSucceeds(
    aliceDb.collection("households").doc(HOUSEHOLD_ID).collection("marketCheckouts").doc("401").set({
      householdId: HOUSEHOLD_ID,
      memberUids: [ALICE_UID],
      localId: 401,
      storeName: "Angeloni",
      notes: "Compra mensal",
      totalAmount: 19.0,
      itemCount: 1,
      savedToStock: true,
      authorName: "Alice",
      nfceAccessKey: "",
      nfceUrl: "",
      itemsSummaryJson: '[{"u":"AST-0002","n":"Café 500g","un":"un","q":1,"p":19.0}]',
      timestampMillis: 1700000002000,
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Retroactive NFC-e linkage on an existing checkout succeeds for household member
  await assertSucceeds(
    aliceDb.collection("households").doc(HOUSEHOLD_ID).collection("marketCheckouts").doc("401").update({
      nfceAccessKey: "42261144907858000112650010000123451000123456",
      nfceUrl: "https://sat.sef.sc.gov.br/nfce/consulta?p=42261144907858000112650010000123451000123456",
      updatedAt: pastDate(900),
    })
  );

  // Reject invalid nfceAccessKey format or unauthorized totalAmount tampering on checkout update
  await assertFails(
    aliceDb.collection("households").doc(HOUSEHOLD_ID).collection("marketCheckouts").doc("401").update({
      nfceAccessKey: "12345-INVALID",
      updatedAt: pastDate(800),
    })
  );
  await assertFails(
    aliceDb.collection("households").doc(HOUSEHOLD_ID).collection("marketCheckouts").doc("401").update({
      totalAmount: 1.0,
      updatedAt: pastDate(800),
    })
  );

  // Category singleConsumption create, partial update, and invalid type rejection
  await assertSucceeds(
    aliceDb.collection("households").doc(HOUSEHOLD_ID).collection("categories").doc("11").set({
      householdId: HOUSEHOLD_ID,
      memberUids: [ALICE_UID],
      localId: 11,
      name: "Consumo Único",
      colorHex: 0xffdb2777,
      sectorNote: "Lanches consumidos na hora",
      singleConsumption: true,
      createdAt: ts,
      updatedAt: ts,
    })
  );
  await assertSucceeds(
    aliceDb.collection("households").doc(HOUSEHOLD_ID).collection("categories").doc("10").update({
      singleConsumption: true,
      updatedAt: pastDate(1000),
    })
  );
  await assertFails(
    aliceDb.collection("households").doc(HOUSEHOLD_ID).collection("categories").doc("12").set({
      householdId: HOUSEHOLD_ID,
      memberUids: [ALICE_UID],
      localId: 12,
      name: "Inválida",
      colorHex: 0xffdb2777,
      sectorNote: "",
      singleConsumption: "sim",
      createdAt: ts,
      updatedAt: ts,
    })
  );
});

test("Family sharing: Bob looks up invite code, joins household, receives synced access, and can leave", async () => {
  await seedAliceHouseholdWithData();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const charlieDb = testEnv.authenticatedContext(CHARLIE_UID).firestore();

  // Bob looks up exact invite code (allowed); cannot list invites (denied)
  const inviteSnap = await assertSucceeds(
    bobDb.collection("householdInvites").doc(INVITE_CODE).get()
  );
  if (inviteSnap.data().householdId !== HOUSEHOLD_ID) {
    throw new Error("Invite householdId mismatch");
  }

  await seedUserProfile(BOB_UID, "Bob");

  // Joining without proving the invite code in the same batch is denied
  await assertFails(
    bobDb.collection("households").doc(HOUSEHOLD_ID).update({
      memberUids: [ALICE_UID, BOB_UID],
      updatedAt: pastDate(1000),
    })
  );

  // Bob joins Alice's household: profile joinInviteCode + memberUids in one batch
  await assertSucceeds(joinBatch(bobDb, BOB_UID, INVITE_CODE));

  // Charlie cannot force-add Bob or hijack memberUids
  await assertFails(
    charlieDb.collection("households").doc(HOUSEHOLD_ID).update({
      memberUids: [ALICE_UID, BOB_UID, CHARLIE_UID, "extra_uid"],
      updatedAt: pastDate(500),
    })
  );

  // Bob registers himself in members subcollection
  await assertSucceeds(
    bobDb.collection("households").doc(HOUSEHOLD_ID).collection("members").doc(BOB_UID).set({
      householdId: HOUSEHOLD_ID,
      memberUids: [ALICE_UID, BOB_UID],
      uid: BOB_UID,
      localId: 1002,
      name: "Bob",
      email: "bob@example.com",
      role: "Morador",
      createdAtMillis: 1700000003000,
      createdAt: pastDate(500),
      updatedAt: pastDate(500),
    })
  );

  // Bob sees Alice's existing product right away, without waiting for a memberUids sync
  const bobProducts = await assertSucceeds(
    bobDb.collection("households").doc(HOUSEHOLD_ID).collection("products").get()
  );
  if (bobProducts.size !== 1) {
    throw new Error(`Expected 1 product for Bob, got ${bobProducts.size}`);
  }

  // Bob cannot remove Alice (owner), but Bob can leave the household
  await assertFails(
    bobDb.collection("households").doc(HOUSEHOLD_ID).update({
      memberUids: [BOB_UID],
      updatedAt: pastDate(200),
    })
  );
  await assertSucceeds(
    bobDb.collection("households").doc(HOUSEHOLD_ID).update({
      memberUids: [ALICE_UID],
      updatedAt: pastDate(200),
    })
  );
});

test("Membership: outsiders cannot join without the code, removed members lose access and cannot rejoin", async () => {
  await seedAliceHouseholdWithData();
  await seedUserProfile(BOB_UID, "Bob");
  await seedUserProfile(CHARLIE_UID, "Charlie");
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const charlieDb = testEnv.authenticatedContext(CHARLIE_UID).firestore();
  const hhRef = (db) => db.collection("households").doc(HOUSEHOLD_ID);
  const productRef = (db) => hhRef(db).collection("products").doc("100");

  // Charlie knows the household ID but not the code: arrayUnion alone is denied
  await assertFails(
    hhRef(charlieDb).update({
      memberUids: firebase.firestore.FieldValue.arrayUnion(CHARLIE_UID),
      updatedAt: pastDate(1000),
    })
  );
  // A guessed code that is valid in format but wrong is denied
  await assertFails(joinBatch(charlieDb, CHARLIE_UID, "ZZZZ9999"));

  // Bob joins with the real code
  await assertSucceeds(joinBatch(bobDb, BOB_UID, INVITE_CODE));
  await assertSucceeds(productRef(bobDb).get());

  // Alice removes Bob; product docs still list only Alice, nothing else is synced
  await assertSucceeds(
    hhRef(aliceDb).update({
      memberUids: firebase.firestore.FieldValue.arrayRemove(BOB_UID),
      updatedAt: pastDate(500),
    })
  );

  // Even with a stale memberUids containing Bob, he loses read/write/delete access
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await productRef(ctx.firestore()).update({ memberUids: [ALICE_UID, BOB_UID] });
  });
  await assertFails(productRef(bobDb).get());
  await assertFails(hhRef(bobDb).collection("products").get());
  await assertFails(productRef(bobDb).delete());

  // Alice rotates the invite code (what the app does after removing a member)
  const NEW_CODE = "NEWC0DE2";
  const rotate = aliceDb.batch();
  rotate.delete(aliceDb.collection("householdInvites").doc(INVITE_CODE));
  rotate.set(aliceDb.collection("householdInvites").doc(NEW_CODE), {
    householdId: HOUSEHOLD_ID,
    householdName: "Casa da Alice",
    ownerUid: ALICE_UID,
    createdAt: pastDate(300),
    updatedAt: pastDate(300),
  });
  rotate.update(hhRef(aliceDb), { inviteCode: NEW_CODE, updatedAt: pastDate(300) });
  await assertSucceeds(rotate.commit());

  // Bob cannot rejoin with the old code
  await assertFails(joinBatch(bobDb, BOB_UID, INVITE_CODE));
  await assertFails(
    hhRef(bobDb).update({
      memberUids: firebase.firestore.FieldValue.arrayUnion(BOB_UID),
      updatedAt: pastDate(100),
    })
  );
});

test("Account deletion: owner hands the household to the oldest remaining member", async () => {
  await seedAliceHouseholdWithData();
  await seedUserProfile(BOB_UID, "Bob");
  await seedUserProfile(CHARLIE_UID, "Charlie");
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const charlieDb = testEnv.authenticatedContext(CHARLIE_UID).firestore();
  const hhRef = (db) => db.collection("households").doc(HOUSEHOLD_ID);
  const memberRef = (db, uid) => hhRef(db).collection("members").doc(uid);

  await assertSucceeds(joinBatch(bobDb, BOB_UID, INVITE_CODE));
  await assertSucceeds(
    memberRef(bobDb, BOB_UID).set({
      householdId: HOUSEHOLD_ID,
      memberUids: [ALICE_UID, BOB_UID],
      uid: BOB_UID,
      localId: 1002,
      name: "Bob",
      email: "bob@example.com",
      role: "Morador",
      createdAtMillis: 1700000000500,
      createdAt: pastDate(900),
      updatedAt: pastDate(900),
    })
  );

  // A member cannot take ownership while the owner stays
  await assertFails(
    hhRef(bobDb).update({ ownerUid: BOB_UID, updatedAt: pastDate(800) })
  );
  // The owner cannot hand the household to someone outside it
  await assertFails(
    hhRef(aliceDb).update({
      ownerUid: CHARLIE_UID,
      memberUids: [BOB_UID],
      updatedAt: pastDate(800),
    })
  );
  // The owner cannot transfer and stay in the household
  await assertFails(
    hhRef(aliceDb).update({
      ownerUid: BOB_UID,
      memberUids: [ALICE_UID, BOB_UID],
      updatedAt: pastDate(800),
    })
  );

  // Mirrors deleteCurrentUserAccountAndData for an owner with other members
  const leave = aliceDb.batch();
  leave.update(hhRef(aliceDb).collection("products").doc("100"), {
    memberUids: [BOB_UID],
    updatedAt: pastDate(700),
  });
  leave.update(memberRef(aliceDb, BOB_UID), {
    memberUids: [BOB_UID],
    role: "Administrador",
    updatedAt: pastDate(700),
  });
  leave.delete(memberRef(aliceDb, ALICE_UID));
  leave.update(hhRef(aliceDb), {
    ownerUid: BOB_UID,
    memberUids: [BOB_UID],
    updatedAt: pastDate(700),
  });
  await assertSucceeds(leave.commit());

  // Bob keeps the data; Alice lost access
  await assertSucceeds(hhRef(bobDb).collection("products").doc("100").get());
  await assertFails(hhRef(aliceDb).collection("products").doc("100").get());

  // The new owner can rotate the invite left behind with Alice's ownerUid
  const NEW_CODE = "B0BC0DE3";
  const rotate = bobDb.batch();
  rotate.delete(bobDb.collection("householdInvites").doc(INVITE_CODE));
  rotate.set(bobDb.collection("householdInvites").doc(NEW_CODE), {
    householdId: HOUSEHOLD_ID,
    householdName: "Casa da Alice",
    ownerUid: BOB_UID,
    createdAt: pastDate(300),
    updatedAt: pastDate(300),
  });
  rotate.update(hhRef(bobDb), { inviteCode: NEW_CODE, updatedAt: pastDate(300) });
  await assertSucceeds(rotate.commit());

  // Someone who is not the owner still cannot delete an invite
  await assertFails(charlieDb.collection("householdInvites").doc(NEW_CODE).delete());
});

test("Household creation: house, invite, member, categories and profile commit in one batch", async () => {
  await seedAliceHouseholdWithData();
  const charlieDb = testEnv.authenticatedContext(CHARLIE_UID).firestore();
  const NEW_HH = "hh_charlie_new_001";
  const NEW_CODE = "CHARL1E9";
  const ts = pastDate(500);

  // Mirrors createHouseholdInternal for a first login (profile does not exist yet)
  const createBatch = (db, hhId, code) => {
    const batch = db.batch();
    const hhRef = db.collection("households").doc(hhId);
    batch.set(hhRef, {
      ownerUid: CHARLIE_UID,
      name: "Casa do Charlie",
      inviteCode: code,
      memberUids: [CHARLIE_UID],
      nextProductSeq: 1,
      createdAt: ts,
      updatedAt: ts,
    });
    batch.set(db.collection("householdInvites").doc(code), {
      householdId: hhId,
      householdName: "Casa do Charlie",
      ownerUid: CHARLIE_UID,
      createdAt: ts,
      updatedAt: ts,
    });
    batch.set(hhRef.collection("members").doc(CHARLIE_UID), {
      householdId: hhId,
      memberUids: [CHARLIE_UID],
      uid: CHARLIE_UID,
      localId: 5001,
      name: "Charlie",
      email: "charlie@example.com",
      role: "Administrador",
      createdAtMillis: 1700000000000,
      createdAt: ts,
      updatedAt: ts,
    });
    batch.set(hhRef.collection("categories").doc("5002"), {
      householdId: hhId,
      memberUids: [CHARLIE_UID],
      localId: 5002,
      name: "Despensa",
      colorHex: 0xff5b3df5,
      sectorNote: "Armários secos e grãos",
      singleConsumption: false,
      createdAt: ts,
      updatedAt: ts,
    });
    batch.set(db.collection("users").doc(CHARLIE_UID), {
      uid: CHARLIE_UID,
      displayName: "Charlie",
      email: "charlie@example.com",
      activeHouseholdId: hhId,
      createdAt: ts,
      updatedAt: ts,
    });
    return batch.commit();
  };

  await assertSucceeds(createBatch(charlieDb, NEW_HH, NEW_CODE));
  await assertSucceeds(
    charlieDb.collection("households").doc(NEW_HH).collection("categories").doc("5002").get()
  );

  // A stranger still cannot register as member of Alice's household, even in a batch
  const intrude = charlieDb.batch();
  intrude.set(
    charlieDb.collection("households").doc(HOUSEHOLD_ID).collection("members").doc(CHARLIE_UID),
    {
      householdId: HOUSEHOLD_ID,
      memberUids: [ALICE_UID, CHARLIE_UID],
      uid: CHARLIE_UID,
      localId: 5003,
      name: "Charlie",
      email: "charlie@example.com",
      role: "Morador",
      createdAtMillis: 1700000000000,
      createdAt: ts,
      updatedAt: ts,
    }
  );
  await assertFails(intrude.commit());

  // Nor create an invite pointing at Alice's household
  await assertFails(
    charlieDb.collection("householdInvites").doc("FAKEC0DE").set({
      householdId: HOUSEHOLD_ID,
      householdName: "Casa da Alice",
      ownerUid: CHARLIE_UID,
      createdAt: ts,
      updatedAt: ts,
    })
  );
});

test("Stock: concurrent increments from two members are both kept", async () => {
  await seedAliceHouseholdWithData();
  await seedUserProfile(BOB_UID, "Bob");
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  await assertSucceeds(joinBatch(bobDb, BOB_UID, INVITE_CODE));

  const productRef = (db) =>
    db.collection("households").doc(HOUSEHOLD_ID).collection("products").doc("100");
  const increment = (db, amount) =>
    productRef(db).update({
      quantity: firebase.firestore.FieldValue.increment(amount),
      updatedAtMillis: 1700000001000,
      updatedAt: pastDate(500),
    });

  // Mirrors queueIncomingStockOps: both checkouts start from the same screen (quantity 2)
  await Promise.all([
    assertSucceeds(increment(aliceDb, 1)),
    assertSucceeds(increment(bobDb, 3)),
  ]);

  const snap = await assertSucceeds(productRef(aliceDb).get());
  if (snap.data().quantity !== 6) {
    throw new Error(`Expected quantity 6 (2 + 1 + 3), got ${snap.data().quantity}`);
  }
});

test("App version config: signed-in users can read appConfig/android, but list and client writes are denied", async () => {
  await seedAliceHouseholdWithData();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();

  const snap = await assertSucceeds(aliceDb.collection("appConfig").doc("android").get());
  if (snap.data().latestVersionName !== "1.2.0") {
    throw new Error("Expected latestVersionName 1.2.0");
  }

  await assertFails(aliceDb.collection("appConfig").doc("other").get());
  await assertFails(aliceDb.collection("appConfig").get());
  await assertFails(
    aliceDb.collection("appConfig").doc("android").set({
      latestVersionName: "9.9.9",
    })
  );
});

// Item 1.4 da auditoria: papel, histórico de movimentações e contador de códigos.
function movementDoc(localId, productId, memberUids) {
  return {
    householdId: HOUSEHOLD_ID,
    memberUids,
    localId,
    productId,
    productNameSnapshot: "Arroz 5kg",
    productUnitSnapshot: "un",
    type: "ENTRADA",
    quantityDelta: 1.0,
    previousBalance: 1.0,
    newBalance: 2.0,
    unitPrice: 24.9,
    totalValue: 24.9,
    reason: "Compra",
    authorName: "Alice",
    timestampMillis: 1700000000000,
    createdAt: pastDate(20000),
    updatedAt: pastDate(20000),
  };
}

test("Morador não se promove, não apaga histórico solto e não volta o contador", async () => {
  await seedAliceHouseholdWithData();
  await seedUserProfile(BOB_UID, "Bob");
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  await assertSucceeds(joinBatch(bobDb, BOB_UID, INVITE_CODE));
  const members = [ALICE_UID, BOB_UID];
  const hh = (db) => db.collection("households").doc(HOUSEHOLD_ID);

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    const h = db.collection("households").doc(HOUSEHOLD_ID);
    await h.update({ memberUids: members, nextProductSeq: 50 });
    await h.collection("stockMovements").doc("900").set(movementDoc(900, 100, members));
    await h.collection("stockMovements").doc("901").set(movementDoc(901, 100, members));
    await h.collection("stockMovements").doc("902").set(movementDoc(902, 100, members));
  });

  const bobMember = (role) => ({
    householdId: HOUSEHOLD_ID,
    memberUids: members,
    uid: BOB_UID,
    localId: 2002,
    name: "Bob",
    email: "bob@example.com",
    role,
    createdAtMillis: 1700000000000,
    createdAt: pastDate(1000),
    updatedAt: pastDate(1000),
  });

  // (a) Papel: Bob entra como Morador, não como Administrador
  await assertFails(hh(bobDb).collection("members").doc(BOB_UID).set(bobMember("Administrador")));
  // nem cria documento de membro com a conta de outra pessoa
  await assertFails(
    hh(bobDb).collection("members").doc(CHARLIE_UID).set({ ...bobMember("Morador"), uid: CHARLIE_UID })
  );
  await assertSucceeds(hh(bobDb).collection("members").doc(BOB_UID).set(bobMember("Morador")));
  // nem se promove depois
  await assertFails(
    hh(bobDb).collection("members").doc(BOB_UID).update({ role: "Administrador", updatedAt: pastDate(500) })
  );
  // nem rebaixa a dona
  await assertFails(
    hh(bobDb).collection("members").doc(ALICE_UID).update({ role: "Morador", updatedAt: pastDate(500) })
  );
  // Operador sem conta pode ter qualquer rótulo
  await assertSucceeds(
    hh(bobDb).collection("members").doc("op_1").set({ ...bobMember("Administrador"), uid: "", name: "Diarista" })
  );
  // A dona troca papéis
  await assertSucceeds(
    hh(aliceDb).collection("members").doc(BOB_UID).update({ role: "Administrador", updatedAt: pastDate(500) })
  );

  // (b) Histórico: Bob não apaga movimentação de produto que continua existindo
  await assertFails(hh(bobDb).collection("stockMovements").doc("900").delete());
  // mas apaga junto com o produto, no mesmo lote (deleteProduct da versão 1.1.1)
  const removeProduct = bobDb.batch();
  removeProduct.delete(hh(bobDb).collection("products").doc("100"));
  removeProduct.delete(hh(bobDb).collection("stockMovements").doc("900"));
  removeProduct.delete(hh(bobDb).collection("stockMovements").doc("901"));
  await assertSucceeds(removeProduct.commit());
  // Depois que o produto sumiu, a movimentação que sobrou só sai pela dona
  await assertFails(hh(bobDb).collection("stockMovements").doc("902").delete());
  await assertSucceeds(hh(aliceDb).collection("stockMovements").doc("902").delete());

  // (c) Contador: Bob avança em passos limitados, não volta nem salta para o fim
  await assertFails(hh(bobDb).update({ nextProductSeq: 10, updatedAt: pastDate(400) }));
  await assertFails(hh(bobDb).update({ nextProductSeq: 10000000, updatedAt: pastDate(400) }));
  await assertSucceeds(hh(bobDb).update({ nextProductSeq: 60, updatedAt: pastDate(400) }));
  // nem troca o código de convite
  await assertFails(hh(bobDb).update({ inviteCode: "BOBC0DE9", updatedAt: pastDate(300) }));
  // A dona pode voltar o contador (restauração de backup)
  await assertSucceeds(hh(aliceDb).update({ nextProductSeq: 7, updatedAt: pastDate(200) }));
});
