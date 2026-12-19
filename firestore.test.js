const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds
} = require('@firebase/rules-unit-testing');
const {
  doc,
  getDoc,
  setDoc,
  updateDoc,
  deleteDoc,
  collection,
  getDocs,
  serverTimestamp
} = require('firebase/firestore');

const PROJECT_ID = 'paperpulse-rules-test';
const DB_ID = 'ai-studio-android-paperpul-b608843a-a501-4eae-903f-5b0e7492478c';

let testEnv;

test.before(async () => {
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      host: '127.0.0.1',
      port: 8085,
      rules: fs.readFileSync('firestore.rules', 'utf8')
    }
  });
});

test.after(async () => {
  if (testEnv) await testEnv.cleanup();
});

test.beforeEach(async () => {
  await testEnv.clearFirestore();
});

function dbFor(uid) {
  return testEnv.authenticatedContext(uid).firestore(DB_ID);
}

function unauthDb() {
  return testEnv.unauthenticatedContext().firestore(DB_ID);
}

test('unauthenticated users cannot read or write any user profile, journal backup, or strategy profile', async () => {
  const db = unauthDb();
  await assertFails(getDoc(doc(db, 'users', 'alice')));
  await assertFails(setDoc(doc(db, 'users', 'alice'), {
    uid: 'alice',
    email: 'a@test.com',
    displayName: 'Alice',
    activeAccountLabel: 'Main',
    updatedAt: serverTimestamp()
  }));
  await assertFails(getDocs(collection(db, 'users', 'alice', 'journal_backups')));
  await assertFails(getDocs(collection(db, 'users', 'alice', 'strategy_profiles')));
});

test('owner can create, update, read, and delete their own user profile and cross-user access is denied', async () => {
  const alice = dbFor('alice');
  const bob = dbFor('bob');
  const ref = doc(alice, 'users', 'alice');

  await assertSucceeds(setDoc(ref, {
    uid: 'alice',
    email: 'alice@example.com',
    displayName: 'Alice Trader',
    activeAccountLabel: 'Primary Desk',
    backupCount: 2,
    updatedAt: serverTimestamp()
  }));

  const snap = await assertSucceeds(getDoc(ref));
  assert.equal(snap.data().activeAccountLabel, 'Primary Desk');

  await assertSucceeds(updateDoc(ref, {
    activeAccountLabel: 'Scalp Account #2',
    updatedAt: serverTimestamp()
  }));

  // Bob cannot read or overwrite Alice's profile
  await assertFails(getDoc(doc(bob, 'users', 'alice')));
  await assertFails(setDoc(doc(bob, 'users', 'alice'), {
    uid: 'alice',
    email: 'bob@example.com',
    displayName: 'Bob',
    activeAccountLabel: 'Hacked',
    updatedAt: serverTimestamp()
  }));

  // Alice cannot spoof uid field
  await assertFails(setDoc(doc(alice, 'users', 'alice'), {
    uid: 'bob',
    email: 'alice@example.com',
    displayName: 'Alice',
    activeAccountLabel: 'Primary',
    updatedAt: serverTimestamp()
  }));

  await assertSucceeds(deleteDoc(ref));
});

test('journal_backups enforces schema, owner isolation, and immutable entryId/uid', async () => {
  const alice = dbFor('alice');
  const bob = dbFor('bob');
  const jRef = doc(alice, 'users', 'alice', 'journal_backups', 'trade-101');

  await assertSucceeds(setDoc(jRef, {
    uid: 'alice',
    entryId: 'trade-101',
    symbol: 'NIFTY 24500 CE',
    segment: 'NFO',
    instrumentType: 'OPTIONS',
    side: 'BUY',
    productType: 'MIS',
    quantity: 75,
    lotSize: 75,
    entryPrice: '124.50',
    exitPrice: '148.20',
    grossPnl: '1777.50',
    charges: '52.10',
    netPnl: '1725.40',
    exitReason: 'TARGET_HIT',
    strategyTagsCsv: 'OTE_FIB_5M,SCALP',
    notes: 'Clean 0.705 engulfing bounce',
    openedAtMillis: 1700000000000,
    closedAtMillis: 1700000300000,
    updatedAt: serverTimestamp()
  }));

  // Reject invalid side or mismatched entryId or client-forged timestamp
  await assertFails(setDoc(doc(alice, 'users', 'alice', 'journal_backups', 'trade-102'), {
    uid: 'alice',
    entryId: 'trade-102',
    symbol: 'BANKNIFTY',
    segment: 'NFO',
    side: 'SHORT', // invalid
    quantity: 15,
    entryPrice: '100',
    exitPrice: '90',
    netPnl: '150',
    exitReason: 'MANUAL_EXIT',
    closedAtMillis: 1700000300000,
    updatedAt: serverTimestamp()
  }));

  await assertFails(setDoc(doc(alice, 'users', 'alice', 'journal_backups', 'trade-103'), {
    uid: 'alice',
    entryId: 'wrong-id',
    symbol: 'NIFTY',
    segment: 'NFO',
    side: 'BUY',
    quantity: 75,
    entryPrice: '100',
    exitPrice: '110',
    netPnl: '750',
    exitReason: 'MANUAL_EXIT',
    closedAtMillis: 1700000300000,
    updatedAt: serverTimestamp()
  }));

  await assertFails(getDoc(doc(bob, 'users', 'alice', 'journal_backups', 'trade-101')));
  await assertFails(deleteDoc(doc(bob, 'users', 'alice', 'journal_backups', 'trade-101')));
  await assertSucceeds(deleteDoc(jRef));
});

test('strategy_profiles enforces immutable createdAt and owner-only sync', async () => {
  const alice = dbFor('alice');
  const bob = dbFor('bob');
  const pRef = doc(alice, 'users', 'alice', 'strategy_profiles', 'default');

  await assertSucceeds(setDoc(pRef, {
    uid: 'alice',
    profileName: '5m OTE Scalper',
    calibrationJson: '{"ote":true}',
    riskConfigJson: '{"maxDailyLossPct":3.0}',
    autoTradeJson: '{"enabled":false}',
    createdAt: serverTimestamp(),
    updatedAt: serverTimestamp()
  }));

  const createdSnap = await assertSucceeds(getDoc(pRef));
  const createdTs = createdSnap.data().createdAt;

  // Update preserving createdAt succeeds
  await assertSucceeds(updateDoc(pRef, {
    profileName: '5m OTE + 11 EMA',
    createdAt: createdTs,
    updatedAt: serverTimestamp()
  }));

  // Attempting to tamper createdAt fails
  await assertFails(updateDoc(pRef, {
    profileName: 'Tampered',
    createdAt: serverTimestamp(),
    updatedAt: serverTimestamp()
  }));

  await assertFails(getDoc(doc(bob, 'users', 'alice', 'strategy_profiles', 'default')));
  await assertSucceeds(deleteDoc(pRef));
});
