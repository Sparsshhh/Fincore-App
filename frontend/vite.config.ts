import react from '@vitejs/plugin-react';
import { defineConfig } from 'vitest/config';

// In development the page is served by Vite (port 5173) and API calls are proxied to the Spring Boot app on 8080,
// so the browser sees one origin and no CORS is needed. In production `npm run build` writes dist/, which Maven
// packs into the jar as static files (see pom.xml), so the app and the API are again one origin.
export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    strictPort: true,
    proxy: { '/api': 'http://localhost:8080' },
  },
  build: {
    outDir: 'dist',
    emptyOutDir: true,
  },
  test: {
    environment: 'node',
    include: ['src/**/*.test.ts'],
    css: true, // styles.test.ts reads the stylesheet; without this Vitest hands it an empty one
  },
});
