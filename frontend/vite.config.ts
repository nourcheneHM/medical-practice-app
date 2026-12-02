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
  test: {
    environment: "jsdom",
    globals: true,
    setupFiles: ["src/test/setup.ts"],
    // The optional AI assistant (G-33) adds menu entries: tests always run without it, whatever .env.local says.
    env: { VITE_ASSISTANT_ENABLED: "false" },
  },
});
