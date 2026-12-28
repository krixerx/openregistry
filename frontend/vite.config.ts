import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';
import type { ProxyOptions } from 'vite';

// The dev server proxies like nginx.conf. In mode `backoffice` it also plays the internal ingress,
// whose header the citizen server strips.
const INGRESS_HEADER = 'x-backoffice-ingress';

export default defineConfig(({ mode }) => {
  const backoffice = mode === 'backoffice';
  const ingress: ProxyOptions['configure'] = (proxy) =>
    proxy.on('proxyReq', (req) => {
      req.removeHeader(INGRESS_HEADER);
      if (backoffice) {
        req.setHeader(
          INGRESS_HEADER,
          process.env.BACKOFFICE_INGRESS_TOKEN ?? 'backoffice-ingress-token-change-me',
        );
      }
    });
  return {
    plugins: [react()],
    define: backoffice ? { 'import.meta.env.VITE_PORTAL': JSON.stringify('backoffice') } : {},
    server: {
      port: backoffice ? 5174 : 5173,
      strictPort: true,
      proxy: {
        '/api': { target: 'http://localhost:8101', configure: ingress },
        '/registry': {
          target: 'http://localhost:9911',
          rewrite: (path) => path.replace(/^\/registry\/([a-z][a-z0-9_]*)$/, '/rpc/list_$1'),
          // Only GET of one plain list name; anything else is a 404.
          bypass: (req) =>
            req.method === 'GET' &&
            /^\/registry\/[a-z][a-z0-9_]{0,62}$/.test((req.url ?? '').split('?')[0])
              ? undefined
              : false,
          configure: (proxy) => {
            proxy.on('proxyReq', (req) => {
              req.removeHeader('authorization');
              req.removeHeader('cookie');
            });
          },
        },
      },
    },
  };
});
