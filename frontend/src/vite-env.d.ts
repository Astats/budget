/// <reference types="vite/client" />

interface ImportMetaEnv {
  /** Spring OIDC client registration id used for sign-in (default `keycloak`). */
  readonly VITE_OIDC_REGISTRATION_ID?: string;
}

interface ImportMeta {
  readonly env: ImportMetaEnv;
}
