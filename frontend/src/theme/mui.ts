import { createTheme, type Theme } from '@mui/material/styles';

/**
 * The theme of the one MUI table. MUI 5 calculates with colours and cannot take `var(--primary)`,
 * so it reads the values of the tokens.
 */
const PALETTE = {
  primary: '--primary',
  error: '--danger',
  backgroundDefault: '--bg',
  backgroundPaper: '--surface',
  textPrimary: '--text',
  textSecondary: '--muted',
  divider: '--border',
} as const;

let cached: Theme | undefined;

/** Undefined in tests, which have no style sheet. */
function token(name: string): string | undefined {
  return getComputedStyle(document.documentElement).getPropertyValue(name).trim() || undefined;
}

/** Built on first use, when the tokens of the branding are there. */
export function muiTheme(): Theme {
  if (cached) return cached;
  const v = Object.fromEntries(
    Object.entries(PALETTE).map(([key, name]) => [key, token(name)]),
  ) as Record<keyof typeof PALETTE, string | undefined>;
  cached = createTheme({
    palette: {
      mode: 'light',
      ...(v.primary && { primary: { main: v.primary } }),
      ...(v.error && { error: { main: v.error } }),
      background: {
        ...(v.backgroundDefault && { default: v.backgroundDefault }),
        ...(v.backgroundPaper && { paper: v.backgroundPaper }),
      },
      text: {
        ...(v.textPrimary && { primary: v.textPrimary }),
        ...(v.textSecondary && { secondary: v.textSecondary }),
      },
      ...(v.divider && { divider: v.divider }),
    },
    typography: { fontFamily: 'inherit' },
    shape: { borderRadius: 4 },
  });
  return cached;
}
