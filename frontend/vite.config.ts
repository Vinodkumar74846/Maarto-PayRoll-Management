import { defineConfig } from "vite";
import { VitePWA } from "vite-plugin-pwa";

export default defineConfig({
  plugins: [
    VitePWA({
      strategies: "injectManifest",
      srcDir: "src",
      filename: "sw.ts",
      injectRegister: false,
      registerType: "prompt",
      includeAssets: ["icons/maarto-mark.png", "icons/maarto-name.png", "icons/maarto-app-32.png", "icons/maarto-app-180.png"],
      manifest: {
        name: "Maarto Payroll Management",
        short_name: "Maarto Payroll",
        description: "Secure payroll, attendance and payslips for Maarto employees.",
        start_url: "/",
        scope: "/",
        display: "standalone",
        display_override: ["standalone", "minimal-ui"],
        orientation: "any",
        background_color: "#f6f8f7",
        theme_color: "#ed5813",
        icons: [
          { src: "/icons/maarto-app-192.png", sizes: "192x192", type: "image/png" },
          { src: "/icons/maarto-app-512.png", sizes: "512x512", type: "image/png" },
          {
            src: "/icons/maarto-app-maskable.png",
            sizes: "512x512",
            type: "image/png",
            purpose: "maskable",
          },
        ],
      },
      injectManifest: {
        globPatterns: ["**/*.{js,css,html,ico,png,svg,woff,woff2}"],
        globIgnores: ["assets/Trend-*.js"],
        maximumFileSizeToCacheInBytes: 2 * 1024 * 1024,
      },
    }),
  ],
  server: { proxy: { "/api": "http://localhost:8080" } },
});
