import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';
import type { ProxyOptions } from 'vite';

// During `npm run dev`, /engine-rest is proxied to the CIB seven engine
// (cib7/, port 8080) and /api to the business backend (backend/, port
// 8085) so the browser always talks to a same-origin URL (no CORS
// needed). In the Docker image, nginx performs the equivalent proxy
// (see nginx.conf).
//
// /api/public/** carries the public, unauthenticated confirmation and
// payment endpoints. /engine-rest/** is the CIB seven engine REST API
// and is always bearer-token authenticated. /registry/<entity> is a public
// list of the domain registry (PostgREST on its loopback port 9911), as
// nginx rewrites it: /rpc/list_<entity>, without the caller's token.
//
// `npm run dev:backoffice` (mode `backoffice`, port 5174) serves the back-office build and plays
// the internal ingress: it adds X-Backoffice-Ingress with BACKOFFICE_INGRESS_TOKEN, by default the
// services' dev default. The citizen dev server strips that header, like the public ingress.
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
        '/engine-rest': { target: 'http://localhost:8080', configure: ingress },
        '/api': { target: 'http://localhost:8085', configure: ingress },
        '/registry': {
          target: 'http://localhost:9911',
          rewrite: (path) => path.replace(/^\/registry\/([a-z][a-z0-9_]*)$/, '/rpc/list_$1'),
          // Like nginx: only GET of one plain list name is proxied; anything else is a 404.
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
