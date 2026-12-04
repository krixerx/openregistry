/**
 * Keycloak always lower-cases `preferred_username`, so the header shows the
 * account's given name (or full name) with the capitalisation the user typed;
 * the lower-case username stays the key for assignees and starters.
 */
export function displayNameOf(
  token: { given_name?: string; name?: string } | undefined,
  username: string,
): string {
  const given = token?.given_name?.trim();
  if (given) return given;
  const full = token?.name?.trim();
  return full || username;
}
