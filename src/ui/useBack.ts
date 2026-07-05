import { useEffect, useRef } from 'react';
import { pushBackHandler } from '../services/backButton';

/**
 * Hook tombol Back perangkat: daftarkan handler selama komponen ter-mount.
 * Handler selalu membaca state terbaru (via ref), jadi aman dipakai dengan
 * useState tanpa perlu daftar dependensi.
 */
export function useBack(handler: () => boolean): void {
  const ref = useRef(handler);
  ref.current = handler;
  useEffect(() => pushBackHandler(() => ref.current()), []);
}
