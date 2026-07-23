// Inti WebAuthn/FIDO2 — pembuatan & penggunaan PASSKEY.
//
// Semua kripto berjalan lokal lewat WebCrypto: pasangan kunci ECDSA P-256
// (algoritma COSE -7 / ES256, satu-satunya yang WAJIB didukung semua relying
// party). Kunci privat diekspor PKCS#8 lalu disimpan di tabel `passkeys` di
// dalam vault SQLCipher — jadi ia terlindungi lapisan yang sama dengan sandi,
// dan tak pernah meninggalkan perangkat.
//
// Yang diimplementasikan di sini adalah bagian yang TIDAK bergantung Android:
// struktur data biner WebAuthn. Lapisan Credential Manager (yang menyalurkan
// permintaan dari aplikasi/browser lain) ada di sisi native dan memanggil
// fungsi-fungsi ini.
//
// Rujukan struktur: W3C WebAuthn Level 2 §6.1 (authenticator data),
// §6.5.2 (attested credential data), RFC 8949 (CBOR), RFC 8152 (COSE).

// ───────────────────────── util biner ─────────────────────────

export function concatBytes(...parts: Uint8Array[]): Uint8Array {
  const total = parts.reduce((n, p) => n + p.length, 0);
  const out = new Uint8Array(total);
  let o = 0;
  for (const p of parts) { out.set(p, o); o += p.length; }
  return out;
}

