import { defineConfig } from 'vitest/config';

// Uji hanya menyasar FUNGSI MURNI (kripto, parser, generator, skoring) —
// lapisan yang paling berbahaya bila salah dan paling mudah diuji tanpa
// emulator Android. Uji UI/plugin native sengaja TIDAK dicakup di sini;
// itu ranah CI perangkat, dan mengaku menguji-nya akan menyesatkan.
export default defineConfig({
  test: {
    environment: 'node',
    include: ['tests/**/*.test.ts'],
    setupFiles: ['tests/setup.ts'],
    reporters: 'default',
  },
});
