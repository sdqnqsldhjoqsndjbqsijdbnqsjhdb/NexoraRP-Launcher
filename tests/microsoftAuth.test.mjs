import test from 'node:test';
import assert from 'node:assert/strict';
import { createRequire } from 'node:module';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';

const require = createRequire(import.meta.url);
const { MicrosoftAuthManager, describeMicrosoftError } = require('../src/main/services/microsoftAuth.js');

const UUID = '0123456789abcdef0123456789abcdef';

function premiumAccount(overrides = {}) {
  return {
    access_token: 'premium-access-token',
    client_token: 'premium-client-token',
    refresh_token: 'premium-refresh-token',
    uuid: UUID,
    name: 'Aventurier',
    user_properties: '{}',
    meta: { type: 'Xbox', access_token_expires_in: Date.now() + 3600000, demo: false },
    xboxAccount: { xuid: '2535', gamertag: 'Aventurier' },
    ...overrides
  };
}

function makeManager(handlers = {}, extra = {}) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'nexorarp-msa-'));
  const filePath = path.join(dir, 'microsoft-account.dat');
  class FakeMicrosoft {
    async getAuth() {
      return typeof handlers.getAuth === 'function' ? handlers.getAuth() : handlers.getAuth;
    }
    async refresh(account) {
      return typeof handlers.refresh === 'function' ? handlers.refresh(account) : account;
    }
  }
  const manager = new MicrosoftAuthManager({
    filePath,
    MicrosoftImpl: FakeMicrosoft,
    logger: { info: () => {}, warn: () => {}, error: () => {} },
    ...extra
  });
  return { manager, filePath, dir };
}

test('signIn exige un compte Microsoft premium et masque les jetons', async () => {
  const { manager, filePath } = makeManager({ getAuth: premiumAccount() });
  const account = await manager.signIn();
  assert.deepEqual(account, { name: 'Aventurier', uuid: UUID, connected: true });
  assert.ok(fs.existsSync(filePath));
  assert.equal(JSON.stringify(account).includes('premium-access-token'), false);

  const reloaded = new MicrosoftAuthManager({
    filePath,
    MicrosoftImpl: class {},
    logger: { warn: () => {} }
  });
  assert.deepEqual(reloaded.load(), account);
});

test('signIn refuse un compte sans Minecraft Java Edition', async () => {
  const { manager } = makeManager({
    getAuth: { error: 'NO_MINECRAFT_ENTITLEMENTS', errorType: 'mcStore' }
  });
  await assert.rejects(
    () => manager.signIn(),
    (error) => {
      assert.equal(error.code, 'PREMIUM_REQUIRED');
      assert.match(error.message, /premium/i);
      return true;
    }
  );
  assert.equal(manager.publicAccount(), null);
});

test('signIn signale une connexion Microsoft annulée', async () => {
  const { manager } = makeManager({ getAuth: false });
  await assert.rejects(() => manager.signIn(), { code: 'MICROSOFT_CANCELLED' });
});

test('prepareLaunch refuse le lancement sans compte premium', async () => {
  const { manager } = makeManager({});
  await assert.rejects(
    () => manager.prepareLaunch(),
    (error) => {
      assert.equal(error.code, 'PREMIUM_REQUIRED');
      assert.match(error.message, /compte Microsoft premium/i);
      return true;
    }
  );
});

test('prepareLaunch rafraîchit le compte premium et conserve la session', async () => {
  const refreshed = premiumAccount({ access_token: 'fresh-token' });
  const { manager, filePath } = makeManager({
    getAuth: premiumAccount(),
    refresh: () => refreshed
  });
  await manager.signIn();
  const account = await manager.prepareLaunch();
  assert.equal(account.access_token, 'fresh-token');
  assert.equal(account.uuid, UUID);
  const stored = new MicrosoftAuthManager({ filePath, MicrosoftImpl: class {} });
  stored.load();
  assert.equal(stored.account.access_token, 'fresh-token');
});

test('prepareLaunch déconnecte un compte dont le jeton est renouvelé en erreur', async () => {
  const { manager, filePath } = makeManager({
    getAuth: premiumAccount(),
    refresh: () => ({ error: 'invalid_grant', errorType: 'oauth2' })
  });
  await manager.signIn();
  await assert.rejects(() => manager.prepareLaunch(), { code: 'PREMIUM_REQUIRED' });
  assert.equal(manager.publicAccount(), null);
  assert.equal(fs.existsSync(filePath), false);
});

test('describeMicrosoftError distingue réseau et refus de compte', () => {
  assert.equal(describeMicrosoftError({ errorType: 'network' }).code, 'MICROSOFT_UNAVAILABLE');
  assert.equal(describeMicrosoftError({ error: 'NO_MINECRAFT_ACCOUNT', errorType: 'mcLogin' }).code, 'PREMIUM_REQUIRED');
});
