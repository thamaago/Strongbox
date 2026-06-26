import { useSyncExternalStore } from 'react';
import { Preferences } from '@capacitor/preferences';
import { strings, Lang } from './strings';

const KEY = 'app.lang';
let lang: Lang = 'id';
const listeners = new Set<() => void>();
const emit = () => listeners.forEach((l) => l());

/** Muat bahasa tersimpan; default ke bahasa perangkat bila id/en, jika tidak 'id'. */
export async function initLang(): Promise<void> {
  const saved = (await Preferences.get({ key: KEY })).value as Lang | null;
  if (saved === 'id' || saved === 'en') { lang = saved; }
  else {
    const dev = (navigator.language || 'id').slice(0, 2);
    lang = dev === 'en' ? 'en' : 'id';
  }
  emit();
}

export function getLang(): Lang { return lang; }

export async function setLang(l: Lang): Promise<void> {
  lang = l;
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
