package ma.smarthealth.g5.discharge.security;

import java.util.List;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/** Extracts authorization context only from the resource server's authenticated JWT. */
public record G1Identity(String uid, List<String> roles, String activeHospital, List<String> hospitals, String inpe) {
    public static G1Identity require(String role) {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (!(auth instanceof JwtAuthenticationToken token) || !token.isAuthenticated())
            throw new InsufficientAuthenticationException("Authentication required.");
        Jwt jwt = token.getToken();
        String uid = text(jwt, "uid", 100), hospital = text(jwt, "etablissement_actif", 64);
        String inpe = text(jwt, "inpe", 64);
        List<String> roles = strings(jwt.getClaim("roles"), 100);
        List<String> hospitals = strings(jwt.getClaim("etablissements"), 64);
        var attributes=org.springframework.web.context.request.RequestContextHolder.getRequestAttributes();
        if(attributes instanceof org.springframework.web.context.request.ServletRequestAttributes servlet) {
            String selected=servlet.getRequest().getHeader("X-Active-Hospital-Id");
            if(selected!=null) {
                if(!valid(selected,64)||!hospitals.contains(selected))throw new AccessDeniedException("Hospital not authorized by G1.");
                hospital=selected;
            }
        }
        if (uid == null || hospital == null || !roles.contains(role) || !hospitals.contains(hospital)
                || ("MEDECIN".equals(role) && inpe == null))
            throw new AccessDeniedException("Access denied.");
        return new G1Identity(uid, roles, hospital, hospitals, inpe);
    }
    private static String text(Jwt jwt, String key, int max) {
        Object value = jwt.getClaim(key);
        return value instanceof String s && valid(s, max) ? s : null;
    }
    private static boolean valid(String value, int max) {
        return !value.isBlank() && value.length() <= max && value.equals(value.trim());
    }
    private static List<String> strings(Object claim, int max) {
        if (!(claim instanceof List<?> values) || values.stream().anyMatch(v -> !(v instanceof String s) || !valid(s, max)))
            return List.of();
        return values.stream().map(String.class::cast).distinct().toList();
    }
}
