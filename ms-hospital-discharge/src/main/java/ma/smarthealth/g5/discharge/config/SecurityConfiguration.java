package ma.smarthealth.g5.discharge.config;

import ma.smarthealth.g5.discharge.security.LocalIdentityFilter;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import java.util.List;

@Configuration(proxyBeanMethods = false)
public class SecurityConfiguration {
    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, ObjectProvider<LocalIdentityFilter> localFilter) throws Exception {
        http.csrf(AbstractHttpConfigurer::disable).cors(Customizer.withDefaults())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/", "/index.html", "/styles.css", "/app.js", "/actuator/health", "/actuator/health/**", "/actuator/info", "/actuator/prometheus", "/docs", "/swagger-ui/**", "/v3/api-docs/**").permitAll()
                        .requestMatchers("/api/v1/discharge/stats").hasAuthority("SCOPE_stats.read")
                        .requestMatchers("/api/v1/discharge/**").hasRole("MEDECIN")
                        .requestMatchers("/api/reception/**").hasRole("RECEPTIONNISTE")
                        .anyRequest().denyAll())
                .oauth2ResourceServer(oauth -> oauth.jwt(jwt -> {
                    var converter = new org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter();
                    converter.setJwtGrantedAuthoritiesConverter(token -> {
                        var authorities = new java.util.ArrayList<org.springframework.security.core.GrantedAuthority>();
                        authorities.addAll(new org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter().convert(token));
                        Object roles = token.getClaim("roles");
                        if (roles instanceof java.util.List<?> list) {
                            authorities.addAll(list.stream().filter(r -> "MEDECIN".equals(r) || "RECEPTIONNISTE".equals(r))
                                    .map(r -> (org.springframework.security.core.GrantedAuthority) new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_" + r)).toList());
                        }
                        return authorities;
                    });
                    jwt.jwtAuthenticationConverter(converter);
                }));
        LocalIdentityFilter local = localFilter.getIfAvailable();
        if (local != null) http.addFilterBefore(local, BearerTokenAuthenticationFilter.class);
        return http.build();
    }

    @Bean @Profile("local & !mysql & !prod & !production")
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name = "discharge.auth.mode", havingValue = "mock")
    LocalIdentityFilter localIdentityFilter() { return new LocalIdentityFilter(); }

    @Bean @Profile("local & !mysql & !prod & !production")
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name = "discharge.auth.mode", havingValue = "mock")
    FilterRegistrationBean<LocalIdentityFilter> disableServletRegistration(LocalIdentityFilter filter) {
        FilterRegistrationBean<LocalIdentityFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }

    @Bean(name = "corsConfigurationSource") @Profile("local & !mysql & !prod & !production")
    CorsConfigurationSource localCors() {
        CorsConfiguration cors = new CorsConfiguration();
        cors.setAllowedOrigins(List.of("http://localhost:8013", "http://127.0.0.1:8013", "http://localhost:4173", "http://127.0.0.1:4173"));
        cors.setAllowedMethods(List.of("GET", "POST", "PUT", "OPTIONS"));
        cors.setAllowedHeaders(List.of("Content-Type", "X-Local-Role", "X-Active-Hospital"));
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", cors);
        return source;
    }
}
