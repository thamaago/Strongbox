import { describe, it, expect } from 'vitest';
import { webcrypto } from 'node:crypto';
import {
  cborEncode, coseFromJwk, buildAuthData, createPasskey, signAssertion,
  b64url, fromB64url, concatBytes, rawSignatureToDer, derSignatureToRaw, coseToJwk,
  AAGUID_NONE, FLAG_UP, FLAG_UV, FLAG_AT,
} from '../src/services/webauthn';

const hex = (b: Uint8Array) => Array.from(b).map((x) => x.toString(16).padStart(2, '0')).join('');

describe('CBOR — vektor resmi RFC 8949 Appendix A', () => {
  // Sumber kebenaran eksternal: bila encoder salah, attestationObject kita
  // ditolak setiap relying party.
  const vectors: Array<[Parameters<typeof cborEncode>[0], string]> = [
    [0, '00'],
    [1, '01'],
    [10, '0a'],
    [23, '17'],
    [24, '1818'],
    [100, '1864'],
    [1000, '1903e8'],
    [1000000, '1a000f4240'],
    [-1, '20'],
    [-10, '29'],
    [-100, '3863'],
    [-1000, '3903e7'],
    ['', '60'],
    ['a', '6161'],
    ['IETF', '6449455446'],
    [new Uint8Array([1, 2, 3, 4]), '4401020304'],
    [[1, 2, 3], '83010203'],
    [[], '80'],
  ];
  for (const [value, expected] of vectors) {
    it(`${JSON.stringify(value)} → ${expected}`, () => {
      expect(hex(cborEncode(value))).toBe(expected);
    });
  }

  it('map ter-encode dengan panjang & isi benar', () => {
    const m = new Map<Parameters<typeof cborEncode>[0], Parameters<typeof cborEncode>[0]>();
    m.set(1, 2); m.set(3, 4);
    expect(hex(cborEncode(m))).toBe('a201020304'); // {1:2, 3:4}
  });

  it('menolak angka pecahan (bukan integer)', () => {
    expect(() => cborEncode(1.5)).toThrow();
  });
});

describe('base64url', () => {
  it('round-trip byte apa pun', () => {
    const b = webcrypto.getRandomValues(new Uint8Array(200));
    expect(hex(fromB64url(b64url(b)))).toBe(hex(b));
  });
  it('tanpa padding dan tanpa karakter + /', () => {
    const s = b64url(new Uint8Array([251, 255, 254, 253]));
    expect(s).not.toContain('=');
    expect(s).not.toMatch(/[+/]/);
  });
});

describe('COSE key (RFC 8152)', () => {
  it('memuat kty=2, alg=-7, crv=1 dan koordinat 32-byte', async () => {
    const pair = await webcrypto.subtle.generateKey(
      { name: 'ECDSA', namedCurve: 'P-256' }, true, ['sign', 'verify']) as CryptoKeyPair;
    const jwk = await webcrypto.subtle.exportKey('jwk', pair.publicKey);
    const cose = coseFromJwk(jwk);
    // a5 = map 5 entri; lalu 01 02 (kty=2), 03 26 (alg=-7), 20 01 (crv=1)
    expect(hex(cose).startsWith('a5')).toBe(true);
    expect(hex(cose)).toContain('0102');
    expect(hex(cose)).toContain('0326');
    expect(hex(cose)).toContain('2001');
    expect(fromB64url(jwk.x!)).toHaveLength(32);
    expect(fromB64url(jwk.y!)).toHaveLength(32);
  });

  it('menolak JWK tanpa koordinat', () => {
    expect(() => coseFromJwk({ kty: 'EC' })).toThrow();
  });

  it('round-trip JWK → COSE → JWK mempertahankan koordinat', async () => {
    const pair = await webcrypto.subtle.generateKey(
      { name: 'ECDSA', namedCurve: 'P-256' }, true, ['sign', 'verify']) as CryptoKeyPair;
    const jwk = await webcrypto.subtle.exportKey('jwk', pair.publicKey);
    const back = coseToJwk(coseFromJwk(jwk));
    expect(back.x).toBe(jwk.x);
    expect(back.y).toBe(jwk.y);
    expect(back.crv).toBe('P-256');
  });

  it('dekoder menolak COSE non-EC2', () => {
    expect(() => coseToJwk(new Uint8Array([0xa1, 0x01, 0x03]))).toThrow();
  });
});

