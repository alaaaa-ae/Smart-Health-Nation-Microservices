import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";

export default defineConfig({
  plugins: [react()],
  server: {
    port: 5175,
    strictPort: true,
    proxy: {
      // Le service ms-entrepot-omop sert tous ses endpoints sous /api/v1/entrepot
      // et la gateway ne réécrit pas les chemins : proxy sans rewrite.
      "/api/v1/entrepot": {
        target: "http://localhost:8006",
        changeOrigin: true,
      },
    },
  },
});
