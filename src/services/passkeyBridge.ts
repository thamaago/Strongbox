import { PasskeyRepository } from './passkeyRepository';
import { VaultService } from './VaultService';

/**
 * passkeyBridge — sisi JS dari jembatan passkey yang dipanggil PasskeyActivity
 * (native) lewat WebView. PasskeyActivity memuat app dengan `?passkey=<op>` lalu
 * memanggil `window.strongboxPasskey.create/get`; di sinilah keduanya dipenuhi.
 *
 * Peran: MENERJEMAHKAN antara format Credential Manager (requestJson /
 * responseJson WebAuthn) dan kripto+penyimpanan yang SUDAH teruji
 * (`webauthn.ts` + `PasskeyRepository`). Tidak ada kripto baru di sini — hanya
 * penguraian permintaan, pemilihan kredensial, dan perakitan responseJson.
 *
 * ⚠ SEAM PERANGKAT (belum bisa diverifikasi di sandbox tanpa Android):
 *   • Vault harus TERBUKA di konteks JS ini agar PasskeyRepository bisa membaca
 *     kunci privat. `ensureUnlocked()` memanggil biometrik bila belum terbuka —
 *     dan inilah SATU-SATUNYA user verification dalam alur passkey: unlock native
 *     di PasskeyActivity sudah dihapus (T-042) karena handle DB-nya tak terpakai.
 *   • Konsekuensi: passkey hanya bisa dipakai bila buka-biometrik aktif. Bila
 *     tidak, `create/get` gagal anggun dan sistem menampilkan error Credential
 *     Manager. Fallback master-password di mode headless belum ada.
 */

type CreateFn = (requestJson: string, origin: string) => Promise<string>;
type GetFn = (requestJson: string, origin: string) => Promise<string>;

declare global {
  interface Window {
    strongboxPasskey?: { create: CreateFn; get: GetFn };
  }
}

async function ensureUnlocked(): Promise<void> {
  if (await VaultService.isUnlocked()) return;
  // Hanya berhasil bila biometrik diaktifkan; jika tidak, create/get gagal anggun
  // dan PasskeyActivity mengembalikan error Credential Manager yang rapi.
  await VaultService.unlockWithBiometric();
}

/** Registrasi passkey baru (navigator.credentials.create di sisi RP). */
const create: CreateFn = async (requestJson, origin) => {
  await ensureUnlocked();
  const req = JSON.parse(requestJson) as {
    rp: { id: string; name?: string };
    user: { id: string; name: string; displayName?: string };
    challenge: string;
  };

  const { record, attestationObject, clientDataJSON } = await PasskeyRepository.register({
    rpId: req.rp.id,
    rpName: req.rp.name,
    origin,
    challenge: req.challenge,
    userHandle: req.user.id,
    userName: req.user.name,
    userDisplayName: req.user.displayName,
  });

  return JSON.stringify({
    id: record.credentialId,
    rawId: record.credentialId,
    type: 'public-key',
    authenticatorAttachment: 'platform',
    clientExtensionResults: {},
    response: {
      clientDataJSON,
      attestationObject,
      transports: ['internal', 'hybrid'],
    },
  });
};

/** Assertion / login (navigator.credentials.get di sisi RP). */
const get: GetFn = async (requestJson, origin) => {
  await ensureUnlocked();
  const req = JSON.parse(requestJson) as {
    rpId: string;
    challenge: string;
    allowCredentials?: Array<{ id: string; type: string }>;
  };

  // Pilih kredensial: hormati allowCredentials bila ada; jika kosong
  // (discoverable), ambil passkey yang cocok untuk situs ini.
  let credentialId: string | null = null;
  if (req.allowCredentials && req.allowCredentials.length > 0) {
    for (const c of req.allowCredentials) {
      if (await PasskeyRepository.findByCredentialId(c.id)) { credentialId = c.id; break; }
    }
  } else {
    const forRp = await PasskeyRepository.listForRp(req.rpId);
    credentialId = forRp[0]?.credentialId ?? null;
  }
  if (!credentialId) throw new Error('no_matching_passkey');

  const a = await PasskeyRepository.signWith({
    credentialId, origin, challenge: req.challenge,
  });

  return JSON.stringify({
    id: credentialId,
    rawId: credentialId,
    type: 'public-key',
    authenticatorAttachment: 'platform',
    clientExtensionResults: {},
    response: {
      clientDataJSON: a.clientDataJSON,
      authenticatorData: a.authenticatorData,
      signature: a.signature,
      userHandle: a.userHandle,
    },
  });
};

/** Pasang jembatan ke window agar PasskeyActivity (WebView) bisa memanggilnya. */
export function installPasskeyBridge(): void {
  window.strongboxPasskey = { create, get };
}

/** True bila app di-boot dalam mode headless-passkey oleh PasskeyActivity. */
export function isPasskeyBoot(): boolean {
  try { return new URLSearchParams(window.location.search).has('passkey'); }
  catch { return false; }
}
