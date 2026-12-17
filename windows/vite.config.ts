import { fileURLToPath, URL } from 'node:url';
import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';
import tailwindcss from '@tailwindcss/vite';

export default defineConfig({
  plugins: [react(), tailwindcss()],
  resolve: {
    alias: {
      '@': fileURLToPath(new URL('./src', import.meta.url)),
      '@protocol': fileURLToPath(new URL('../protocol', import.meta.url)),
    },
  },
  clearScreen: false,
  server: {
    port: 1422,
    strictPort: true,
    fs: {
      allow: ['..'],
    },
  },
});
