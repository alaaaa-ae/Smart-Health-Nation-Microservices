import { defineConfig, loadEnv } from 'vite';
import react from '@vitejs/plugin-react';

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), '');
  const s2Target = env.VITE_S2_URL || 'http://localhost:8082';
  const s1Target = env.VITE_S1_URL || 'http://localhost:8009';
  const g1Target = env.VITE_G1_ISSUER || 'http://localhost:8001';

  return {
    plugins: [react()],
    server: {
      port: 5174,
      proxy: {
        '/api/v1/certification': { target: s2Target, changeOrigin: true },
        '/dev': { target: s2Target, changeOrigin: true },
        '/api/v1/ai-grc': { target: s1Target, changeOrigin: true },
        '/oauth2': { target: g1Target, changeOrigin: true },
      },
    },
    test: {
      environment: 'jsdom',
      globals: true,
      setupFiles: ['./src/testSetup.ts'],
    },
  };
});
