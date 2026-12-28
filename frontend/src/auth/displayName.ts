/** The given or full name as the user typed it, because Keycloak lower-cases the username. */
export function displayNameOf(
  token: { given_name?: string; name?: string } | undefined,
  username: string,
): string {
  const given = token?.given_name?.trim();
  if (given) return given;
  const full = token?.name?.trim();
  return full || username;
}
