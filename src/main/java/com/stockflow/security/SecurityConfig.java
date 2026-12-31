package com.stockflow.security;

import java.util.ArrayList;
import java.util.List;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.header.writers.ContentSecurityPolicyHeaderWriter;
import org.springframework.security.web.header.writers.DelegatingRequestMatcherHeaderWriter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.security.web.util.matcher.NegatedRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

/**
 * Fail-closed RBAC for the StockFlow REST API.
 *
 * <h2>Authorization</h2>
 * Every route is denied unless a rule below allows it. Anonymous callers receive 401 with a
 * {@code WWW-Authenticate: Basic} challenge; authenticated callers lacking the role receive 403.
 * <ul>
 *   <li>GET {@code /api/v1/audit-events}: ADMIN</li>
 *   <li>GET other {@code /api/v1/**} (reads): any authenticated account</li>
 *   <li>GET {@code /admin/**}: anonymous; static panel assets only, never data or controllers</li>
 *   <li>PUT warehouse stock: WAREHOUSE or ADMIN</li>
 *   <li>POST categories, warehouses, products (catalog creation): ADMIN</li>
 *   <li>POST orders and order cancel: SALES or ADMIN</li>
 *   <li>GET OpenAPI document and Swagger UI: ADMIN</li>
 *   <li>GET {@code /actuator/health}: anonymous, status only (container health checks)</li>
 *   <li>everything else: denied</li>
 * </ul>
 *
 * <h2>Accounts</h2>
 * Passwords come only from the environment ({@code STOCKFLOW_SECURITY_ADMIN_PASSWORD},
 * {@code STOCKFLOW_SECURITY_WAREHOUSE_PASSWORD}, {@code STOCKFLOW_SECURITY_SALES_PASSWORD}) and are
 * stored only as BCrypt hashes in memory. A blank or absent password disables that account. No
 * password is generated or logged.
 *
 * <h2>Clients</h2>
 * Sessions are stateless. Scripted or simple clients send {@code Authorization: Basic} on every request
 * and need no CSRF token. Browser clients (requests carrying {@code Origin}, {@code Sec-Fetch-Site}, or
 * a session cookie) must echo the {@code XSRF-TOKEN} cookie value in {@code X-XSRF-TOKEN} on unsafe
 * methods. The cookie is issued on any response once the browser has made a request.
 *
 * <h2>HTTPS</h2>
 * Basic credentials are only base64-encoded. Serve the API over HTTPS only. See the comment in
 * {@code pom.xml} for TLS termination and forwarded-header settings. HSTS is sent on HTTPS responses.
 */
@Configuration
@EnableWebSecurity
@EnableConfigurationProperties(SecurityProperties.class)
public class SecurityConfig {

    static final String ROLE_ADMIN = "ADMIN";
    static final String ROLE_WAREHOUSE = "WAREHOUSE";
    static final String ROLE_SALES = "SALES";

