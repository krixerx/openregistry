/// <reference types="vite/client" />

interface ImportMetaEnv {
  readonly VITE_KEYCLOAK_URL?: string;
  readonly VITE_KEYCLOAK_REALM?: string;
  readonly VITE_KEYCLOAK_CLIENT_ID?: string;
  readonly VITE_PORTAL?: string;
}

interface ImportMeta {
  readonly env: ImportMetaEnv;
}

// Written to /env.js by docker/40-runtime-env.sh when the container starts.
interface Window {
  __ENV__?: {
    KEYCLOAK_URL?: string;
    KEYCLOAK_REALM?: string;
    KEYCLOAK_CLIENT_ID?: string;
    // `DEMO_BANNER` set to `false` hides the demo note.
    MAILPIT_URL?: string;
    DEMO_BANNER?: string;
  };
}
