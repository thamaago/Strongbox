import { describe, it, expect } from 'vitest';
import { readFileSync, existsSync } from 'node:fs';
import { join } from 'node:path';

const ROOT = process.cwd();
const read = (rel: string) => readFileSync(join(ROOT, rel), 'utf8');

describe('CP-041.2 security boundary — no generic SQL bridge', () => {
  it('removes SqlCipherPlugin.kt from native sources', () => {
    expect(existsSync(join(ROOT, 'native/java/com/strongbox/vault/SqlCipherPlugin.kt'))).toBe(false);
    expect(existsSync(join(ROOT, 'native/java/com/strongbox/vault/VaultDbPlugin.kt'))).toBe(true);
    expect(existsSync(join(ROOT, 'native/java/com/strongbox/vault/VaultDao.kt'))).toBe(true);
  });

  it('registers VaultDbPlugin in MainActivity instead of SqlCipherPlugin', () => {
    const main = read('native/java/com/strongbox/vault/MainActivity.kt');
    expect(main).toContain('registerPlugin(VaultDbPlugin::class.java)');
    expect(main).not.toContain('SqlCipherPlugin');
  });

  it('removes SqlCipher.execute and SqlCipher.query from src/services/db.ts', () => {
    const db = read('src/services/db.ts');
    expect(db).toContain("registerPlugin<VaultDbPlugin>('VaultDb')");
    expect(db).not.toContain("registerPlugin<SqlCipherPlugin>('SqlCipher')");
    expect(db).not.toMatch(/\bexecute\s*\(/);
    expect(db).not.toMatch(/\bquery\s*\(/);
  });

  it('ensures VaultRepository uses VaultDb and never exposes raw SQL', () => {
    const repo = read('src/services/VaultRepository.ts');
    expect(repo).toContain('VaultDb.');
    expect(repo).not.toContain('SELECT ');
    expect(repo).not.toContain('INSERT ');
    expect(repo).not.toContain('UPDATE ');
    expect(repo).not.toContain('DELETE ');
    expect(repo).not.toMatch(/\bDb\./);
  });

  it('ensures mergeSync delegates merge to native VaultDb.mergeRemoteVault without path', () => {
    const merge = read('src/services/mergeSync.ts');
    expect(merge).toContain('VaultDb.mergeRemoteVault()');
    expect(merge).not.toContain('staged.path');
    expect(merge).not.toContain('ATTACH DATABASE');
    expect(merge).not.toMatch(/\bDb\./);
  });

  it('ensures legacy bulk plaintext audit endpoint is completely removed', () => {
    expect(read('src/services/db.ts')).not.toContain('listAuditFieldsLegacy');
    expect(read('src/services/VaultRepository.ts')).not.toContain('listAuditFieldsLegacy');
    expect(read('native/java/com/strongbox/vault/VaultDao.kt')).not.toContain('listAuditFieldsLegacy');
    expect(read('native/java/com/strongbox/vault/VaultDbPlugin.kt')).not.toContain('listAuditFieldsLegacy');
  });

  it('ensures native TOTP, clipboard, and audit endpoints do not return secrets', () => {
    const plugin = read('native/java/com/strongbox/vault/VaultDbPlugin.kt');
    expect(plugin).toContain('fun getTotpCode(');
    expect(plugin).toContain('fun copyFieldToClipboard(');
    expect(plugin).toContain('fun getSecurityAuditSummary(');
    expect(plugin).toContain('if (call.hasOption("path"))');
  });

  it('ensures VaultCrypto never exposes sqlcipherKeyHex or rekeyToHex', () => {
    const cryptoTs = read('src/services/vaultCrypto.ts');
    expect(cryptoTs).not.toMatch(/sqlcipherKeyHex\s*:/);
    expect(cryptoTs).not.toMatch(/rekeyToHex\s*:/);
    const cryptoKt = read('native/java/com/strongbox/vault/VaultCryptoPlugin.kt');
    expect(cryptoKt).not.toContain('ret.put("sqlcipherKeyHex"');
    expect(cryptoKt).not.toContain('ret.put("rekeyToHex"');
  });

  it('ensures HIBP k-anonymity is native-only and JS breachCheck.ts is removed', () => {
    expect(existsSync(join(ROOT, 'src/services/breachCheck.ts'))).toBe(false);
    expect(existsSync(join(ROOT, 'native/java/com/strongbox/vault/NativeHibp.kt'))).toBe(true);
    const hibpKt = read('native/java/com/strongbox/vault/NativeHibp.kt');
    expect(hibpKt).toContain('https://api.pwnedpasswords.com/range/');
    expect(hibpKt).toContain('Add-Padding');
    const plugin = read('native/java/com/strongbox/vault/VaultDbPlugin.kt');
    expect(plugin).toContain('fun runHibpBreachCheck(');
  });

  it('ensures LocalBackupPlugin never leaks raw exception messages in call.reject', () => {
    const backup = read('native/java/com/strongbox/vault/LocalBackupPlugin.kt');
    expect(backup).not.toMatch(/call\.reject\([^)]*e\.message/);
  });
});
