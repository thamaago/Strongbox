import { describe, it, expect } from 'vitest';
import { readFileSync, existsSync } from 'node:fs';
import { parseImportXml, looksLikePocketXml } from '../src/services/importXml';

const SAMPLE = `<?xml version="1.0" encoding="UTF-8"?>
<groups>
  <group title="Bank Accounts" icon="1">
    <entry title="BCA Papa" notes="catatan rahasia">
      <field title="Account Number" hidden="true" value="123456"/>
      <field title="Branch Number" hidden="false" value="014"/>
    </entry>
    <entry title="Situs Bank">
      <field title="URL" hidden="false" value="https://www.klikbca.com/login"/>
      <field title="Password" hidden="true" value="pw"/>
      <field title="Kosong" hidden="false" value=""/>
    </entry>
  </group>
  <group title="Kosong Saja" icon="2"/>
</groups>`;

describe('Impor XML Pocket/eWallet', () => {
  it('mendeteksi format dari isi, bukan ekstensi', () => {
    expect(looksLikePocketXml(SAMPLE)).toBe(true);
    expect(looksLikePocketXml('name,url\nA,b')).toBe(false);
  });

  it('mempertahankan grup dan field kustom asli (tidak diratakan)', () => {
    const r = parseImportXml(SAMPLE);
    const bank = r.groups.find((g) => g.title === 'Bank Accounts');
    expect(bank).toBeDefined();
    expect(bank!.entries[0].title).toBe('BCA Papa');
    expect(bank!.entries[0].fields.map((f) => f.label)).toEqual(['Account Number', 'Branch Number']);
  });

  it('atribut hidden="true" menjadi field rahasia', () => {
    const r = parseImportXml(SAMPLE);
    const f = r.groups[0].entries[0].fields;
    expect(f.find((x) => x.label === 'Account Number')!.secret).toBe(true);
    expect(f.find((x) => x.label === 'Branch Number')!.secret).toBe(false);
  });

  it('URL dipetakan ke domain untuk pencocokan autofill', () => {
    const r = parseImportXml(SAMPLE);
    const e = r.groups[0].entries.find((x) => x.title === 'Situs Bank')!;
    expect(e.domain).toBe('klikbca.com'); // www. dibuang
  });

  it('field bernilai kosong tidak ikut, grup kosong tidak dibuat', () => {
    const r = parseImportXml(SAMPLE);
    expect(r.groups.map((g) => g.title)).not.toContain('Kosong Saja');
    const e = r.groups[0].entries.find((x) => x.title === 'Situs Bank')!;
    expect(e.fields.map((f) => f.label)).not.toContain('Kosong');
  });

  it('catatan entri terbawa', () => {
    const r = parseImportXml(SAMPLE);
    expect(r.groups[0].entries[0].notes).toBe('catatan rahasia');
  });

  it('XML rusak tidak melempar exception, hanya mengembalikan kosong', () => {
    expect(() => parseImportXml('<groups><group title="x">')).not.toThrow();
    expect(parseImportXml('bukan xml sama sekali').totalEntries).toBe(0);
  });
});

// Regresi terhadap berkas backup NYATA (bila tersedia di lingkungan ini).
// Angka 90/10 adalah baseline terverifikasi; bila parser kelak berubah dan
// angkanya bergeser, uji ini menangkapnya.
const REAL = '/mnt/user-data/uploads/pocket_backup_230321_xml.xhtml';
describe.skipIf(!existsSync(REAL))('regresi berkas Pocket nyata', () => {
  it('membaca 90 entri di 10 grup, nol dilewati', () => {
    const r = parseImportXml(readFileSync(REAL, 'utf8'));
    expect(r.totalEntries).toBe(90);
    expect(r.groups).toHaveLength(10);
    expect(r.skipped).toBe(0);
  });
});
