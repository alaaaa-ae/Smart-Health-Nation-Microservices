import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

/** Minimal in-memory stand-in for sessionStorage (the test runner has no DOM). */
class MemoryStorage {
  private readonly store = new Map<string, string>();

  getItem(key: string): string | null {
    return this.store.has(key) ? this.store.get(key)! : null;
  }

  setItem(key: string, value: string): void {
    this.store.set(key, String(value));
  }

  removeItem(key: string): void {
    this.store.delete(key);
  }

  clear(): void {
    this.store.clear();
  }
}

function tokenResponse(body: Record<string, unknown>): Response {
  return new Response(JSON.stringify(body), {
    status: 200,
    headers: { "Content-Type": "application/json" },
  });
}

let session: MemoryStorage;

beforeEach(() => {
  session = new MemoryStorage();
  vi.resetModules();
  vi.stubGlobal("sessionStorage", session);
  vi.stubGlobal("localStorage", new MemoryStorage());
  vi.stubGlobal("location", {
    protocol: "http:",
    hostname: "localhost",
    origin: "http://localhost:5175",
    pathname: "/",
    search: "",
    assign: vi.fn(),
  });
  vi.stubEnv("VITE_GATEWAY_URL", "http://localhost:8080");
  vi.stubEnv("VITE_OIDC_CLIENT_ID", "supervision-dashboard");
});

afterEach(() => {
  vi.unstubAllGlobals();
  vi.unstubAllEnvs();
  vi.restoreAllMocks();
});

describe("completeLogin — validation du state", () => {
  it("refuse un state invalide et n'échange pas le code", async () => {
    const { completeLogin, LoginError } = await import("./oidc");
    session.setItem(
      "oidc_pending_login",
      JSON.stringify({ state: "attendu", verifier: "verifier" }),
    );

    await expect(completeLogin("?code=abc&state=invalide")).rejects.toBeInstanceOf(LoginError);
    expect(session.getItem("token")).toBeNull();
  });

  it("refuse une réponse de connexion sans code", async () => {
    const { completeLogin, LoginError } = await import("./oidc");
    session.setItem(
      "oidc_pending_login",
      JSON.stringify({ state: "attendu", verifier: "verifier" }),
    );

    await expect(completeLogin("?state=attendu")).rejects.toBeInstanceOf(LoginError);
  });
});

describe("refresh — rotation et requête unique", () => {
  it("ne lance qu'une seule requête pour deux appels simultanés", async () => {
    const fetchMock = vi.fn(async () =>
      tokenResponse({ access_token: "acces-2", refresh_token: "refresh-2", expires_in: 900 }),
    );
    vi.stubGlobal("fetch", fetchMock);
    session.setItem("refresh_token", "refresh-1"); // no usable access token: forces a refresh

    const { getValidAccessToken } = await import("./oidc");
    const [first, second] = await Promise.all([getValidAccessToken(), getValidAccessToken()]);

    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect(first).toBe("acces-2");
    expect(second).toBe("acces-2");
  });

  it("conserve le nouveau refresh token renvoyé (rotation)", async () => {
    const fetchMock = vi.fn(async () =>
      tokenResponse({ access_token: "acces-2", refresh_token: "refresh-2", expires_in: 900 }),
    );
    vi.stubGlobal("fetch", fetchMock);
    session.setItem("refresh_token", "refresh-1");
    session.setItem("token", "acces-1");

    const { refreshTokens } = await import("./oidc");
    await refreshTokens();

    expect(session.getItem("token")).toBe("acces-2");
    expect(session.getItem("refresh_token")).toBe("refresh-2");
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });
});
