import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";

// Port 5178: http://localhost:5178/auth/callback is the return URL registered for the "g1-admin"
// login client in ms-identite-ins (dev profile). 5173-5177 are used by the other frontends.
export default defineConfig({
  plugins: [react()],
  server: { port: 5178, strictPort: true },
  preview: { port: 5178, strictPort: true },
});
