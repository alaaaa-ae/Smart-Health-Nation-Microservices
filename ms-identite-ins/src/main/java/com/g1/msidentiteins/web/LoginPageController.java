package com.g1.msidentiteins.web;

import com.g1.msidentiteins.otp.OtpService;
import com.g1.msidentiteins.security.OtpAuthenticationFilter;
import com.g1.msidentiteins.service.compte.CompteSupport;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.util.HtmlUtils;

/**
 * Login pages of the authorization-code flow (reached through the gateway at {@code /login/**}):
 * <ol>
 *     <li>{@code GET /login}: the user types their CIN ({@code POST /login/otp/send}); administrators
 *     use the e-mail + password form instead ({@code POST /login}, Spring form login);</li>
 *     <li>{@code GET /login/otp}: the user types the code received by e-mail ({@code POST /login/otp},
 *     handled by {@link OtpAuthenticationFilter}).</li>
 * </ol>
 * The answer to step one never reveals whether the CIN exists. Plain server-side HTML (no template
 * engine); every dynamic value is HTML-escaped.
 */
@Controller
public class LoginPageController {

    private static final Logger log = LoggerFactory.getLogger(LoginPageController.class);
    private static final String HTML_UTF8 = MediaType.TEXT_HTML_VALUE + ";charset=UTF-8";

    private final OtpService otp;

    public LoginPageController(OtpService otp) {
        this.otp = otp;
    }

    @GetMapping(value = "/login", produces = HTML_UTF8)
    @ResponseBody
    public String loginPage(HttpServletRequest request,
                            @RequestParam(required = false) String error,
                            @RequestParam(required = false) String logout,
                            @RequestParam(name = "cin_invalide", required = false) String cinInvalide) {
        String message = "";
        if (cinInvalide != null) {
            message = alert("error", "CIN invalide (ex. AB123456).");
        } else if (error != null) {
            message = alert("error", "E-mail ou mot de passe incorrect.");
        } else if (logout != null) {
            message = alert("info", "Vous êtes déconnecté.");
        }
        String csrf = csrfField(request);
        return page(request, "Connexion", message + """
                <h1>Connexion</h1>
                <p class="lead">Choisissez Mon Identité Numérique, ou recevez un code à l'adresse du compte.</p>
                <a class="choice" href="login/dgsn">Se connecter avec Mon Identité Numérique (simulation)</a>
                <form method="post" action="login/otp/send">
                  <label for="cin">Numéro de CIN</label>
                  <input id="cin" name="cin" type="text" required autofocus autocomplete="username"
                         placeholder="AB123456" maxlength="16" />
                  %s
                  <button class="primary" type="submit">Recevoir un code par e-mail</button>
                </form>
                <details>
                  <summary>Administrateur</summary>
                  <form method="post" action="login">
                    <label for="username">E-mail</label>
                    <input id="username" name="username" type="email" required autocomplete="email" />
                    <label for="password">Mot de passe</label>
                    <input id="password" name="password" type="password" required autocomplete="current-password" />
                    %s
                    <button class="primary" type="submit">Se connecter</button>
                  </form>
                </details>
                """.formatted(csrf, csrf));
    }

    /** Step one: sends a code if the CIN belongs to an eligible account, then always shows step two. */
    @PostMapping("/login/otp/send")
    public String sendCode(@RequestParam(required = false) String cin, HttpSession session) {
        if (!OtpService.isValidCin(cin)) {
            return "redirect:/login?cin_invalide";
        }
        String normalised = CompteSupport.normaliseCin(cin);
        try {
            otp.requestCode(normalised);
        } catch (RuntimeException e) {
            // delivery failure: logged, but the page stays the same (no information about the CIN)
            log.error("One-time password could not be sent: {}", e.getMessage());
        }
        session.setAttribute(OtpAuthenticationFilter.SESSION_CIN, normalised);
        return "redirect:/login/otp";
    }

    @GetMapping(value = "/login/otp", produces = HTML_UTF8)
    @ResponseBody
    public String codePage(HttpServletRequest request, @RequestParam(required = false) String error) {
        HttpSession session = request.getSession(false);
        Object cin = session == null ? null : session.getAttribute(OtpAuthenticationFilter.SESSION_CIN);
        if (!(cin instanceof String value)) {
            return page(request, "Connexion", alert("error", "Session expirée : saisissez à nouveau votre CIN.")
                    + "<p><a class=\"text\" href=\"../login\">Retour</a></p>");
        }
        String message = error != null
                ? alert("error", "Code invalide ou expiré. Après plusieurs erreurs, demandez un nouveau code.")
                : alert("info", "Si un compte correspond au CIN " + HtmlUtils.htmlEscape(value)
                        + ", un code a été envoyé à son adresse e-mail.");
        String csrf = csrfField(request);
        return page(request, "Code de connexion", message + """
                <h1>Code de connexion</h1>
                <form method="post" action="otp">
                  <label for="code">Code reçu par e-mail</label>
                  <input id="code" name="code" type="text" inputmode="numeric" pattern="[0-9]*" required autofocus
                         autocomplete="one-time-code" maxlength="10" />
                  %s
                  <button class="primary" type="submit">Se connecter</button>
                </form>
                <form method="post" action="otp/send">
                  <input name="cin" type="hidden" value="%s" />
                  %s
                  <button class="text" type="submit">Renvoyer un code</button>
                </form>
                <p><a class="text" href="../login">Changer de CIN</a></p>
                """.formatted(csrf, HtmlUtils.htmlEscape(value), csrf));
    }

    private static String csrfField(HttpServletRequest request) {
        CsrfToken token = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
        if (token == null) {
            return "";
        }
        return "<input name=\"" + HtmlUtils.htmlEscape(token.getParameterName()) + "\" type=\"hidden\" value=\""
                + HtmlUtils.htmlEscape(token.getToken()) + "\" />";
    }

    private static String alert(String kind, String text) {
        return "<p class=\"" + kind + "\">" + text + "</p>";
    }

    private static String page(HttpServletRequest request, String title, String body) {
        return LoginChrome.page(request, title, body);
    }
}
