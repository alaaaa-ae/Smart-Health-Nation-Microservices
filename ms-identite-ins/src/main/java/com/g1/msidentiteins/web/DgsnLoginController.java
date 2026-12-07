package com.g1.msidentiteins.web;

import com.g1.msidentiteins.dgsn.DgsnLoginCodes;
import com.g1.msidentiteins.dgsn.DgsnLoginService;
import com.g1.msidentiteins.dgsn.DgsnLoginService.Challenge;
import com.g1.msidentiteins.dgsn.DgsnLoginService.ConsentView;
import com.g1.msidentiteins.entity.DgsnAuthAudit;
import com.g1.msidentiteins.security.LoginAssurance;
import com.g1.msidentiteins.service.compte.CompteSupport;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.MediaType;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.util.HtmlUtils;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Map;

/**
 * Pages and posts of the simulated DGSN login, all under {@code /login/dgsn/**} so the gateway's
 * existing public {@code /login/**} route forwards them. The PIN is typed in the page and used only
 * by the browser to decrypt the card; these endpoints receive a signature, never the PIN.
 */
@Controller
public class DgsnLoginController {

    private static final String HTML_UTF8 = MediaType.TEXT_HTML_VALUE + ";charset=UTF-8";

    private static final Map<String, String> MESSAGES = Map.of(
            DgsnLoginCodes.SIGNATURE_INVALIDE, "Authentification refusée.",
            DgsnLoginCodes.CARTE_REVOQUEE, "Cette carte est déclarée volée ou révoquée. La connexion est refusée.",
            DgsnLoginCodes.AUCUN_COMPTE, "Aucun compte n'est associé à cette identité.",
            DgsnLoginCodes.COMPTE_DESACTIVE, "Ce compte est désactivé.",
            DgsnLoginCodes.DEFI_EXPIRE, "Le délai est dépassé. Veuillez recommencer.",
            DgsnLoginCodes.DEFI_DEJA_UTILISE, "Cette tentative a déjà été utilisée. Veuillez recommencer.",
            DgsnLoginCodes.DEFI_INCONNU, "Veuillez recommencer.",
            DgsnLoginCodes.CONSENTEMENT_REFUSE, "Vous avez refusé de partager votre identité.",
            DgsnLoginCodes.ECHEC, "Connexion impossible."
    );

    private final DgsnLoginService dgsn;

    public DgsnLoginController(DgsnLoginService dgsn) {
        this.dgsn = dgsn;
    }

    @GetMapping(value = "/login/dgsn", produces = HTML_UTF8)
    @ResponseBody
    public String page(HttpServletRequest request, @RequestParam(required = false) String error) {
        String message = error == null ? "" : alert("error", MESSAGES.getOrDefault(error, MESSAGES.get(DgsnLoginCodes.ECHEC)));
        String csrf = csrfField(request);
        return shell(request, "Mon Identité Numérique", message + """
                <p class="mark">Simulation</p>
                <h1>Authentification par CNIE</h1>
                <p class="lead">Chargez votre carte virtuelle, puis saisissez son code PIN.</p>
                <form id="cnie-form">
                  <label for="card">Carte virtuelle</label>
                  <input id="card" type="file" accept=".json,.demo,application/json" required />
                  <label for="pin">Code PIN</label>
                  <input id="pin" type="password" autocomplete="off" required placeholder="Code PIN de la carte" />
                  <p id="status"></p>
                  <button class="primary" type="submit" id="go">Vérifier ma carte</button>
                </form>
                <p><a class="text" href="dgsn/journal">Journal de mes tentatives</a></p>
                <p><a class="text" href="../login">Recevoir un code par e-mail</a></p>
                <form id="proof" method="post" action="dgsn/proof">
                  <input type="hidden" name="challenge_id" id="challenge_id" />
                  <input type="hidden" name="signature" id="signature" />
                  %s
                </form>
                <script>
                %s
                </script>
                """.formatted(csrf, SCRIPT));
    }

