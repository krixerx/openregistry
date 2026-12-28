/** The audience every token must have. The engine and the backend read the same variable. */
export const REQUIRED_AUDIENCE = process.env.KEYCLOAK_REST_AUDIENCE || 'openregistry-rest-api';
