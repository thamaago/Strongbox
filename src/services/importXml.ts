// Impor XML gaya "Pocket"/eWallet/Handy Safe — format lama aplikasi ini sendiri
// sebelum rebrand ke Strongbox Vault (lihat CHANGELOG v1.0.0: "rancang ulang
// total dari audit keamanan aplikasi v2.0 lama"). Skema: <groups><group title
// icon><entry title notes><field title hidden value/></entry></group></groups>.
// Parsing 100% lokal di perangkat — sama seperti importCsv.ts.
// CATATAN: file berisi rahasia POLOS (tak terenkripsi) — ingatkan pengguna
// menghapusnya setelah impor (sama seperti alur CSV).

export interface ParsedXmlField { label: string; value: string; secret: boolean }
export interface ParsedXmlEntry { title: string; notes?: string; domain?: string; fields: ParsedXmlField[] }
export interface ParsedXmlGroup { title: string; entries: ParsedXmlEntry[] }
export interface ImportXmlResult { groups: ParsedXmlGroup[]; totalEntries: number; skipped: number }

/** Deteksi cepat tanpa parse penuh: dipakai UI untuk memilih parser (XML vs CSV). */
export function looksLikePocketXml(text: string): boolean {
  const head = text.slice(0, 2000);
  return /<groups[\s>]/.test(head) || /<entry\s+title=/.test(head);
}

const URL_LABELS = new Set(['url', 'website', 'situs', 'site', 'web site', 'web']);

function hostOf(url: string): string | undefined {
  const v = url.trim();
  if (!v) return undefined;
  try {
    const u = new URL(v.includes('://') ? v : `https://${v}`);
    return u.hostname.replace(/^www\./, '') || undefined;
  } catch { return undefined; }
}

export function parseImportXml(text: string): ImportXmlResult {
  const empty: ImportXmlResult = { groups: [], totalEntries: 0, skipped: 0 };
  // DOMParser punya DUA cara gagal: (a) mengembalikan dokumen berisi elemen
  // <parsererror> (perilaku WebView/browser), atau (b) MELEMPAR exception pada
  // XML tak tertutup (perilaku sebagian implementasi). Keduanya harus ditangani
  // — tanpa try/catch, berkas rusak menggagalkan seluruh alur impor dengan
  // pesan mentah alih-alih "tidak ada entri dikenali" (T-032, ditemukan uji).
  let doc: Document;
  try {
    doc = new DOMParser().parseFromString(text, 'application/xml');
  } catch {
    return empty;
  }
  if (!doc || doc.getElementsByTagName('parsererror').length > 0) return empty;
  const groups: ParsedXmlGroup[] = [];
  let totalEntries = 0;
  let skipped = 0;

  for (const groupEl of Array.from(doc.getElementsByTagName('group'))) {
    const groupTitle = (groupEl.getAttribute('title') || '').trim();
    if (!groupTitle) { continue; }
    const entries: ParsedXmlEntry[] = [];

    // hanya anak langsung <entry> (bukan <groupField>, yang cuma skema tanpa nilai)
    for (const entryEl of Array.from(groupEl.children).filter((c) => c.tagName === 'entry')) {
      const entryTitle = (entryEl.getAttribute('title') || '').trim();
      const notes = (entryEl.getAttribute('notes') || '').trim() || undefined;
      const fields: ParsedXmlField[] = [];
      let domain: string | undefined;

      for (const fieldEl of Array.from(entryEl.children).filter((c) => c.tagName === 'field')) {
        const label = (fieldEl.getAttribute('title') || '').trim();
        const value = fieldEl.getAttribute('value') || '';
        if (!label || !value) continue; // field kosong = tidak ada data, lewati (bukan entri)
        const secret = fieldEl.getAttribute('hidden') === 'true';
        if (!domain && URL_LABELS.has(label.toLowerCase())) domain = hostOf(value);
        fields.push({ label, value, secret });
      }

      if (!entryTitle && fields.length === 0) { skipped++; continue; }
      entries.push({ title: entryTitle || groupTitle, notes, domain, fields });
      totalEntries++;
    }
    if (entries.length > 0) groups.push({ title: groupTitle, entries });
  }
  return { groups, totalEntries, skipped };
}