describe('authenticatorData — tata letak biner WebAuthn §6.1', () => {
  it('tanpa attested data: tepat 37 byte', async () => {
    const ad = await buildAuthData({ rpId: 'contoh.com', flags: FLAG_UP | FLAG_UV, signCount: 5 });
    expect(ad).toHaveLength(37);              // 32 hash + 1 flag + 4 counter
    expect(ad[32]).toBe(FLAG_UP | FLAG_UV);
    expect(Array.from(ad.slice(33))).toEqual([0, 0, 0, 5]); // big-endian
  });

  it('rpIdHash = SHA-256(rpId) dan berbeda antar situs', async () => {
    const a = await buildAuthData({ rpId: 'a.com', flags: 0, signCount: 0 });
    const b = await buildAuthData({ rpId: 'b.com', flags: 0, signCount: 0 });
    expect(hex(a.slice(0, 32))).not.toBe(hex(b.slice(0, 32)));
  });

  it('dengan attested data: aaguid 16 + panjang credId 2 byte big-endian', async () => {
    const credId = webcrypto.getRandomValues(new Uint8Array(32));
    const cose = new Uint8Array([0xa0]);
    const ad = await buildAuthData({
      rpId: 'contoh.com', flags: FLAG_AT, signCount: 0,
      attested: { aaguid: AAGUID_NONE, credentialId: credId, coseKey: cose },
    });
    expect(ad).toHaveLength(37 + 16 + 2 + 32 + 1);
    expect(hex(ad.slice(37, 53))).toBe('0'.repeat(32));   // AAGUID nol
    expect(Array.from(ad.slice(53, 55))).toEqual([0, 32]); // panjang credId
  });

  it('menolak aaguid berukuran salah', async () => {
    await expect(buildAuthData({
      rpId: 'x.com', flags: FLAG_AT, signCount: 0,
      attested: { aaguid: new Uint8Array(4), credentialId: new Uint8Array(1), coseKey: new Uint8Array(1) },
    })).rejects.toThrow();
  });
});

describe('Konversi tanda tangan ECDSA raw ↔ DER', () => {
  it('round-trip mempertahankan nilai', () => {
    for (let i = 0; i < 50; i++) {
      const raw = webcrypto.getRandomValues(new Uint8Array(64));
      expect(hex(derSignatureToRaw(rawSignatureToDer(raw)))).toBe(hex(raw));
    }
  });

  it('menambah byte 0x00 bila bit tertinggi menyala (INTEGER harus positif)', () => {
    const raw = concatBytes(new Uint8Array([0xff, ...new Array(31).fill(0)]),
      new Uint8Array([0x01, ...new Array(31).fill(0)]));
    const der = rawSignatureToDer(raw);
    expect(der[0]).toBe(0x30);
    expect(der[2]).toBe(0x02);
    expect(der[4]).toBe(0x00); // padding positif
  });

  it('menolak panjang raw yang salah', () => {
    expect(() => rawSignatureToDer(new Uint8Array(63))).toThrow();
  });
});

