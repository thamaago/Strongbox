import { VaultDb, type EntryRecord, type FieldWriteInput, type MaskedFieldRecord } from './db';
import { SyncState } from './syncState';

/**
 * VaultRepository — CRUD terstruktur untuk model vault (CP-041.2).
 *
 * Seluruh operasi didelegasikan ke plugin native `VaultDb` / `VaultDao`
 * tanpa SQL generik di lapisan JS. Field `secret = true` di-mask secara
 * default pada `getEntry()` dan hanya diungkap via `revealField()`.
 */

export interface Group { id: string; title: string; icon?: string }
export interface Entry {
  id: string; groupId: string; title: string;
  domain?: string; packageName?: string;
  username?: string;
  notes?: string;
  favorite: boolean;
  createdAt: number; updatedAt: number;
}
export type FieldKind = 'text' | 'totp';
export interface Field {
  id: string; entryId: string; label: string; value: string | null;
  hasValue: boolean;
  secret: boolean; position: number;
  kind: FieldKind;
}
export interface EntryWithFields extends Entry { fields: Field[] }

function mapEntry(r: EntryRecord): Entry {
  return {
    id: r.id,
    groupId: r.groupId,
    title: r.title,
    domain: r.domain ?? undefined,
    packageName: r.packageName ?? undefined,
    username: r.username ?? undefined,
    notes: r.notes ?? undefined,
    favorite: Boolean(r.favorite),
    createdAt: Number(r.createdAt),
    updatedAt: Number(r.updatedAt),
  };
}

function mapField(r: MaskedFieldRecord): Field {
  return {
    id: r.id,
    entryId: r.entryId,
    label: r.label,
    value: r.value ?? null,
    hasValue: Boolean(r.hasValue),
    secret: Boolean(r.secret),
    position: Number(r.position),
    kind: r.kind === 'totp' ? 'totp' : 'text',
  };
}

export const VaultRepository = {
  // ── groups ──
  async listGroups(): Promise<Group[]> {
    const { groups } = await VaultDb.listGroups();
    return groups.map((g) => ({ id: g.id, title: g.title, icon: g.icon ?? undefined }));
  },
  async createGroup(title: string, icon?: string): Promise<Group> {
    const { group } = await VaultDb.createGroup({ title, icon });
    void SyncState.touch();
    return { id: group.id, title: group.title, icon: group.icon ?? undefined };
  },
  async listGroupsWithCounts(): Promise<Array<Group & { count: number }>> {
    const { groups } = await VaultDb.listGroupsWithCounts();
    return groups.map((g) => ({
      id: g.id, title: g.title, icon: g.icon ?? undefined, count: Number(g.count),
    }));
  },
  async renameGroup(id: string, title: string): Promise<void> {
    await VaultDb.renameGroup({ id, title });
    void SyncState.touch();
  },
  async deleteGroup(id: string, reassignToId: string): Promise<void> {
    if (id === reassignToId) return;
    await VaultDb.deleteGroup({ id, reassignToId });
    void SyncState.touch();
  },

  // ── entries ──
  async listEntries(groupId?: string): Promise<Entry[]> {
    const { entries } = await VaultDb.listEntries(groupId ? { groupId } : undefined);
    return entries.map(mapEntry);
  },
  async listFavorites(): Promise<Entry[]> {
    const { entries } = await VaultDb.listFavorites();
    return entries.map(mapEntry);
  },
  async setFavorite(id: string, fav: boolean): Promise<void> {
    await VaultDb.setFavorite({ id, favorite: fav });
    void SyncState.touch();
  },
  async bulkMove(ids: string[], groupId: string): Promise<void> {
    if (!ids.length) return;
    await VaultDb.bulkMoveEntries({ ids, groupId });
    void SyncState.touch();
  },
  async bulkDelete(ids: string[]): Promise<void> {
    if (!ids.length) return;
    await VaultDb.bulkDeleteEntries({ ids });
    void SyncState.touch();
  },
  async search(term: string): Promise<Entry[]> {
    const { entries } = await VaultDb.searchEntries({ term });
    return entries.map(mapEntry);
  },
  async getEntry(id: string): Promise<EntryWithFields | null> {
    const { entry } = await VaultDb.getEntry({ id });
    if (!entry) return null;
    return { ...mapEntry(entry), fields: entry.fields.map(mapField) };
  },
  async revealField(entryId: string, fieldId: string): Promise<string> {
    const { value } = await VaultDb.revealField({ entryId, fieldId });
    return value;
  },
  async copyFieldToClipboard(entryId: string, fieldId: string, clearAfterMs = 30_000): Promise<void> {
    await VaultDb.copyFieldToClipboard({ entryId, fieldId, clearAfterMs });
  },
  async getTotpCode(entryId: string, fieldId: string, timestampMs?: number) {
    return VaultDb.getTotpCode({ entryId, fieldId, timestampMs });
  },
  async getSecurityAuditSummary() {
    return VaultDb.getSecurityAuditSummary();
  },
  async runHibpBreachCheck() {
    return VaultDb.runHibpBreachCheck();
  },

  async saveEntry(input: {
    id?: string; groupId: string; title: string; domain?: string; packageName?: string;
    notes?: string;
    fields: FieldWriteInput[];
  }): Promise<string> {
    const { id } = await VaultDb.saveEntry({
      id: input.id,
      groupId: input.groupId,
      title: input.title,
      domain: input.domain,
      packageName: input.packageName,
      notes: input.notes,
      fields: input.fields,
    });
    void SyncState.touch();
    return id;
  },
  async deleteEntry(id: string): Promise<void> {
    await VaultDb.deleteEntry({ id });
    void SyncState.touch();
  },
};
