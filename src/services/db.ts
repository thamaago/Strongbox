import { registerPlugin } from '@capacitor/core';

/**
 * Antarmuka TypeScript terstruktur untuk plugin native `VaultDb` (CP-041.2 Remediasi).
 *
 * - Tidak ada jembatan SQL generik (`execute`/`query`).
 * - Seluruh audit kekuatan/duplikat berjalan native (`getSecurityAuditSummary`).
 * - Tidak ada `path` eksternal pada `mergeRemoteVault`.
 * - TOTP dihitung native (`getTotpCode`) tanpa mengembalikan secret.
 * - Salin field rahasia langsung ke ClipboardManager native (`copyFieldToClipboard`).
 */

export type FieldKind = 'text' | 'totp';

export interface GroupRecord {
  id: string;
  title: string;
  icon?: string | null;
}

export interface GroupCountRecord extends GroupRecord {
  count: number;
}

export interface EntryRecord {
  id: string;
  groupId: string;
  title: string;
  domain?: string | null;
  packageName?: string | null;
  username?: string | null;
  notes?: string | null;
  favorite: boolean;
  createdAt: number;
  updatedAt: number;
}

export interface MaskedFieldRecord {
  id: string;
  entryId: string;
  label: string;
  value: string | null;
  hasValue: boolean;
  secret: boolean;
  position: number;
  kind: FieldKind;
}

export interface EntryWithMaskedFieldsRecord extends EntryRecord {
  fields: MaskedFieldRecord[];
}

export interface FieldWriteInput {
  id?: string;
  label: string;
  value: string | null;
  secret: boolean;
  kind?: FieldKind;
  preserveExisting?: boolean;
}

export interface PasskeyMetaRecord {
  id: string;
  credentialId: string;
  rpId: string;
  rpName?: string | null;
  userHandle: string;
  userName: string;
  userDisplayName?: string | null;
  signCount: number;
  entryId?: string | null;
  createdAt: number;
  updatedAt: number;
}

export interface MergeReportRecord {
  entriesFromRemote: number;
  entriesKeptLocal: number;
  entriesDeleted: number;
  groupsFromRemote: number;
  conflicts: number;
  passkeysFromRemote: number;
  passkeysDeleted: number;
}

export interface TotpCodeResponse {
  code: string;
  period: number;
  remainingSeconds: number;
  digits: number;
}

export interface AuditWeakItem {
  entryId: string;
  entryTitle: string;
  label: string;
  score: number;
}

export interface AuditReusedItem {
  entryId: string;
  entryTitle: string;
  label: string;
  shared: number;
}

export type HibpStatus = 'not_checked' | 'clean' | 'breached' | 'unavailable';

export interface AuditBreachedItem {
  entryId: string;
  entryTitle: string;
  label: string;
  count: number;
}

export interface SecurityAuditSummaryResponse {
  total: number;
  score: number;
  safeCount: number;
  issueEntryCount: number;
  reusedGroupCount: number;
  weak: AuditWeakItem[];
  reused: AuditReusedItem[];
  breachCheckAvailable: boolean;
  breachStatus: HibpStatus;
  breachedCount: number;
  unavailableCount: number;
  lastAuditAt: number | null;
}

export interface HibpCheckResponse {
  status: HibpStatus;
  checkedCount: number;
  uniquePrefixCount: number;
  breachedCount: number;
  unavailableCount: number;
  breached: AuditBreachedItem[];
  checkedAt: number;
}

export interface VaultDbPlugin {
  isOpen(): Promise<{ open: boolean }>;
  flush(): Promise<{ ok: true }>;
  mergeRemoteVault(): Promise<MergeReportRecord>;

  listGroups(): Promise<{ groups: GroupRecord[] }>;
  listGroupsWithCounts(): Promise<{ groups: GroupCountRecord[] }>;
  createGroup(opts: { title: string; icon?: string }): Promise<{ group: GroupRecord }>;
  renameGroup(opts: { id: string; title: string }): Promise<{ ok: true }>;
  deleteGroup(opts: { id: string; reassignToId: string }): Promise<{ ok: true }>;

  listEntries(opts?: { groupId?: string }): Promise<{ entries: EntryRecord[] }>;
  listFavorites(): Promise<{ entries: EntryRecord[] }>;
  searchEntries(opts: { term: string }): Promise<{ entries: EntryRecord[] }>;
  getEntry(opts: { id: string }): Promise<{ entry: EntryWithMaskedFieldsRecord | null }>;
  revealField(opts: { entryId: string; fieldId: string }): Promise<{ value: string }>;
  copyFieldToClipboard(opts: { entryId: string; fieldId: string; clearAfterMs?: number }): Promise<{ ok: true }>;
  getTotpCode(opts: { entryId: string; fieldId: string; timestampMs?: number }): Promise<TotpCodeResponse>;
  getSecurityAuditSummary(): Promise<SecurityAuditSummaryResponse>;
  runHibpBreachCheck(): Promise<HibpCheckResponse>;
  saveEntry(opts: {
    id?: string;
    groupId: string;
    title: string;
    domain?: string;
    packageName?: string;
    notes?: string;
    fields: FieldWriteInput[];
  }): Promise<{ id: string }>;
  deleteEntry(opts: { id: string }): Promise<{ ok: true }>;
  setFavorite(opts: { id: string; favorite: boolean }): Promise<{ ok: true }>;
  bulkMoveEntries(opts: { ids: string[]; groupId: string }): Promise<{ ok: true }>;
  bulkDeleteEntries(opts: { ids: string[] }): Promise<{ ok: true }>;

  listPasskeys(opts?: { rpId?: string }): Promise<{ passkeys: PasskeyMetaRecord[] }>;
  findPasskeyByCredentialId(opts: { credentialId: string }): Promise<{ passkey: PasskeyMetaRecord | null }>;
  countPasskeys(): Promise<{ count: number }>;
  deletePasskey(opts: { id: string }): Promise<{ ok: true }>;
}

export const VaultDb = registerPlugin<VaultDbPlugin>('VaultDb');
