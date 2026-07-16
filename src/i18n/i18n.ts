import { useSyncExternalStore } from 'react';
import { Preferences } from '@capacitor/preferences';
import { strings, Lang, LANGS } from './strings';

const KEY = 'app.lang';
let lang: Lang = 'id';
const listeners = new Set<() => void>();
const emit = () => listeners.forEach((l) => l());

let savedExists = false;

/** Muat bahasa tersimpan; bila belum ada, tebak dari bahasa perangkat
 *  (fallback 'en') TANPA menyimpannya — layar pilih bahasa pertama-buka yang
 *  memutuskan & menyimpan. @see needsLangPick */
export async function initLang(): Promise<void> {
  const saved = (await Preferences.get({ key: KEY })).value as Lang | null;
  if (saved && (LANGS as string[]).includes(saved)) { lang = saved; savedExists = true; }
  else {
    const dev = (navigator.language || 'en').slice(0, 2) as Lang;
    lang = (LANGS as string[]).includes(dev) ? dev : 'en';
  }
  emit();
}

/** true bila pengguna BELUM pernah memilih bahasa (pertama buka app). */
export function needsLangPick(): boolean { return !savedExists; }

export function getLang(): Lang { return lang; }

export async function setLang(l: Lang): Promise<void> {
  lang = l;
  savedExists = true;
  await Preferences.set({ key: KEY, value: l });
  emit();
}

/** Terjemahkan key dengan interpolasi {param}. Fallback: id → key mentah. */
export function t(key: string, params?: Record<string, string | number>): string {
  let s = strings[lang][key] ?? strings.id[key] ?? key;
  if (params) for (const k of Object.keys(params)) {
    s = s.split(`{${k}}`).join(String(params[k]));
  }
  return s;
}

function subscribe(cb: () => void) { listeners.add(cb); return () => { listeners.delete(cb); }; }

/** Hook: re-render komponen saat bahasa berubah. */
export function useT() {
  useSyncExternalStore(subscribe, getLang, getLang);
  return { t, lang: getLang(), setLang };
}
