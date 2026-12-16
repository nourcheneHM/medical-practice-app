/// <reference types="vitest/config" />
import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";

export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    strictPort: true, // the backend CORS allows exactly http://localhost:5173
    host: "localhost", // this laptop only: no firewall prompt
  },
  // Demo through a Cloudflare quick tunnel: "npm run preview" serves the build and forwards /api to the backend,
  // so the site and the API share one public address (build with VITE_API_URL empty).
  preview: {
    port: 4173,
    strictPort: true,
    host: "localhost",
    allowedHosts: [".trycloudflare.com"],
    proxy: { "/api": "http://localhost:8080" },
  },
  test: {
    environment: "jsdom",
    // Vitest gives each worker a fixed 60 s to start: with one per core, a busy PC misses it and drops test files.
    maxWorkers: 2,
    globals: true,
    setupFiles: ["src/test/setup.ts"],
    // The optional AI assistant (G-33) adds menu entries: tests always run without it, whatever .env.local says.
    env: { VITE_ASSISTANT_ENABLED: "false" },
  },
});
