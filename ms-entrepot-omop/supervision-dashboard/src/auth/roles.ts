import { decodeToken } from "./token";

/**
 * Roles that grant access to the supervision dashboard. ms-identite-ins emits the raw Role name in the
 * `roles` claim (e.g. "SUPER_ADMIN"); "ROLE_SUPER_ADMIN" is accepted too for tokens that carry the
 * internal Spring prefix.
 */
export const ROLES_SUPER_ADMIN = ["SUPER_ADMIN", "ROLE_SUPER_ADMIN"] as const;

/** True when the access token carries a super-admin role (decoding failure counts as no access). */
export function hasSuperAdminRole(token: string): boolean {
  try {
    const { roles } = decodeToken(token);
    return roles.some((role) => (ROLES_SUPER_ADMIN as readonly string[]).includes(role));
  } catch {
    return false;
  }
}
