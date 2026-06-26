import type { CapacitorConfig } from '@capacitor/cli';

const config: CapacitorConfig = {
  appId: 'com.securepocket.vault',
  appName: 'Pocket',
  webDir: 'dist',
  android: {
    // Mencegah teks rahasia ikut sistem autofill webview (kita pakai vault sendiri).
    allowMixedContent: false,
  },
};

export default config;
