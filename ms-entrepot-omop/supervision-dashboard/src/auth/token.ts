import type { TokenClaims } from "../types/auth";

export interface DecodedToken {
  claims: TokenClaims;
  roles: string[];
}

/**
 * Reads the claims of an access token. The token is obtained from ./oidc (getValidAccessToken);
 * this module only decodes it, it never stores nor mints one.
 */
export function decodeToken(token: string): DecodedToken {
  const segments = token.split(".");
  if (segments.length !== 3 || !segments[1]) {
    throw new Error("Invalid JWT structure.");
  }

  const encodedPayload = segments[1].replace(/-/g, "+").replace(/_/g, "/");
  const paddedPayload = encodedPayload.padEnd(
    encodedPayload.length + ((4 - (encodedPayload.length % 4)) % 4),
    "=",
  );

  let payload: unknown;
  try {
    const binaryPayload = window.atob(paddedPayload);
    const payloadBytes = Uint8Array.from(binaryPayload, (character) =>
      character.charCodeAt(0),
    );
    payload = JSON.parse(new TextDecoder().decode(payloadBytes));
  } catch {
    throw new Error("Invalid JWT payload.");
  }

  if (!isTokenClaims(payload)) {
    throw new Error("Invalid JWT claims.");
  }

  const roleClaim = payload.roles;
  if (roleClaim === undefined) {
    return { claims: payload, roles: [] };
  }
  if (typeof roleClaim === "string") {
    return { claims: payload, roles: [roleClaim] };
  }
  if (Array.isArray(roleClaim) && roleClaim.every((role) => typeof role === "string")) {
    return { claims: payload, roles: roleClaim };
  }

  throw new Error("Invalid roles claim.");
}

function isTokenClaims(value: unknown): value is TokenClaims {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}
