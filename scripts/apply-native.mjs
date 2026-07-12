// scripts/apply-native.mjs
// Menyalin file native kustom ke project Android yang di-generate `npx cap add android`,
// lalu menambal Gradle seminimal mungkin untuk mengaktifkan Kotlin + dependensi.
// Idempotent: aman dijalankan ulang.

import { promises as fs } from 'node:fs';
import path from 'node:path';

const ROOT = process.cwd();
const NATIVE = path.join(ROOT, 'native');
const ANDROID = path.join(ROOT, 'android');
const PKG_PATH = path.join('com', 'strongbox', 'vault');
const JAVA_DIR = path.join(ANDROID, 'app', 'src', 'main', 'java', PKG_PATH);
const RES_DIR = path.join(ANDROID, 'app', 'src', 'main', 'res');
const KOTLIN_VERSION = '2.2.20'; // WAJIB selaras Capacitor 8 (Kotlin 2.x); KGP 1.9 tak bisa membaca metadata Kotlin 2

const log = (m) => console.log(`[apply-native] ${m}`);

async function exists(p) { try { await fs.access(p); return true; } catch { return false; } }
async function copyDir(src, dst) {
  await fs.mkdir(dst, { recursive: true });
  for (const e of await fs.readdir(src, { withFileTypes: true })) {
    const s = path.join(src, e.name); const d = path.join(dst, e.name);
    if (e.isDirectory()) await copyDir(s, d);
    else await fs.copyFile(s, d);
  }
}

async function patchFile(file, label, transform) {
  const before = await fs.readFile(file, 'utf8');
  const after = transform(before);
  if (after !== before) { await fs.writeFile(file, after); log(`patched ${label}`); }
  else log(`${label} already patched / no change`);
}

async function main() {
  if (!(await exists(ANDROID))) throw new Error('android/ belum ada — jalankan `npx cap add android` dulu.');

  // 1) Kotlin sources → package dir; hapus MainActivity.java bawaan.
  await fs.mkdir(JAVA_DIR, { recursive: true });
  await copyDir(path.join(NATIVE, 'java', PKG_PATH), JAVA_DIR);
  const genMain = path.join(JAVA_DIR, 'MainActivity.java');
  if (await exists(genMain)) { await fs.rm(genMain); log('removed generated MainActivity.java'); }
  log('copied Kotlin sources');

  // 2) AndroidManifest + seluruh res (xml, ikon mipmap, splash)
  await fs.copyFile(path.join(NATIVE, 'AndroidManifest.xml'),
    path.join(ANDROID, 'app', 'src', 'main', 'AndroidManifest.xml'));
  await copyDir(path.join(NATIVE, 'res'), RES_DIR);
  // buang splash default template agar splash Strongbox yang menang di semua densitas
  for (const e of await fs.readdir(RES_DIR, { withFileTypes: true })) {
    if (e.isDirectory() && /^drawable-(land|port)-/.test(e.name)) {
      await fs.rm(path.join(RES_DIR, e.name), { recursive: true, force: true });
    }
  }
  log('copied manifest + res (xml, mipmap icons, splash)');

  // 3) variables.gradle: biarkan default Capacitor 6 (minSdk 23 — floor library
  //    capacitor-android, compileSdk 34, targetSdk 34). Tidak ditambal agar
  //    kompatibel dengan AGP 8.2 bawaan Capacitor 6.

  // 4) root build.gradle → tambah classpath Kotlin Gradle plugin.
  //    Regex utama menyisipkan di sebelah classpath AGP; bila format template
  //    berubah, fallback: prepend blok buildscript utuh (Gradle mengizinkan
  //    beberapa blok buildscript).
  const rootGradle = path.join(ANDROID, 'build.gradle');
  await patchFile(rootGradle, 'android/build.gradle (kotlin classpath)', (s) => {
    if (s.includes('kotlin-gradle-plugin')) return s;
    const patched = s.replace(
      /(classpath\s+['"]com\.android\.tools\.build:gradle:[^'"]+['"])/,
      `$1\n        classpath "org.jetbrains.kotlin:kotlin-gradle-plugin:${KOTLIN_VERSION}"`,
    );
    if (patched !== s) return patched;
    return `buildscript {\n    repositories { google(); mavenCentral() }\n    dependencies { classpath "org.jetbrains.kotlin:kotlin-gradle-plugin:${KOTLIN_VERSION}" }\n}\n` + s;
  });

  // 5) app/build.gradle → apply plugin Kotlin + apply from strongbox.gradle.
  //    Template Capacitor bisa memakai format lama (`apply plugin: '...'`) ATAU
  //    plugins DSL (`plugins { id '...' }`) — dukung keduanya.
  const appGradle = path.join(ANDROID, 'app', 'build.gradle');
  await patchFile(appGradle, 'app/build.gradle (kotlin + deps)', (s) => {
    let out = s;
    if (!out.includes('org.jetbrains.kotlin.android')) {
      const legacy = /(apply plugin:\s*['"]com\.android\.application['"])/;
      const dsl = /(plugins\s*\{[^}]*?id\s+['"]com\.android\.application['"][^\n]*)/;
      if (legacy.test(out)) {
        out = out.replace(legacy, `$1\napply plugin: 'org.jetbrains.kotlin.android'`);
      } else if (dsl.test(out)) {
        out = out.replace(dsl, `$1\n    id 'org.jetbrains.kotlin.android'`);
      }
    }
    if (!out.includes('native/strongbox.gradle')) {
      out += `\napply from: "${'${rootDir}'}/../native/strongbox.gradle"\n`;
    }
    return out;
  });

  // 6) Assertion keras — kegagalan patch harus MELEDAK di CI, bukan senyap
  //    (pelajaran: replace berbasis teks bisa gagal tanpa suara).
  const rootNow = await fs.readFile(rootGradle, 'utf8');
  const appNow = await fs.readFile(appGradle, 'utf8');
  const problems = [];
  if (!rootNow.includes('kotlin-gradle-plugin')) problems.push('root build.gradle tanpa kotlin-gradle-plugin');
  if (!appNow.includes('org.jetbrains.kotlin.android')) problems.push('app build.gradle tanpa plugin kotlin.android');
  if (!appNow.includes('native/strongbox.gradle')) problems.push('app build.gradle tanpa apply strongbox.gradle');
  if (problems.length) {
    console.error('── kepala android/build.gradle ──');
    console.error(rootNow.split('\n').slice(0, 25).join('\n'));
    console.error('── kepala app/build.gradle ──');
    console.error(appNow.split('\n').slice(0, 25).join('\n'));
    throw new Error('apply-native GAGAL: ' + problems.join('; '));
  }

  log('done.');
}

main().catch((e) => { console.error(e); process.exit(1); });