    private static final String API = "/api/v1";
    private static final String API_CSP = "default-src 'none'; frame-ancestors 'none'";
    private static final String SWAGGER_UI_CSP = "default-src 'none'; script-src 'self'; "
            + "style-src 'self' 'unsafe-inline'; img-src 'self' data:; font-src 'self' data:; "
            + "connect-src 'self'; frame-ancestors 'none'";
    // No inline script or style. form-action 'none' stops a native form post from bypassing the panel's JS.
    private static final String PANEL_CSP = "default-src 'none'; script-src 'self'; style-src 'self'; "
            + "img-src 'self'; connect-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'";

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    UserDetailsService userDetailsService(SecurityProperties properties, PasswordEncoder passwordEncoder) {
        // Defining this bean also stops Spring Boot from generating a random default password.
        List<UserDetails> users = new ArrayList<>();
        addAccount(users, passwordEncoder, "admin", ROLE_ADMIN, properties.adminPassword());
        addAccount(users, passwordEncoder, "warehouse", ROLE_WAREHOUSE, properties.warehousePassword());
        addAccount(users, passwordEncoder, "sales", ROLE_SALES, properties.salesPassword());
        return new InMemoryUserDetailsManager(users);
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        JsonAuthenticationEntryPoint unauthorized = new JsonAuthenticationEntryPoint();
        JsonAccessDeniedHandler forbidden = new JsonAccessDeniedHandler();

        CsrfTokenRequestAttributeHandler csrfRequestHandler = new CsrfTokenRequestAttributeHandler();
        // Plain (non-XOR) token resolution, matching the cookie value a browser client echoes back.
        csrfRequestHandler.setCsrfRequestAttributeName(null);

        RequestMatcher swaggerUi = request -> request.getRequestURI()
                .startsWith(request.getContextPath() + "/swagger-ui");
        RequestMatcher adminPanel = request -> request.getRequestURI()
                .startsWith(request.getContextPath() + "/admin/");

        http
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .httpBasic(basic -> basic.authenticationEntryPoint(unauthorized))
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint(unauthorized)
                        .accessDeniedHandler(forbidden))
                .csrf(csrf -> csrf
                        .csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse())
                        .csrfTokenRequestHandler(csrfRequestHandler)
                        .requireCsrfProtectionMatcher(new BrowserCsrfRequestMatcher()))
                .addFilterAfter(new CsrfCookieFilter(), CsrfFilter.class)
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/error").permitAll()
                        .requestMatchers(HttpMethod.GET, "/actuator/health").permitAll()
                        .requestMatchers(HttpMethod.GET, "/v3/api-docs", "/v3/api-docs/**", "/v3/api-docs.yaml",
                                "/swagger-ui.html", "/swagger-ui/**")
                                .hasRole(ROLE_ADMIN)
                        .requestMatchers(HttpMethod.GET, "/admin/**").permitAll()
                        // Must precede the general read rule: the first match wins.
                        .requestMatchers(HttpMethod.GET, API + "/audit-events").hasRole(ROLE_ADMIN)
                        .requestMatchers(HttpMethod.GET, API + "/**").authenticated()
                        .requestMatchers(HttpMethod.PUT, API + "/warehouses/*/stocks/*")
                                .hasAnyRole(ROLE_WAREHOUSE, ROLE_ADMIN)
                        .requestMatchers(HttpMethod.POST, API + "/categories", API + "/warehouses", API + "/products")
                                .hasRole(ROLE_ADMIN)
                        .requestMatchers(HttpMethod.POST, API + "/orders", API + "/orders/*/cancel")
                                .hasAnyRole(ROLE_SALES, ROLE_ADMIN)
                        .anyRequest().denyAll())
                .headers(headers -> headers
                        .httpStrictTransportSecurity(hsts -> hsts.includeSubDomains(true).maxAgeInSeconds(31_536_000))
                        // Swagger UI needs its own scripts and styles; everything else keeps the strict policy.
                        .addHeaderWriter(new DelegatingRequestMatcherHeaderWriter(
                                swaggerUi, new ContentSecurityPolicyHeaderWriter(SWAGGER_UI_CSP)))
                        .addHeaderWriter(new DelegatingRequestMatcherHeaderWriter(
                                adminPanel, new ContentSecurityPolicyHeaderWriter(PANEL_CSP)))
                        .addHeaderWriter(new DelegatingRequestMatcherHeaderWriter(
                                new NegatedRequestMatcher(new OrRequestMatcher(swaggerUi, adminPanel)),
                                new ContentSecurityPolicyHeaderWriter(API_CSP)))
                        .referrerPolicy(referrer -> referrer.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER))
                        .frameOptions(frame -> frame.deny()));

        return http.build();
    }

    private static void addAccount(List<UserDetails> users, PasswordEncoder passwordEncoder,
                                   String username, String role, String rawPassword) {
        if (rawPassword == null || rawPassword.isBlank()) {
            return; // Absent credentials leave the account disabled.
        }
        users.add(User.withUsername(username)
                .password(passwordEncoder.encode(rawPassword))
                .roles(role)
                .build());
    }
}
