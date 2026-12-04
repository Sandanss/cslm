/// <reference types="vitest/config" />
import { defineConfig } from 'vitest/config';
import react from '@vitejs/plugin-react';
export default defineConfig({
    plugins: [react()],
    server: {
        port: 5173,
        host: true,
        proxy: {
            '/api': {
                target: process.env.VITE_DEV_API_TARGET || 'http://localhost:8080',
                changeOrigin: true,
            },
            // Google SSO's redirect dance (only active when cslm.sso.google.enabled=true on
            // the backend) - '/login/oauth2' is scoped to that exact prefix so it never
            // shadows the SPA's own '/login' route.
            '/oauth2': {
                target: process.env.VITE_DEV_API_TARGET || 'http://localhost:8080',
                changeOrigin: true,
            },
            '/login/oauth2': {
                target: process.env.VITE_DEV_API_TARGET || 'http://localhost:8080',
                changeOrigin: true,
            },
        },
    },
    preview: {
        port: 4173,
        host: true,
    },
    test: {
        environment: 'jsdom',
        setupFiles: ['./src/test/setup.ts'],
        css: true,
    },
});
