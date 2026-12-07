package com.g1.msidentiteins.security;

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
import org.springframework.security.web.authentication.SimpleUrlAuthenticationFailureHandler;
import org.springframework.security.web.authentication.session.ChangeSessionIdAuthenticationStrategy;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;

/**
 * {@code POST /login/otp} with {@code code}: second step of the CIN login. The CIN comes from the
 * session (stored by the login page at step one, never from this request). Like form login: on
 * success the session id changes, the authentication is saved in the session and the browser goes
 * back to the saved {@code /oauth2/authorize} request; on failure to {@code /login/otp?error}.
 */
public class OtpAuthenticationFilter extends AbstractAuthenticationProcessingFilter {

    /** Session attribute holding the CIN being logged in (set by the login page controller). */
    public static final String SESSION_CIN = OtpAuthenticationFilter.class.getName() + ".CIN";

    private final DgsnLoginService journal;

    public OtpAuthenticationFilter(AuthenticationManager authenticationManager, DgsnLoginService journal) {
        super(PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, "/login/otp"), authenticationManager);
        this.journal = journal;
        setSecurityContextRepository(new HttpSessionSecurityContextRepository());
        setSessionAuthenticationStrategy(new ChangeSessionIdAuthenticationStrategy());
        SavedRequestAwareAuthenticationSuccessHandler success = new SavedRequestAwareAuthenticationSuccessHandler();
        success.setDefaultTargetUrl("/login/dgsn/journal");
        setAuthenticationSuccessHandler(success);
        setAuthenticationFailureHandler(new SimpleUrlAuthenticationFailureHandler("/login/otp?error"));
    }

    @Override
    public Authentication attemptAuthentication(HttpServletRequest request, HttpServletResponse response) {
        HttpSession session = request.getSession(false);
        Object cin = session == null ? null : session.getAttribute(SESSION_CIN);
        String value = cin instanceof String text ? text : null;
        OtpAuthenticationToken attempt = new OtpAuthenticationToken(value, request.getParameter("code"));
        attempt.setDetails(authenticationDetailsSource.buildDetails(request));
        try {
            Authentication result = getAuthenticationManager().authenticate(attempt);
            journal.auditOtp(value, true);
            if (session != null && value != null) {
                session.setAttribute(DgsnLoginService.SESSION_CNIE, value);
            }
            LoginAssuranceBinder.holdForToken(request, result);
            if (session != null) {
                session.removeAttribute(SESSION_CIN);
            }
            return result;
        } catch (AuthenticationException refused) {
            journal.auditOtp(value, false);
            if (session != null && value != null) {
                session.setAttribute(DgsnLoginService.SESSION_CNIE, value);
            }
            throw refused;
        }
    }
}
