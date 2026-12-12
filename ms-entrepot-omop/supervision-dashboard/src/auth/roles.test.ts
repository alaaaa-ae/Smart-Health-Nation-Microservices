import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { hasSuperAdminRole, ROLES_SUPER_ADMIN } from "./roles";

function base64url(value: string): string {
  return btoa(value).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

/** Builds an unsigned JWT-shaped token carrying the given claims (only the payload is read). */
function jwt(payload: unknown): string {
  return `${base64url(JSON.stringify({ alg: "none", typ: "JWT" }))}.${base64url(
    JSON.stringify(payload),
  )}.signature`;
}

beforeEach(() => {
  vi.stubGlobal("window", { atob: (value: string) => atob(value) });
});

afterEach(() => {
  vi.unstubAllGlobals();
});

describe("hasSuperAdminRole", () => {
  it("détecte le rôle SUPER_ADMIN", () => {
    expect(hasSuperAdminRole(jwt({ roles: ["SUPER_ADMIN"] }))).toBe(true);
  });

  it("détecte le rôle ROLE_SUPER_ADMIN", () => {
    expect(hasSuperAdminRole(jwt({ roles: ["ROLE_SUPER_ADMIN"] }))).toBe(true);
  });

  it("refuse un jeton sans rôle super admin", () => {
    expect(hasSuperAdminRole(jwt({ roles: ["CHERCHEUR", "COMITE_RECHERCHE"] }))).toBe(false);
  });

  it("refuse un jeton illisible sans lever d'exception", () => {
    expect(hasSuperAdminRole("jeton-invalide")).toBe(false);
  });

  it("accepte exactement SUPER_ADMIN et ROLE_SUPER_ADMIN", () => {
    expect([...ROLES_SUPER_ADMIN]).toEqual(["SUPER_ADMIN", "ROLE_SUPER_ADMIN"]);
  });
});