    @PostMapping(value = "/login/dgsn/challenge", produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseBody
    public ChallengeResponse challenge(@RequestParam(required = false) String cnie, HttpServletRequest request) {
        Challenge started = dgsn.start(cnie);
        request.getSession(true).setAttribute(DgsnLoginService.SESSION_CNIE, CompteSupport.normaliseCin(cnie));
        return new ChallengeResponse(started.challengeId(), started.nonce(), started.payload());
    }

    @GetMapping(value = "/login/dgsn/journal", produces = HTML_UTF8)
    @ResponseBody
    public String journal(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        Object remembered = session == null ? null : session.getAttribute(DgsnLoginService.SESSION_CNIE);
        String cnie = remembered instanceof String value ? value : null;
        return shell(request, "Journal", journalPage(cnie, dgsn.history(cnie)));
    }

    @PostMapping("/login/dgsn/proof")
    public String proof(@RequestParam(name = "challenge_id", required = false) String challengeId,
                        @RequestParam(required = false) String signature,
                        HttpSession session) {
        String code = dgsn.submitSignature(challengeId, signature);
        if (code != null) {
            return "redirect:/login/dgsn?error=" + code;
        }
        session.setAttribute(DgsnLoginService.SESSION_CHALLENGE, challengeId);
        return "redirect:/login/dgsn/consent";
    }

    @GetMapping(value = "/login/dgsn/consent", produces = HTML_UTF8)
    @ResponseBody
    public String consent(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        Object pending = session == null ? null : session.getAttribute(DgsnLoginService.SESSION_CHALLENGE);
        String challengeId = pending instanceof String value ? value : null;
        return dgsn.consentView(challengeId)
                .map(view -> consentPage(request, view))
                .orElse("redirect:/login/dgsn?error=" + DgsnLoginCodes.DEFI_EXPIRE);
    }

    @PostMapping("/login/dgsn/refuse")
    public String refuse(HttpSession session) {
        Object pending = session.getAttribute(DgsnLoginService.SESSION_CHALLENGE);
        if (pending instanceof String challengeId) {
            dgsn.refuse(challengeId);
        }
        session.removeAttribute(DgsnLoginService.SESSION_CHALLENGE);
        return "redirect:/login/dgsn?error=" + DgsnLoginCodes.CONSENTEMENT_REFUSE;
    }

    private static String journalPage(String cnie, java.util.List<DgsnAuthAudit> rows) {
        if (cnie == null) {
            return """
                    <p class="mark">Simulation</p>
                    <h1>Journal des tentatives</h1>
                    <p class="lead">Présentez votre carte, ou recevez un code par e-mail, pour consulter vos tentatives.</p>
                    <p><a class="text" href="../dgsn">Retour</a></p>
                    """;
        }
        StringBuilder table = new StringBuilder();
        if (rows.isEmpty()) {
            table.append("<p class=\"lead\">Aucune tentative pour le moment.</p>");
        } else {
            table.append("""
                    <table class="journal">
                      <thead><tr><th>Date et heure</th><th>Méthode</th><th>Résultat</th><th>Niveau</th></tr></thead>
                      <tbody>
                    """);
            for (DgsnAuthAudit row : rows) {
                table.append("<tr><td>")
                        .append(esc(WHEN.format(row.getCreatedAt())))
                        .append("</td><td>")
                        .append(methodLabel(row.getResult()))
                        .append("</td><td>")
                        .append(resultLabel(row.getResult()))
                        .append("</td><td>")
                        .append(levelLabel(row.getAcr()))
                        .append("</td></tr>");
            }
            table.append("</tbody></table>");
        }
        return """
                <p class="mark">Simulation</p>
                <h1>Journal des tentatives</h1>
                <p class="lead">Tentatives de la carte %s. Ce journal ne montre pas les autres personnes.</p>
                %s
                <p><a class="text" href="../dgsn">Retour</a></p>
                """.formatted(esc(cnie), table);
    }

    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")
            .withZone(ZoneId.of("Africa/Casablanca"));

    private static String methodLabel(String code) {
        return code != null && code.startsWith("OTP_") ? "Code e-mail" : "CNIE + PIN";
    }

    private static String resultLabel(String code) {
        return DgsnLoginCodes.SUCCESS.equals(code) || DgsnLoginCodes.OTP_SUCCESS.equals(code) ? "Succès" : "Refusé";
    }

    private static String levelLabel(String acr) {
        if (LoginAssurance.CARD_ACR.equals(acr)) {
            return "Carte simulée";
        }
        if (LoginAssurance.OTP_ACR.equals(acr)) {
            return "Code e-mail";
        }
        return "—";
    }

    private static String consentPage(HttpServletRequest request, ConsentView view) {
        String csrf = csrfField(request);
        String id = HtmlUtils.htmlEscape(view.challengeId());
        String birth = view.dateNaissance() == null ? "" : view.dateNaissance().toString();
        return shell(request, "Consentement", """
                <h1>Partager mon identité</h1>
                <p class="lead">Smart Health Nation demande l'autorisation de recevoir ces informations.</p>
                <ul class="identity">
                  <li><strong>CNIE</strong> · %s</li>
                  <li><strong>Nom</strong> · %s</li>
                  <li><strong>Prénom</strong> · %s</li>
                  <li><strong>Date de naissance</strong> · %s</li>
                  <li><strong>Lieu de naissance</strong> · %s</li>
                </ul>
                <form method="post" action="consent">
                  <input type="hidden" name="challenge_id" value="%s" />
                  %s
                  <button class="primary" type="submit">Autoriser et se connecter</button>
                </form>
                <form method="post" action="refuse">
                  %s
                  <button class="text" type="submit">Refuser</button>
                </form>
                """.formatted(
                esc(view.cnie()),
                esc(view.nom()),
                esc(view.prenom()),
                esc(birth),
                esc(view.lieuNaissance()),
                id, csrf, csrf));
    }

    /** HTML-escaped, and {@code %} doubled so {@link String#formatted} does not treat user data as a placeholder. */
    private static String esc(String value) {
        return HtmlUtils.htmlEscape(value == null ? "" : value).replace("%", "%%");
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
        return "<p class=\"" + kind + "\">" + HtmlUtils.htmlEscape(text) + "</p>";
    }

    private static String shell(HttpServletRequest request, String title, String body) {
        return LoginChrome.page(request, title, body);
    }

    public record ChallengeResponse(
            @com.fasterxml.jackson.annotation.JsonProperty("challenge_id") String challengeId,
            String nonce,
            String payload) {
    }

    private static final String SCRIPT = """
            const status = document.getElementById("status");
            function say(text, error) {
              status.textContent = text;
              status.className = error ? "error" : "info";
            }
            function b64ToBytes(value) {
              const bin = atob(value);
              const out = new Uint8Array(bin.length);
              for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
              return out;
            }
            function bytesToB64(bytes) {
              let bin = "";
              for (const b of bytes) bin += String.fromCharCode(b);
              return btoa(bin);
            }
            async function unlock(card, pin) {
              const baseKey = await crypto.subtle.importKey("raw", new TextEncoder().encode(pin), "PBKDF2", false, ["deriveBits"]);
              const bits = await crypto.subtle.deriveBits({
                name: "PBKDF2", salt: b64ToBytes(card.salt), iterations: card.iterations, hash: "SHA-256"
              }, baseKey, 256);
              const aes = await crypto.subtle.importKey("raw", bits, "AES-GCM", false, ["decrypt"]);
              const pkcs8 = await crypto.subtle.decrypt({ name: "AES-GCM", iv: b64ToBytes(card.iv) }, aes, b64ToBytes(card.ciphertext));
              return crypto.subtle.importKey("pkcs8", pkcs8, { name: "ECDSA", namedCurve: "P-256" }, false, ["sign"]);
            }
            const ERREURS = {
              CNIE_INVALIDE: "Numéro de CNIE invalide.",
              CNIE_INCONNUE: "Cette CNIE n'est pas reconnue.",
              CARTE_NON_ACTIVEE: "Cette carte n'est pas activée."
            };
            document.getElementById("cnie-form").addEventListener("submit", async (event) => {
              event.preventDefault();
              const file = document.getElementById("card").files[0];
              const pin = document.getElementById("pin").value;
              if (!file || !pin) { say("Chargez votre carte virtuelle, puis saisissez le code PIN.", true); return; }
              let card;
              try { card = JSON.parse(await file.text()); }
              catch (e) { say("Cette carte ne peut pas être lue.", true); return; }
              say("Signature en cours…", false);
              let key;
              try { key = await unlock(card, pin); }
              catch (e) { say("Le code saisi est incorrect. Veuillez réessayer.", true); document.getElementById("pin").value = ""; return; }
              const csrf = document.querySelector("#proof input[name='_csrf']").value;
              const response = await fetch("dgsn/challenge", {
                method: "POST",
                headers: { "Content-Type": "application/x-www-form-urlencoded", "Accept": "application/json" },
                body: new URLSearchParams({ cnie: card.cnie, _csrf: csrf })
              });
              if (!response.ok) {
                const body = await response.json().catch(() => ({}));
                say(ERREURS[body.code] || "Authentification impossible.", true);
                document.getElementById("pin").value = "";
                return;
              }
              const challenge = await response.json();
              const signature = await crypto.subtle.sign(
                { name: "ECDSA", hash: "SHA-256" }, key, new TextEncoder().encode(challenge.payload));
              document.getElementById("challenge_id").value = challenge.challenge_id;
              document.getElementById("signature").value = bytesToB64(new Uint8Array(signature));
              document.getElementById("pin").value = "";
              document.getElementById("proof").submit();
            });
            """;
}
