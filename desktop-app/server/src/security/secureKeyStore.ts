import { execFileSync } from 'node:child_process';
import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import type { ProviderType } from '../../../shared/types';

interface EncryptedVaultFile {
  version: 1;
  entries: Partial<Record<ProviderType, { iv: string; tag: string; data: string }>>;
}

function protectWithWindowsDpapi(plainBase64: string): string | null {
  if (process.platform !== 'win32') return null;
  const script = `
Add-Type -AssemblyName System.Security
$raw = [Convert]::FromBase64String($env:MLT_DPAPI_IN)
$enc = [System.Security.Cryptography.ProtectedData]::Protect($raw, $null, [System.Security.Cryptography.DataProtectionScope]::CurrentUser)
[Convert]::ToBase64String($enc)
`;
  try {
    const encoded = Buffer.from(script, 'utf16le').toString('base64');
    const out = execFileSync(
      'powershell.exe',
      ['-NoProfile', '-NonInteractive', '-EncodedCommand', encoded],
      {
        env: { ...process.env, MLT_DPAPI_IN: plainBase64 },
        timeout: 15_000,
        windowsHide: true,
        encoding: 'utf8',
      },
    );
    return out.trim() || null;
  } catch {
    return null;
  }
}

function unprotectWithWindowsDpapi(protectedBase64: string): string | null {
  if (process.platform !== 'win32') return null;
  const script = `
Add-Type -AssemblyName System.Security
$enc = [Convert]::FromBase64String($env:MLT_DPAPI_IN)
$raw = [System.Security.Cryptography.ProtectedData]::Unprotect($enc, $null, [System.Security.Cryptography.DataProtectionScope]::CurrentUser)
[Convert]::ToBase64String($raw)
`;
  try {
    const encoded = Buffer.from(script, 'utf16le').toString('base64');
    const out = execFileSync(
      'powershell.exe',
      ['-NoProfile', '-NonInteractive', '-EncodedCommand', encoded],
      {
        env: { ...process.env, MLT_DPAPI_IN: protectedBase64 },
        timeout: 15_000,
        windowsHide: true,
        encoding: 'utf8',
      },
    );
    return out.trim() || null;
  } catch {
    return null;
  }
}

/**
 * Cofre local de API Keys criptografado com AES-256-GCM e chave mestra protegida via
 * Windows DPAPI (CurrentUser) — equivalente ao AndroidKeyStore no app Android.
 */
export class SecureKeyStore {
  private readonly vaultPath: string;
  private readonly masterKeyPath: string;
  private cachedMasterKey: Buffer | null = null;
  private readonly useDpapi: boolean;

  constructor(dataDir: string, useDpapi = process.platform === 'win32') {
    fs.mkdirSync(dataDir, { recursive: true });
    this.vaultPath = path.join(dataDir, 'keys.vault.json');
    this.masterKeyPath = path.join(dataDir, 'master.dpapi');
    this.useDpapi = useDpapi;
  }

  private getOrCreateMasterKey(): Buffer {
    if (this.cachedMasterKey) return this.cachedMasterKey;

    if (fs.existsSync(this.masterKeyPath)) {
      const stored = fs.readFileSync(this.masterKeyPath, 'utf8').trim();
      if (stored.startsWith('dpapi:')) {
        const b64 = unprotectWithWindowsDpapi(stored.slice('dpapi:'.length));
        if (b64) {
          const buf = Buffer.from(b64, 'base64');
          if (buf.length === 32) {
            this.cachedMasterKey = buf;
            return buf;
          }
        }
      } else if (stored.startsWith('raw:')) {
        const buf = Buffer.from(stored.slice('raw:'.length), 'base64');
        if (buf.length === 32) {
          this.cachedMasterKey = buf;
          return buf;
        }
      }
    }

    const fresh = crypto.randomBytes(32);
    const plainB64 = fresh.toString('base64');
    const dpapiWrapped = this.useDpapi ? protectWithWindowsDpapi(plainB64) : null;
    const payload = dpapiWrapped ? `dpapi:${dpapiWrapped}` : `raw:${plainB64}`;
    fs.writeFileSync(this.masterKeyPath, payload, { encoding: 'utf8', mode: 0o600 });
    this.cachedMasterKey = fresh;
    return fresh;
  }

  private readVault(): EncryptedVaultFile {
    if (!fs.existsSync(this.vaultPath)) {
      return { version: 1, entries: {} };
    }
    try {
      const parsed = JSON.parse(fs.readFileSync(this.vaultPath, 'utf8')) as EncryptedVaultFile;
      if (parsed.version === 1 && parsed.entries && typeof parsed.entries === 'object') {
        return parsed;
      }
    } catch {
      // ignore corrupted vault
    }
    return { version: 1, entries: {} };
  }

  private writeVault(vault: EncryptedVaultFile): void {
    fs.writeFileSync(this.vaultPath, JSON.stringify(vault, null, 2), {
      encoding: 'utf8',
      mode: 0o600,
    });
  }

  saveKey(provider: ProviderType, rawKey: string): void {
    const trimmed = rawKey.trim();
    const vault = this.readVault();

    if (!trimmed) {
      delete vault.entries[provider];
      this.writeVault(vault);
      return;
    }

    const masterKey = this.getOrCreateMasterKey();
    const iv = crypto.randomBytes(12);
    const cipher = crypto.createCipheriv('aes-256-gcm', masterKey, iv);
    const encrypted = Buffer.concat([cipher.update(trimmed, 'utf8'), cipher.final()]);
    const tag = cipher.getAuthTag();

    vault.entries[provider] = {
      iv: iv.toString('base64'),
      tag: tag.toString('base64'),
      data: encrypted.toString('base64'),
    };
    this.writeVault(vault);
  }

  readKey(provider: ProviderType): string {
    const vault = this.readVault();
    const entry = vault.entries[provider];
    if (!entry) return '';

    try {
      const masterKey = this.getOrCreateMasterKey();
      const decipher = crypto.createDecipheriv(
        'aes-256-gcm',
        masterKey,
        Buffer.from(entry.iv, 'base64'),
      );
      decipher.setAuthTag(Buffer.from(entry.tag, 'base64'));
      const plain = Buffer.concat([
        decipher.update(Buffer.from(entry.data, 'base64')),
        decipher.final(),
      ]);
      return plain.toString('utf8').trim();
    } catch {
      return '';
    }
  }

  static maskKey(key: string): string {
    const clean = key.trim();
    if (!clean) return '';
    if (clean.length <= 6) return '••••••';
    return `••••${clean.slice(-4)}`;
  }
}
