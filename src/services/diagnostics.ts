// Diagnostics — jembatan ke DiagnosticsPlugin.kt: melihat, menyalin, dan
// membagikan log diagnosa autofill DARI DALAM APLIKASI (tanpa adb).
// Log hanya berisi metadata (tak ada rahasia), jadi aman disalin/dibagikan.
import { registerPlugin } from '@capacitor/core';

export interface DiagnosticsPlugin {
  getState(): Promise<{ enabled: boolean; hasLog: boolean; sizeBytes: number }>;
  read(): Promise<{ text: string }>;
  enable(): Promise<void>;
  disable(): Promise<void>;
  clear(): Promise<void>;
}

export const Diagnostics = registerPlugin<DiagnosticsPlugin>('Diagnostics');
