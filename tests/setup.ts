// Polyfill API browser yang di produksi disediakan WebView Android, tetapi
// tidak ada di Node. Sengaja MINIMAL: hanya yang benar-benar dipakai kode uji,
// agar uji tetap menguji kode kita — bukan menguji polyfill.
import { DOMParser } from '@xmldom/xmldom';

if (typeof globalThis.atob !== 'function') {
  globalThis.atob = (b64: string) => Buffer.from(b64, 'base64').toString('binary');
}
if (typeof globalThis.btoa !== 'function') {
  globalThis.btoa = (bin: string) => Buffer.from(bin, 'binary').toString('base64');
}
// WebCrypto (crypto.subtle) sudah tersedia native di Node 18+, tidak di-polyfill.
(globalThis as unknown as { DOMParser: unknown }).DOMParser = DOMParser;
