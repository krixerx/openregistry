import { createTheme, type Theme } from '@mui/material/styles';

/**
 * MUI theme for the one place MUI still renders (the Incidents DataGrid).
 * MUI v5 computes hover and selection shades from concrete colour values, so
 * it cannot take `var(--primary)`; instead the theme reads the tokens'
 * resolved values from <html>. That picks up a
 * service pack's brand colours too, with no hex repeated here.
 * `fontFamily: inherit` keeps MUI text in the page font.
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

/** The token's value now on <html>, or undefined when no style sheet sets it (tests). */
function token(name: string): string | undefined {
  return getComputedStyle(document.documentElement).getPropertyValue(name).trim() || undefined;
}

/** Built on first use, after the pack's tokens are applied (before the first render). */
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
