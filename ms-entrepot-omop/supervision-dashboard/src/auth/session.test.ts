import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

const mocks = vi.hoisted(() => {
  class LoginError extends Error {}
  return {
    CALLBACK_PATH: "/auth/callback",
    completeLogin: vi.fn(),
    getValidAccessToken: vi.fn(),
    startLogin: vi.fn(),
    LoginError,
    hasSuperAdminRole: vi.fn(),
    replaceState: vi.fn(),
    demo: { value: false },
  };
});

vi.mock("./oidc", () => ({
  CALLBACK_PATH: mocks.CALLBACK_PATH,
  completeLogin: mocks.completeLogin,
  getValidAccessToken: mocks.getValidAccessToken,
  startLogin: mocks.startLogin,
  LoginError: mocks.LoginError,
}));

vi.mock("./roles", () => ({ hasSuperAdminRole: mocks.hasSuperAdminRole }));

vi.mock("../api/client", () => ({
  get IS_DEMO_MODE() {
    return mocks.demo.value;
  },
}));

function setLocation(pathname: string, search = ""): void {
  vi.stubGlobal("location", { pathname, search });
}

beforeEach(() => {
  vi.resetModules();
  mocks.demo.value = false;
  mocks.completeLogin.mockReset().mockResolvedValue(undefined);
  mocks.getValidAccessToken.mockReset().mockResolvedValue(null);
  mocks.startLogin.mockReset().mockResolvedValue(undefined);
  mocks.hasSuperAdminRole.mockReset().mockReturnValue(false);
  mocks.replaceState.mockReset();
  setLocation("/");
  vi.stubGlobal("history", { replaceState: mocks.replaceState });
});

afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

describe("resolveSession — mode démonstration", () => {
  it("accorde l'accès sans lancer de connexion", async () => {
    mocks.demo.value = true;
    const { resolveSession } = await import("./session");

    expect(await resolveSession()).toEqual({ status: "ready" });
    expect(mocks.startLogin).not.toHaveBeenCalled();
    expect(mocks.completeLogin).not.toHaveBeenCalled();
  });
});

describe("resolveSession — redirection automatique", () => {
  it("redirige vers la connexion quand aucune session valide n'existe", async () => {
    mocks.getValidAccessToken.mockResolvedValue(null);
    setLocation("/");
    const { resolveSession } = await import("./session");

    expect(await resolveSession()).toEqual({ status: "redirecting" });
    expect(mocks.startLogin).toHaveBeenCalledTimes(1);
  });

  it("affiche une erreur (sans redirection) si startLogin échoue", async () => {
    mocks.getValidAccessToken.mockResolvedValue(null);
    mocks.startLogin.mockRejectedValue(new Error("réseau indisponible"));
    setLocation("/");
    const { resolveSession } = await import("./session");

    expect(await resolveSession()).toEqual({
      status: "error",
      message: "Le service de connexion est injoignable.",
    });
  });

  it("n'accorde pas l'accès à un jeton valide sans le rôle super admin", async () => {
    mocks.getValidAccessToken.mockResolvedValue("jeton");
    mocks.hasSuperAdminRole.mockReturnValue(false);
    setLocation("/");
    const { resolveSession } = await import("./session");

    expect(await resolveSession()).toEqual({ status: "unauthorized" });
    expect(mocks.startLogin).not.toHaveBeenCalled();
  });

  it("accorde l'accès à un jeton valide porteur du rôle super admin", async () => {
    mocks.getValidAccessToken.mockResolvedValue("jeton");
    mocks.hasSuperAdminRole.mockReturnValue(true);
    setLocation("/");
    const { resolveSession } = await import("./session");

    expect(await resolveSession()).toEqual({ status: "ready" });
    expect(mocks.startLogin).not.toHaveBeenCalled();
  });
});

describe("resolveSession — retour du fournisseur d'identité", () => {
  it("échange le code et accorde l'accès (rôle super admin)", async () => {
    mocks.completeLogin.mockResolvedValue(undefined);
    mocks.getValidAccessToken.mockResolvedValue("jeton");
    mocks.hasSuperAdminRole.mockReturnValue(true);
    setLocation(mocks.CALLBACK_PATH, "?code=abc&state=ok");
    const { resolveSession } = await import("./session");

    expect(await resolveSession()).toEqual({ status: "ready" });
    expect(mocks.completeLogin).toHaveBeenCalledWith("?code=abc&state=ok");
    expect(mocks.replaceState).toHaveBeenCalled();
  });

  it("refuse un jeton sans rôle super admin après le callback", async () => {
    mocks.getValidAccessToken.mockResolvedValue("jeton");
    mocks.hasSuperAdminRole.mockReturnValue(false);
    setLocation(mocks.CALLBACK_PATH, "?code=abc&state=ok");
    const { resolveSession } = await import("./session");

    expect(await resolveSession()).toEqual({ status: "unauthorized" });
  });

  it("garde-fou : une erreur dans l'URL affiche l'erreur SANS relancer la connexion", async () => {
    mocks.completeLogin.mockRejectedValue(new mocks.LoginError("La connexion a été refusée ou annulée."));
    setLocation(mocks.CALLBACK_PATH, "?error=access_denied");
    const { resolveSession } = await import("./session");

    expect(await resolveSession()).toEqual({
      status: "error",
      message: "La connexion a été refusée ou annulée.",
    });
    expect(mocks.startLogin).not.toHaveBeenCalled();
    expect(mocks.replaceState).toHaveBeenCalled();
  });

  it("garde-fou : un state invalide affiche l'erreur SANS relancer la connexion", async () => {
    mocks.completeLogin.mockRejectedValue(
      new mocks.LoginError("Réponse de connexion invalide ou périmée. Veuillez vous reconnecter."),
    );
    setLocation(mocks.CALLBACK_PATH, "?code=abc&state=invalide");
    const { resolveSession } = await import("./session");

    expect(await resolveSession()).toEqual({
      status: "error",
      message: "Réponse de connexion invalide ou périmée. Veuillez vous reconnecter.",
    });
    expect(mocks.startLogin).not.toHaveBeenCalled();
  });
});
