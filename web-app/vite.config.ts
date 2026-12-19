import { fileURLToPath, URL } from "node:url";

import { defineConfig, loadEnv } from "vite";
import react from "@vitejs/plugin-react";
import tailwindcss from "@tailwindcss/vite";
import { VitePWA } from "vite-plugin-pwa";

import { createCatalogRuntimeCaching } from "./src/app/pwa/runtime-caching";
import * as path from "node:path";

export default defineConfig(({ mode }) => {
  const target = loadEnv(mode, process.cwd(), "VITE_INGREDIENT_DEMO_API_URL").VITE_INGREDIENT_DEMO_API_URL || "http://127.0.0.1:8096";
  try {
    const url = new URL(target);
    if (!["http:", "https:"].includes(url.protocol) || url.username || url.password || url.search || url.hash
        || url.pathname !== "/") throw new Error();
  } catch { throw new Error("VITE_INGREDIENT_DEMO_API_URL phải là origin HTTP(S), không có credentials/path/query."); }
  return {
  optimizeDeps: {
    include: ["jsbarcode"],
  },
  server: {
    proxy: {
      // Gọi API cùng origin với web để cookie phiên (SID, HttpOnly) được gửi kèm như ở prod.
      "/api": {
        target: loadEnv(mode, process.cwd(), "VITE_DEV_API_PROXY_TARGET").VITE_DEV_API_PROXY_TARGET || "http://localhost:8080",
        changeOrigin: false,
      },
      // Danh mục địa chỉ hành chính (AddressKit) không trả CORS: đi qua cùng origin như nginx ở prod.
      "/address-kit": {
        target: "https://production.cas.so",
        changeOrigin: true,
        secure: true,
      },
      "/ingredient-demo-api": {
        target,
        changeOrigin: true,
        rewrite: path => path.replace(/^\/ingredient-demo-api(?=\/|$)/, ""),
      },
    },
  },
  resolve: {
    alias: {
      "@": fileURLToPath(new URL("./src", import.meta.url)),
      "@hvt/api-client": path.resolve(__dirname, "./src/lib/api-client/api-error.ts"),
    },
  },
  plugins: [
    react(),
    tailwindcss(),
    /*
     * PWA: chỉ hoạt động ở bản build production (devOptions.enabled = false).
     * - Precache app shell (js/css/html/svg/png/woff2) để POS vẫn mở được khi
     *   mất mạng.
     * - Runtime cache NetworkFirst cho API danh mục sản phẩm: online lấy
     *   dữ liệu mới, offline (hoặc mạng chậm > 5s) trả bản đã cache.
     * - Không cache khách hàng/đơn hàng/thanh toán/health ping.
     */
    VitePWA({
      registerType: "autoUpdate",
      injectRegister: false,
      includeAssets: ["favicon.svg", "pwa-icon.svg"],
      manifest: {
        name: "Hương Vân Trà POS",
        short_name: "HVTra POS",
        description: "Bán hàng tại quầy Hương Vân Trà",
        lang: "vi",
        start_url: "/",
        display: "standalone",
        background_color: "#f7f8fb",
        theme_color: "#159734",
        icons: [
          { src: "pwa-192.png", sizes: "192x192", type: "image/png" },
          { src: "pwa-512.png", sizes: "512x512", type: "image/png" },
          {
            src: "pwa-512.png",
            sizes: "512x512",
            type: "image/png",
            purpose: "maskable",
          },
          { src: "pwa-icon.svg", sizes: "any", type: "image/svg+xml" },
        ],
      },
      workbox: {
        globPatterns: ["**/*.{js,css,html,svg,png,ico,woff,woff2}"],
        // Bundle POS lớn hơn ngưỡng 2MB mặc định của Workbox.
        maximumFileSizeToCacheInBytes: 6 * 1024 * 1024,
        cleanupOutdatedCaches: true,
        clientsClaim: true,
        skipWaiting: true,
        // Điều hướng tới /api/** (đăng nhập, callback Keycloak, đăng xuất) phải tới máy chủ,
        // không được service worker trả index.html.
        navigateFallbackDenylist: [/^\/api\//],
        runtimeCaching: createCatalogRuntimeCaching(),
      },
      devOptions: {
        enabled: false,
      },
    }),
  ],
  };
});
