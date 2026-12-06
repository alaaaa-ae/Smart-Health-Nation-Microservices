import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";

// Verification build used by the assistant checks: the API runs on 8006 so the
// stale instance that may hold 8005 is never in the loop.
export default defineConfig({
  plugins: [react()],
  server: {
    port: 5176,
    proxy: {
      "/api": "http://localhost:8006"
    }
  }
});
