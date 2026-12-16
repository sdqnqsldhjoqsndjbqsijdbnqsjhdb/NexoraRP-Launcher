'use strict';

const fs = require('node:fs');
const path = require('node:path');
const { Microsoft } = require('minecraft-java-core');

const BUILD_CLIENT_ID =
  typeof __NEXORARP_MICROSOFT_CLIENT_ID__ === 'string' ? __NEXORARP_MICROSOFT_CLIENT_ID__.trim() : '';

function microsoftError(obj) {
  const error = new Error(obj.message);
  error.code = obj.code;
  return error;
}

function describeMicrosoftError(payload) {
  const code = payload?.error;
  const type = payload?.errorType;

  if (code === 'NO_MINECRAFT_ENTITLEMENTS' || code === 'NO_MINECRAFT_ACCOUNT') {
    return {
      code: 'PREMIUM_REQUIRED',
      message: 'Ce compte Microsoft ne possède pas Minecraft Java Edition. Un compte premium est requis.'
    };
  }
  if (type === 'network') {
    return {
      code: 'MICROSOFT_UNAVAILABLE',
      message: 'Impossible de joindre les serveurs Microsoft. Vérifie ta connexion puis réessaie.'
    };
  }
  if (['oauth2', 'xbl', 'xsts', 'mcLogin', 'mcStore', 'mcProfile', 'xboxAccount'].includes(type)) {
    return {
      code: 'PREMIUM_REQUIRED',
      message: 'Connexion Microsoft refusée : ce compte ne peut pas jouer à Minecraft Java Edition. Vérifie qu’il possède le jeu.'
    };
  }
  return {
    code: 'MICROSOFT_AUTH_FAILED',
    message: 'La connexion Microsoft a échoué. Réessaie.'
  };
}

function validateAccount(account) {
  if (
    !account ||
    typeof account !== 'object' ||
    typeof account.access_token !== 'string' ||
    !account.access_token ||
    typeof account.refresh_token !== 'string' ||
    !account.refresh_token ||
    typeof account.uuid !== 'string' ||
    !/^[0-9a-f]{32}$/i.test(account.uuid) ||
    typeof account.name !== 'string' ||
    !/^[A-Za-z0-9_]{3,16}$/.test(account.name)
  ) {
    throw microsoftError({
      code: 'MICROSOFT_AUTH_FAILED',
      message: 'Réponse Microsoft invalide. Réessaie la connexion.'
    });
  }
  return account;
}

class MicrosoftAuthManager {
  constructor({ filePath, safeStorage = null, logger = null, clientId = '', MicrosoftImpl = Microsoft } = {}) {
    this.filePath = filePath;
    this.safeStorage = safeStorage;
    this.logger = logger;
    this.clientId = clientId || process.env.NEXORARP_MICROSOFT_CLIENT_ID || BUILD_CLIENT_ID || '';
    this.MicrosoftImpl = MicrosoftImpl;
    this.account = null;
    this.warnedPlaintext = false;
  }

  client() {
    return new this.MicrosoftImpl(this.clientId || undefined, undefined, false);
  }

  encryptionAvailable() {
    try {
      return Boolean(this.safeStorage?.isEncryptionAvailable());
    } catch {
      return false;
    }
  }

  publicAccount(account = this.account) {
    if (!account) return null;
    return { name: account.name, uuid: account.uuid, connected: true };
  }

  load() {
    try {
      if (!fs.existsSync(this.filePath)) return null;
      const envelope = JSON.parse(fs.readFileSync(this.filePath, 'utf8'));
      if (!envelope || envelope.v !== 1 || typeof envelope.payload !== 'string') return null;
      let json;
      if (envelope.mode === 'safe') {
        if (!this.encryptionAvailable()) {
          this.logger?.warn('Compte Microsoft chiffré présent mais le trousseau système est indisponible.');
          return null;
        }
        json = this.safeStorage.decryptString(Buffer.from(envelope.payload, 'base64'));
      } else if (envelope.mode === 'plain') {
        json = Buffer.from(envelope.payload, 'base64').toString('utf8');
      } else {
        return null;
      }
      const account = validateAccount(JSON.parse(json));
      this.account = account;
      return this.publicAccount(account);
    } catch (error) {
      this.logger?.warn(`Compte Microsoft illisible: ${error.message}`);
      this.account = null;
      return null;
    }
  }

  persist(account) {
    if (!this.filePath) return;
    try {
      fs.mkdirSync(path.dirname(this.filePath), { recursive: true });
      const json = JSON.stringify(account);
      let envelope;
      if (this.encryptionAvailable()) {
        envelope = {
          v: 1,
          mode: 'safe',
          payload: this.safeStorage.encryptString(json).toString('base64')
        };
      } else {
        if (!this.warnedPlaintext) {
          this.logger?.warn('Trousseau système indisponible : compte Microsoft stocké sans chiffrement local.');
          this.warnedPlaintext = true;
        }
        envelope = { v: 1, mode: 'plain', payload: Buffer.from(json, 'utf8').toString('base64') };
      }
      const temp = `${this.filePath}.tmp`;
      fs.writeFileSync(temp, JSON.stringify(envelope), { encoding: 'utf8', mode: 0o600 });
      fs.renameSync(temp, this.filePath);
    } catch (error) {
      this.logger?.warn(`Impossible d’enregistrer le compte Microsoft: ${error.message}`);
    }
  }

  async signIn() {
    let result;
    try {
      result = await this.client().getAuth();
    } catch (error) {
      throw microsoftError({
        code: 'MICROSOFT_UNAVAILABLE',
        message: `Connexion Microsoft impossible : ${error?.message || 'erreur réseau'}.`
      });
    }
    if (result === false) {
      throw microsoftError({
        code: 'MICROSOFT_CANCELLED',
        message: 'Connexion Microsoft annulée.'
      });
    }
    if (result?.error) {
      throw microsoftError(describeMicrosoftError(result));
    }
    const account = validateAccount(result);
    this.account = account;
    this.persist(account);
    this.logger?.info(`Compte Microsoft connecté: ${account.name}`);
    return this.publicAccount(account);
  }

  signOut() {
    this.account = null;
    try {
      fs.rmSync(this.filePath, { force: true });
    } catch {
      // Ignoré volontairement.
    }
  }

  async prepareLaunch() {
    const stored = this.account;
    if (!stored) {
      throw microsoftError({
        code: 'PREMIUM_REQUIRED',
        message: 'Connecte ton compte Microsoft premium pour lancer Minecraft.'
      });
    }

    let result;
    try {
      result = await this.client().refresh(stored);
    } catch (error) {
      throw microsoftError({
        code: 'MICROSOFT_UNAVAILABLE',
        message: `Impossible de vérifier ton compte Microsoft : ${error?.message || 'erreur réseau'}.`
      });
    }
    if (!result || result === false) {
      this.signOut();
      throw microsoftError({
        code: 'PREMIUM_REQUIRED',
        message: 'Ta session Microsoft a expiré. Reconnecte ton compte premium.'
      });
    }
    if (result.error) {
      const described = describeMicrosoftError(result);
      if (described.code === 'MICROSOFT_UNAVAILABLE') throw microsoftError(described);
      this.signOut();
      throw microsoftError({
        code: 'PREMIUM_REQUIRED',
        message: 'Ta session Microsoft n’est plus valide. Reconnecte ton compte premium.'
      });
    }

    const account = validateAccount(result);
    this.account = account;
    this.persist(account);
    return account;
  }
}

module.exports = { MicrosoftAuthManager, describeMicrosoftError };
