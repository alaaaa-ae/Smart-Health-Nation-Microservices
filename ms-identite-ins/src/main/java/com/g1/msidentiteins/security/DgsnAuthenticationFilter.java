package com.g1.msidentiteins.security;

import com.g1.msidentiteins.dgsn.DgsnLoginCodes;
import com.g1.msidentiteins.dgsn.DgsnLoginService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.authentication.AbstractAuthenticationProcessingFilter;
import org.springframework.security.web.authentication.SavedRequestAwareAuthenticationSuccessHandler;
import org.springframework.security.web.authentication.session.ChangeSessionIdAuthenticationStrategy;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * {@code POST /login/dgsn/consent}: last step of the simulated DGSN login. The challenge id must be
 * the one stored in the session when the signature was accepted. On success the browser returns to
 * the saved {@code /oauth2/authorize} request, as after the one-time-password login.
 */
public class DgsnAuthenticationFilter extends AbstractAuthenticationProcessingFilter {

    public DgsnAuthenticationFilter(AuthenticationManager authenticationManager) {
        super(PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, "/login/dgsn/consent"),
                authenticationManager);
        setSecurityContextRepository(new HttpSessionSecurityContextRepository());
        setSessionAuthenticationStrategy(new ChangeSessionIdAuthenticationStrategy());
        SavedRequestAwareAuthenticationSuccessHandler success = new SavedRequestAwareAuthenticationSuccessHandler();
        success.setDefaultTargetUrl("/login/dgsn/journal");
        setAuthenticationSuccessHandler(success);
        setAuthenticationFailureHandler(DgsnAuthenticationFilter::redirectWithCode);
    }

    @Override
    public Authentication attemptAuthentication(HttpServletRequest request, HttpServletResponse response) {
        String challengeId = request.getParameter("challenge_id");
        HttpSession session = request.getSession(false);
        Object pending = session == null ? null : session.getAttribute(DgsnLoginService.SESSION_CHALLENGE);
        if (session == null || challengeId == null || challengeId.isBlank() || !challengeId.equals(pending)) {
            throw new DgsnAuthenticationException(DgsnLoginCodes.DEFI_DEJA_UTILISE);
        }
        Authentication result = getAuthenticationManager().authenticate(new DgsnAuthenticationToken(challengeId));
        LoginAssuranceBinder.holdForToken(request, result);
        session.removeAttribute(DgsnLoginService.SESSION_CHALLENGE);
        return result;
    }

    private static void redirectWithCode(HttpServletRequest request, HttpServletResponse response,
                                         AuthenticationException exception) throws java.io.IOException {
        String code = exception instanceof DgsnAuthenticationException dgsn ? dgsn.code() : DgsnLoginCodes.ECHEC;
        response.sendRedirect(request.getContextPath() + "/login/dgsn?error="
                + URLEncoder.encode(code, StandardCharsets.UTF_8));
    }
}
