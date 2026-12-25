import { defineConfig } from "vite";

// `vite build` makes the page for the app: Gradle bundles world/dist/app. `vite` serves the browser preview.
export default defineConfig({
  base: "./",
  publicDir: false,
  // view.json is shared with app/core.
  server: { fs: { allow: [".."] } },
  build: {
    target: "es2023",
    outDir: "dist/app/world",
    emptyOutDir: true,
    modulePreload: false,
    chunkSizeWarningLimit: 1000,
    rolldownOptions: { input: "app.html" },
  },
});
