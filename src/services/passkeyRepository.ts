// Penyimpanan PASSKEY (metadata via VaultDb native — CP-041.2).
//
// `private_key_pkcs8` TIDAK PERNAH dikembalikan ke lapisan JavaScript.
// Operasi `register()` dan `signWith()` ditahan sementara hingga revisi
// protokol WebAuthn (BE/BS per-kredensial, counter multi-perangkat, dan
// struktur registration/assertion) disetujui untuk implementasi native.

import { VaultDb, type PasskeyMetaRecord } from './db';
import { SyncState } from './syncState';
import type { Assertion } from './webauthn';

export interface PasskeyRecord {
  id: string;
  credentialId: string;
  rpId: string;
  rpName?: string;
  userHandle: string;
  userName: string;
  userDisplayName?: string;
  signCount: number;
  entryId?: string;
  createdAt: number;
  updatedAt: number;
}

const toRecord = (r: PasskeyMetaRecord): PasskeyRecord => ({
  id: r.id,
  credentialId: r.credentialId,
  rpId: r.rpId,
  rpName: r.rpName ?? undefined,
  userHandle: r.userHandle,
  userName: r.userName,
  userDisplayName: r.userDisplayName ?? undefined,
  signCount: Number(r.signCount),
  entryId: r.entryId ?? undefined,
  createdAt: Number(r.createdAt),
  updatedAt: Number(r.updatedAt),
});

export const PasskeyRepository = {
  async register(_opts: {
    rpId: string; rpName?: string; origin: string; challenge: string;
    userHandle: string; userName: string; userDisplayName?: string;
    entryId?: string; userVerified?: boolean;
  }): Promise<{ record: PasskeyRecord; attestationObject: string; clientDataJSON: string }> {
    throw new Error('native_webauthn_pending_protocol_approval');
  },

  async listForRp(rpId: string): Promise<PasskeyRecord[]> {
    const { passkeys } = await VaultDb.listPasskeys({ rpId });
    return passkeys.map(toRecord);
  },

  async listAll(): Promise<PasskeyRecord[]> {
    const { passkeys } = await VaultDb.listPasskeys();
    return passkeys.map(toRecord);
  },

  async findByCredentialId(credentialId: string): Promise<PasskeyRecord | null> {
    const { passkey } = await VaultDb.findPasskeyByCredentialId({ credentialId });
    return passkey ? toRecord(passkey) : null;
  },

  async signWith(_opts: {
    credentialId: string; origin: string; challenge: string; userVerified?: boolean;
  }): Promise<Assertion> {
    throw new Error('native_webauthn_pending_protocol_approval');
  },

  async delete(id: string): Promise<void> {
    await VaultDb.deletePasskey({ id });
    void SyncState.touch();
  },

  async count(): Promise<number> {
    const { count } = await VaultDb.countPasskeys();
    return Number(count ?? 0);
  },
};
