/**
 * Which portal this build is, fixed at build time by `VITE_PORTAL`: the citizen portal (default)
 * or the back office. Pages of the other portal are left out of the bundle.
 */
export const BACKOFFICE = import.meta.env.VITE_PORTAL === 'backoffice';