/** base64url TANPA padding — encoding baku seluruh WebAuthn. */
export function b64url(bytes: Uint8Array): string {
  let bin = '';
  for (const b of bytes) bin += String.fromCharCode(b);
  return btoa(bin).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

export function fromB64url(s: string): Uint8Array {
  const pad = s.replace(/-/g, '+').replace(/_/g, '/');
  const bin = atob(pad + '='.repeat((4 - (pad.length % 4)) % 4));
  const out = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
  return out;
}

const utf8 = (s: string) => new TextEncoder().encode(s);

// ───────────────────────── CBOR (subset penulis) ─────────────────────────
// Hanya jenis yang dipakai WebAuthn: unsigned/negative int, byte string,
// text string, array, map. Deterministik (panjang terpendek), sesuai
// syarat CTAP2 canonical CBOR.

function cborHead(major: number, value: number): Uint8Array {
  if (value < 24) return new Uint8Array([(major << 5) | value]);
  if (value < 0x100) return new Uint8Array([(major << 5) | 24, value]);
  if (value < 0x10000) return new Uint8Array([(major << 5) | 25, value >> 8, value & 0xff]);
  return new Uint8Array([(major << 5) | 26, (value >>> 24) & 0xff, (value >>> 16) & 0xff, (value >>> 8) & 0xff, value & 0xff]);
}

export type CborValue =
  | number | string | Uint8Array | CborValue[] | Map<CborValue, CborValue>;

export function cborEncode(v: CborValue): Uint8Array {
  if (typeof v === 'number') {
    if (!Number.isInteger(v)) throw new Error('cbor: hanya integer');
    return v >= 0 ? cborHead(0, v) : cborHead(1, -v - 1);
  }
  if (typeof v === 'string') return concatBytes(cborHead(3, utf8(v).length), utf8(v));
  if (v instanceof Uint8Array) return concatBytes(cborHead(2, v.length), v);
  if (Array.isArray(v)) return concatBytes(cborHead(4, v.length), ...v.map(cborEncode));
  if (v instanceof Map) {
    const parts: Uint8Array[] = [cborHead(5, v.size)];
    for (const [k, val] of v) { parts.push(cborEncode(k), cborEncode(val)); }
    return concatBytes(...parts);
  }
  throw new Error('cbor: tipe tak didukung');
}

// ───────────────────────── COSE ─────────────────────────

/**
 * Kunci publik EC2 dalam format COSE_Key (RFC 8152 §7):
 *   1:2 (kty EC2) · 3:-7 (alg ES256) · -1:1 (crv P-256) · -2:x · -3:y
 */
export function coseFromJwk(jwk: JsonWebKey): Uint8Array {
  if (!jwk.x || !jwk.y) throw new Error('jwk EC tidak lengkap');
  const m = new Map<CborValue, CborValue>();
  m.set(1, 2);
  m.set(3, -7);
  m.set(-1, 1);
  m.set(-2, fromB64url(jwk.x));
  m.set(-3, fromB64url(jwk.y));
  return cborEncode(m);
}

/**
 * Kebalikan coseFromJwk: baca COSE_Key EC2 → JWK publik.
 * Dipakai untuk memverifikasi/mengekspor passkey tanpa menebak offset biner.
 * Dekoder sengaja MINIMAL: hanya map berkunci integer kecil dengan nilai
 * integer/byte-string — tepat bentuk COSE_Key, bukan CBOR umum.
 */
export function coseToJwk(cose: Uint8Array): JsonWebKey {
  let o = 0;
  const readHead = (): { major: number; value: number } => {
    const b = cose[o++];
    const major = b >> 5;
    const low = b & 0x1f;
    let value = low;
    if (low === 24) value = cose[o++];
    else if (low === 25) { value = (cose[o] << 8) | cose[o + 1]; o += 2; }
    else if (low === 26) { value = ((cose[o] << 24) | (cose[o + 1] << 16) | (cose[o + 2] << 8) | cose[o + 3]) >>> 0; o += 4; }
    else if (low > 26) throw new Error('cose: bentuk tak didukung');
    return { major, value };
  };
  const readValue = (): number | Uint8Array => {
    const h = readHead();
    if (h.major === 0) return h.value;
    if (h.major === 1) return -h.value - 1;
    if (h.major === 2) { const v = cose.slice(o, o + h.value); o += h.value; return v; }
    throw new Error('cose: tipe nilai tak didukung');
  };

  const head = readHead();
  if (head.major !== 5) throw new Error('cose: bukan map');
  const entries = new Map<number, number | Uint8Array>();
  for (let i = 0; i < head.value; i++) {
    const k = readValue();
    const v = readValue();
    if (typeof k !== 'number') throw new Error('cose: kunci harus integer');
    entries.set(k, v);
  }

  const kty = entries.get(1);
  const crv = entries.get(-1);
  const x = entries.get(-2);
  const y = entries.get(-3);
  if (kty !== 2 || crv !== 1) throw new Error('cose: hanya EC2 P-256 yang didukung');
  if (!(x instanceof Uint8Array) || !(y instanceof Uint8Array)) throw new Error('cose: koordinat hilang');
  return { kty: 'EC', crv: 'P-256', x: b64url(x), y: b64url(y) };
}

// ───────────────────────── authenticatorData ─────────────────────────

export const FLAG_UP = 0x01;   // user present
export const FLAG_UV = 0x04;   // user verified (biometrik/PIN)
export const FLAG_BE = 0x08;   // backup eligible
export const FLAG_BS = 0x10;   // backup state (tersinkron)
export const FLAG_AT = 0x40;   // attested credential data disertakan

async function sha256(data: Uint8Array): Promise<Uint8Array> {
  return new Uint8Array(await crypto.subtle.digest('SHA-256', data as unknown as BufferSource));
}

function be32(n: number): Uint8Array {
  return new Uint8Array([(n >>> 24) & 0xff, (n >>> 16) & 0xff, (n >>> 8) & 0xff, n & 0xff]);
}

/**
 * authenticatorData = rpIdHash[32] ‖ flags[1] ‖ signCount[4] ‖ (attestedCredentialData?)
 * attestedCredentialData = aaguid[16] ‖ credIdLen[2] ‖ credId ‖ COSEPublicKey
 */
export async function buildAuthData(opts: {
  rpId: string; flags: number; signCount: number;
  attested?: { aaguid: Uint8Array; credentialId: Uint8Array; coseKey: Uint8Array };
}): Promise<Uint8Array> {
  const parts: Uint8Array[] = [
    await sha256(utf8(opts.rpId)),
    new Uint8Array([opts.flags & 0xff]),
    be32(opts.signCount),
  ];
  if (opts.attested) {
    const { aaguid, credentialId, coseKey } = opts.attested;
    if (aaguid.length !== 16) throw new Error('aaguid harus 16 byte');
    parts.push(aaguid, new Uint8Array([credentialId.length >> 8, credentialId.length & 0xff]),
      credentialId, coseKey);
  }
  return concatBytes(...parts);
}

// ───────────────────────── pembuatan & assertion ─────────────────────────

/**
 * AAGUID nol = authenticator tak mengidentifikasi dirinya sebagai model
 * tertentu. Ini pasangan yang benar untuk attestation "none": kita tidak
 * mengklaim sertifikasi perangkat keras apa pun, dan tak ada RP yang bisa
 * memakai AAGUID untuk memfilter/mendiskriminasi passkey ini.
 */
export const AAGUID_NONE = new Uint8Array(16);

export interface NewPasskey {
  credentialId: string;        // base64url
  privateKeyPkcs8: string;     // base64url — disimpan terenkripsi di vault
  publicKeyCose: string;       // base64url
  attestationObject: string;   // base64url — dikembalikan ke RP
  clientDataJSON: string;      // base64url
  authenticatorData: string;   // base64url
}

export function buildClientDataJSON(opts: {
  type: 'webauthn.create' | 'webauthn.get';
  challenge: string;           // base64url dari RP
  origin: string;
  crossOrigin?: boolean;
}): Uint8Array {
  // Urutan field sengaja mengikuti contoh spesifikasi; RP menghitung ulang
  // hash-nya dari byte MENTAH yang kita kirim, jadi yang penting konsisten.
  return utf8(JSON.stringify({
    type: opts.type,
    challenge: opts.challenge,
    origin: opts.origin,
    crossOrigin: opts.crossOrigin ?? false,
  }));
}

/** Buat passkey baru (registrasi WebAuthn / navigator.credentials.create). */
export async function createPasskey(opts: {
  rpId: string; origin: string; challenge: string;
  userHandle: Uint8Array; userVerified?: boolean;
}): Promise<NewPasskey> {
  const pair = await crypto.subtle.generateKey(
    { name: 'ECDSA', namedCurve: 'P-256' }, true, ['sign', 'verify']) as CryptoKeyPair;

  const jwk = await crypto.subtle.exportKey('jwk', pair.publicKey);
  const coseKey = coseFromJwk(jwk);
  const pkcs8 = new Uint8Array(await crypto.subtle.exportKey('pkcs8', pair.privateKey));

  // credentialId acak 32 byte: cukup panjang agar tak bisa ditebak, dan
  // discoverable (RP tidak perlu menyimpan daftar id).
  const credentialId = crypto.getRandomValues(new Uint8Array(32));

  const flags = FLAG_UP | (opts.userVerified === false ? 0 : FLAG_UV) | FLAG_AT | FLAG_BE | FLAG_BS;
  const authData = await buildAuthData({
    rpId: opts.rpId, flags, signCount: 0,
    attested: { aaguid: AAGUID_NONE, credentialId, coseKey },
  });

  // attestationObject = { fmt: "none", attStmt: {}, authData }
  const att = new Map<CborValue, CborValue>();
  att.set('fmt', 'none');
  att.set('attStmt', new Map<CborValue, CborValue>());
  att.set('authData', authData);

  return {
    credentialId: b64url(credentialId),
    privateKeyPkcs8: b64url(pkcs8),
    publicKeyCose: b64url(coseKey),
    attestationObject: b64url(cborEncode(att)),
    clientDataJSON: b64url(buildClientDataJSON({ type: 'webauthn.create', challenge: opts.challenge, origin: opts.origin })),
    authenticatorData: b64url(authData),
  };
}

export interface Assertion {
  authenticatorData: string;
  clientDataJSON: string;
  signature: string;
  userHandle: string;
  signCount: number;
}

/**
 * Tanda tangani permintaan login (navigator.credentials.get).
 * Tanda tangan dibuat atas: authenticatorData ‖ SHA-256(clientDataJSON).
 */
export async function signAssertion(opts: {
  rpId: string; origin: string; challenge: string;
  privateKeyPkcs8: string; userHandle: string;
  signCount: number; userVerified?: boolean;
}): Promise<Assertion> {
  const key = await crypto.subtle.importKey(
    'pkcs8', fromB64url(opts.privateKeyPkcs8) as unknown as BufferSource,
    { name: 'ECDSA', namedCurve: 'P-256' }, false, ['sign']);

  // signCount WAJIB naik: RP memakainya untuk mendeteksi authenticator kloningan.
  const nextCount = opts.signCount + 1;
  const flags = FLAG_UP | (opts.userVerified === false ? 0 : FLAG_UV) | FLAG_BE | FLAG_BS;
  const authData = await buildAuthData({ rpId: opts.rpId, flags, signCount: nextCount });

  const clientDataJSON = buildClientDataJSON({ type: 'webauthn.get', challenge: opts.challenge, origin: opts.origin });
  const signed = concatBytes(authData, await sha256(clientDataJSON));

  // WebCrypto menghasilkan tanda tangan ECDSA "raw" (r‖s, 64 byte); WebAuthn
  // menuntut DER. Konversi WAJIB — tanpa ini setiap verifikasi RP gagal.
  const raw = new Uint8Array(await crypto.subtle.sign(
    { name: 'ECDSA', hash: 'SHA-256' }, key, signed as unknown as BufferSource));

  return {
    authenticatorData: b64url(authData),
    clientDataJSON: b64url(clientDataJSON),
    signature: b64url(rawSignatureToDer(raw)),
    userHandle: opts.userHandle,
    signCount: nextCount,
  };
}

/** ECDSA (r‖s) 64 byte → DER SEQUENCE{INTEGER r, INTEGER s}. */
export function rawSignatureToDer(raw: Uint8Array): Uint8Array {
  if (raw.length !== 64) throw new Error('tanda tangan raw harus 64 byte');
  const enc = (v: Uint8Array): Uint8Array => {
    let i = 0;
    while (i < v.length - 1 && v[i] === 0) i++;      // buang nol di depan
    let body: Uint8Array = new Uint8Array(v.slice(i));
    if (body[0] & 0x80) body = concatBytes(new Uint8Array([0]), body); // jaga tetap positif
    return concatBytes(new Uint8Array([0x02, body.length]), body);
  };
  const r = enc(raw.slice(0, 32));
  const s = enc(raw.slice(32));
  return concatBytes(new Uint8Array([0x30, r.length + s.length]), r, s);
}

/** DER → raw (r‖s), untuk verifikasi lewat WebCrypto. */
export function derSignatureToRaw(der: Uint8Array): Uint8Array {
  if (der[0] !== 0x30) throw new Error('bukan DER SEQUENCE');
  let o = 2;
  const read = (): Uint8Array => {
    if (der[o] !== 0x02) throw new Error('bukan INTEGER');
    const len = der[o + 1];
    let v = der.slice(o + 2, o + 2 + len);
    o += 2 + len;
    while (v.length > 32 && v[0] === 0) v = v.slice(1);
    return concatBytes(new Uint8Array(32 - v.length), v);
  };
  return concatBytes(read(), read());
}
