/** Set at build time by `VITE_PORTAL`, so the pages of the other portal are not in the bundle. */
export const BACKOFFICE = import.meta.env.VITE_PORTAL === 'backoffice';
