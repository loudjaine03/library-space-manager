import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";

// Dev server: http://localhost:5173/?ws=7001 talks to the client whose
// WebSocket API listens on port 7001.
export default defineConfig({
  plugins: [react()],
  server: { port: 5173 },
});
