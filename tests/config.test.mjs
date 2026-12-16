import test from 'node:test';
import assert from 'node:assert/strict';
import { createRequire } from 'node:module';

const require = createRequire(import.meta.url);
const {
  DEFAULT_SERVER_HOST,
  defaultSettings,
  normalizeApiUrl,
  normalizeModsUrl,
  validateSettings
} = require('../src/main/config.js');

test('normalizeApiUrl nettoie l’URL de l’API', () => {
  assert.equal(normalizeApiUrl('http://127.0.0.1:3000/'), 'http://127.0.0.1:3000');
  assert.equal(normalizeApiUrl('https://api.nexora-rp.eu///?x=1#top'), 'https://api.nexora-rp.eu');
  assert.equal(normalizeApiUrl('  https://api.nexora-rp.eu  '), 'https://api.nexora-rp.eu');
});

test('normalizeApiUrl rejette les schémas et identifiants dangereux', () => {
  for (const value of ['', 'ftp://nexora-rp.eu', 'file:///etc/passwd', 'javascript:alert(1)']) {
    assert.throws(() => normalizeApiUrl(value), /API/);
  }
  assert.throws(() => normalizeApiUrl('https://user:pass@nexora-rp.eu'), /identifiants/);
});

test('normalizeModsUrl convertit un lien de partage Dropbox en téléchargement direct', () => {
  assert.equal(
    normalizeModsUrl('https://www.dropbox.com/s/abc123/mods.zip?dl=0'),
    'https://www.dropbox.com/s/abc123/mods.zip?dl=1'
  );
  assert.equal(
    normalizeModsUrl('https://www.dropbox.com/scl/fi/xyz/mods.zip?rlkey=cle&dl=0'),
    'https://www.dropbox.com/scl/fi/xyz/mods.zip?rlkey=cle&dl=1'
  );
  assert.equal(normalizeModsUrl(''), '');
});

test('normalizeModsUrl refuse les liens non Dropbox ou non HTTPS', () => {
  for (const value of ['http://www.dropbox.com/s/abc/mods.zip', 'https://example.com/mods.zip', 'https://user:pass@www.dropbox.com/s/abc/mods.zip', 'pas une url']) {
    assert.throws(() => normalizeModsUrl(value), /Dropbox|lien/i);
  }
});

test('validateSettings enregistre le lien Dropbox des mods', () => {
  const settings = validateSettings({ modsUrl: 'https://www.dropbox.com/s/abc/mods.zip?dl=0' });
  assert.equal(settings.modsUrl, 'https://www.dropbox.com/s/abc/mods.zip?dl=1');
  assert.equal(validateSettings({ modsUrl: '' }).modsUrl, '');
});

test('les paramètres par défaut ciblent le serveur NexoraRP', () => {
  const settings = defaultSettings();
  assert.equal(settings.serverHost, DEFAULT_SERVER_HOST);
  assert.equal(settings.serverHost, 'play.nexora-rp.eu');
  assert.equal(settings.serverPort, 22459);
  assert.equal(settings.memoryMaxMb, 4096);
});

test('validateSettings borne la mémoire et conserve les valeurs valides', () => {
  const settings = validateSettings(
    { memoryMinMb: 512, memoryMaxMb: 8192, memoryMinMb2: 0 },
    { totalMemoryMb: 16384 }
  );
  assert.equal(settings.memoryMaxMb, 8192);
  assert.equal(settings.memoryMinMb, 512);

  const clamped = validateSettings({ memoryMaxMb: 999999 }, { totalMemoryMb: 8192 });
  assert.equal(clamped.memoryMaxMb, 7168);

  const minimum = validateSettings({ memoryMaxMb: 1 }, { totalMemoryMb: 16384 });
  assert.equal(minimum.memoryMaxMb, 1024);
});

test('validateSettings maintient mémoire min ≤ mémoire max', () => {
  const settings = validateSettings({ memoryMinMb: 8192, memoryMaxMb: 2048 });
  assert.equal(settings.memoryMinMb, 2048);
});

test('validateSettings rejette les adresses serveur invalides', () => {
  for (const host of ['', 'http://nexora-rp.eu', 'nexora rp', '-nexora-rp.eu', 'nexora-rp..eu']) {
    assert.throws(() => validateSettings({ serverHost: host }), /serveur/);
  }
  const settings = validateSettings({ serverHost: 'minecraft://play.nexora-rp.eu' });
  assert.equal(settings.serverHost, 'play.nexora-rp.eu');
});

test('validateSettings valide la résolution et la version de Forge', () => {
  const settings = validateSettings({
    resolution: { width: 100, height: 99999, fullscreen: true },
    forgeBuild: '1.12.2-14.23.5.2860'
  });
  assert.equal(settings.resolution.width, 640);
  assert.equal(settings.resolution.height, 4320);
  assert.equal(settings.resolution.fullscreen, true);

  assert.throws(() => validateSettings({ forgeBuild: '../evil' }), /Forge/);
});

test('désactiver Forge restaure la version par défaut', () => {
  const settings = validateSettings({ useForge: false, forgeBuild: '14.23.5.2859' });
  assert.equal(settings.useForge, false);
  assert.equal(settings.forgeBuild, '1.12.2-14.23.5.2860');
});

test('validateSettings refuse un objet non structuré', () => {
  assert.throws(() => validateSettings(null), /Configuration/);
  assert.throws(() => validateSettings([]), /Configuration/);
  assert.throws(() => validateSettings('x'), /Configuration/);
});
