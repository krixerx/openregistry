import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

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
export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    proxy: {
      '/engine-rest': 'http://localhost:8080',
      '/api': 'http://localhost:8085',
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
});