describe('Passkey ujung ke ujung — tanda tangan HARUS lolos verifikasi', () => {
  const rpId = 'contoh.com';
  const origin = 'https://contoh.com';

  it('membuat passkey dengan attestation "none" yang bisa diurai', async () => {
    const pk = await createPasskey({
      rpId, origin, challenge: b64url(new Uint8Array([1, 2, 3])),
      userHandle: new Uint8Array([9, 9]),
    });
    const att = fromB64url(pk.attestationObject);
    expect(hex(att).startsWith('a3')).toBe(true);         // map 3 entri
    expect(new TextDecoder().decode(att)).toContain('none');
    expect(fromB64url(pk.credentialId)).toHaveLength(32);
    // authData harus memuat bendera AT (attested credential data disertakan)
    const ad = fromB64url(pk.authenticatorData);
    expect(ad[32] & FLAG_AT).toBe(FLAG_AT);
  });

  it('clientDataJSON memuat type, challenge, dan origin yang benar', async () => {
    const challenge = b64url(new Uint8Array([7, 7, 7]));
    const pk = await createPasskey({ rpId, origin, challenge, userHandle: new Uint8Array([1]) });
    const cd = JSON.parse(new TextDecoder().decode(fromB64url(pk.clientDataJSON)));
    expect(cd).toMatchObject({ type: 'webauthn.create', challenge, origin, crossOrigin: false });
  });

  it('assertion terverifikasi oleh kunci publik — inti kebenaran passkey', async () => {
    const pk = await createPasskey({
      rpId, origin, challenge: b64url(new Uint8Array([1])), userHandle: new Uint8Array([5]),
    });
    const challenge = b64url(webcrypto.getRandomValues(new Uint8Array(32)));
    const a = await signAssertion({
      rpId, origin, challenge,
      privateKeyPkcs8: pk.privateKeyPkcs8, userHandle: b64url(new Uint8Array([5])), signCount: 3,
    });

    // Kunci publik dibangun ulang dari COSE yang kita simpan — persis seperti
    // yang dilakukan relying party dari data pendaftaran.
    const pub = await webcrypto.subtle.importKey('jwk', coseToJwk(fromB64url(pk.publicKeyCose)),
      { name: 'ECDSA', namedCurve: 'P-256' }, false, ['verify']);

    const signedBase = concatBytes(
      fromB64url(a.authenticatorData),
      new Uint8Array(await webcrypto.subtle.digest('SHA-256', fromB64url(a.clientDataJSON))),
    );
    const ok = await webcrypto.subtle.verify({ name: 'ECDSA', hash: 'SHA-256' }, pub,
      derSignatureToRaw(fromB64url(a.signature)), signedBase);
    expect(ok).toBe(true);
  });

  it('signCount SELALU naik (deteksi kloning oleh relying party)', async () => {
    const pk = await createPasskey({ rpId, origin, challenge: b64url(new Uint8Array([1])), userHandle: new Uint8Array([1]) });
    const a1 = await signAssertion({ rpId, origin, challenge: 'c', privateKeyPkcs8: pk.privateKeyPkcs8, userHandle: 'u', signCount: 7 });
    expect(a1.signCount).toBe(8);
    const ad = fromB64url(a1.authenticatorData);
    expect(Array.from(ad.slice(33))).toEqual([0, 0, 0, 8]);
  });

  it('assertion tidak menyertakan attested data (bendera AT mati)', async () => {
    const pk = await createPasskey({ rpId, origin, challenge: 'c', userHandle: new Uint8Array([1]) });
    const a = await signAssertion({ rpId, origin, challenge: 'c', privateKeyPkcs8: pk.privateKeyPkcs8, userHandle: 'u', signCount: 0 });
    const ad = fromB64url(a.authenticatorData);
    expect(ad).toHaveLength(37);
    expect(ad[32] & FLAG_AT).toBe(0);
  });

  it('setiap passkey memakai kunci & credentialId berbeda', async () => {
    const ids = new Set<string>();
    const keys = new Set<string>();
    for (let i = 0; i < 10; i++) {
      const pk = await createPasskey({ rpId, origin, challenge: 'c', userHandle: new Uint8Array([1]) });
      ids.add(pk.credentialId); keys.add(pk.privateKeyPkcs8);
    }
    expect(ids.size).toBe(10);
    expect(keys.size).toBe(10);
  });
});
