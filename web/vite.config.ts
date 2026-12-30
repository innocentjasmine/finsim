import path from "node:path";
import react from "@vitejs/plugin-react";
import { configDefaults, defineConfig } from "vitest/config";

const apiTarget = process.env.VITE_API_TARGET ?? "http://localhost:8080";
const basePath = process.env.VITE_BASE_PATH || "/";
const siteUrl = (process.env.VITE_SITE_URL || "https://finsim.mhnuk2007.tech").replace(
  /\/+$/,
  "",
);

export default defineConfig({
  base: basePath,
  plugins: [
    react(),
    {
      name: "finsim-site-url-html",
      transformIndexHtml(html) {
        return siteUrl === "https://finsim.mhnuk2007.tech"
          ? html
          : html.replaceAll("https://finsim.mhnuk2007.tech", siteUrl);
      },
    },
  ],
  test: {
    setupFiles: ["./src/test/setup.ts"],
    restoreMocks: true,
    exclude: [...configDefaults.exclude, "e2e/**"],
  },
  resolve: {
    alias: {
      "@": path.resolve(__dirname, "./src"),
    },
  },
  build: {
    rollupOptions: {
      output: {
        manualChunks(id) {
          if (id.includes("@xyflow")) {
            return "xyflow";
          }
          if (id.includes("@tanstack")) {
            return "tanstack-query";
          }
          if (id.includes("lucide-react")) {
            return "lucide";
          }
        },
      },
    },
  },
  server: {
    port: 3000,
    proxy: {
      "/api": {
        target: apiTarget,
        changeOrigin: true,
      },
      "/actuator": {
        target: apiTarget,
        changeOrigin: true,
      },
    },
  },
});
