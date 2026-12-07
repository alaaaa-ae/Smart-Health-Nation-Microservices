package com.g1.msidentiteins.security;

import com.g1.msidentiteins.dgsn.DgsnLoginService;
import com.g1.msidentiteins.otp.OtpService;
import com.g1.msidentiteins.repository.UserRepository;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

/**
 * Filter chain 3 (fallback): the login of the browser-based authorization-code flow, public
 * health/info probes and error page. Also defines the shared {@link PasswordEncoder}.
 * <ul>
 *     <li>CIN + one-time password (every role except SUPER_ADMIN): pages served by
 *     {@code LoginPageController}, code checked by {@link OtpAuthenticationFilter} on
 *     {@code POST /login/otp};</li>
 *     <li>simulated DGSN card ({@code POST /login/dgsn/consent}): signature checked by
 *     {@link DgsnLoginService}, session opened by {@link DgsnAuthenticationFilter};</li>
 *     <li>e-mail + password (SUPER_ADMIN only): Spring form login on {@code POST /login}, accounts from
 *     {@link AccountUserDetailsService}.</li>
 * </ul>
 * Both keep CSRF protection and produce the same session authentication, hence the same tokens.
 */
@Configuration(proxyBeanMethods = false)
public class DefaultSecurityConfig {

    @Bean
    @Order(3)
    SecurityFilterChain defaultSecurityFilterChain(HttpSecurity http, OtpService otpService,
                                                   DgsnLoginService dgsnLoginService) throws Exception {
        OtpAuthenticationFilter otpFilter = new OtpAuthenticationFilter(
                new ProviderManager(new OtpAuthenticationProvider(otpService)), dgsnLoginService);
        DgsnAuthenticationFilter dgsnFilter = new DgsnAuthenticationFilter(
                new ProviderManager(new DgsnAuthenticationProvider(dgsnLoginService)));
        http
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers("/actuator/health", "/actuator/health/**", "/actuator/info", "/health", "/error",
                                "/login", "/login/**")
                        .permitAll()
                        .anyRequest().authenticated())
                .formLogin(form -> form.loginPage("/login").permitAll())
                .addFilterBefore(otpFilter, UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(dgsnFilter, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    /**
     * Delegating encoder: stored hashes carry an {@code {id}} prefix ({@code {bcrypt}} by default),
     * so Argon2id can be adopted later without migrating existing hashes. Used for client secrets,
     * SUPER_ADMIN passwords and one-time-password hashes.
     */
    @Bean
    PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    /** E-mail + password login, SUPER_ADMIN accounts only (see {@link AccountUserDetailsService}). */
    @Bean
    UserDetailsService userDetailsService(UserRepository users) {
        return new AccountUserDetailsService(users);
    }
}
