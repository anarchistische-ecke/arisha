package ru.vzljot.platform.identity;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import java.io.IOException;
import java.net.URI;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;
import ru.vzljot.platform.common.ApiProblem;
import ru.vzljot.platform.sheetbridge.SheetIntakeRunnerController;
import ru.vzljot.platform.sheetbridge.SheetProjectionController;
import tools.jackson.databind.ObjectMapper;

@Configuration
@EnableMethodSecurity
class SecurityConfig {
    @Bean
    @Order(1)
    SecurityFilterChain sheetRunnerChain(HttpSecurity http, ObjectMapper mapper,
            @Value("${app.sheet-shadow.enabled:false}") boolean shadowEnabled,
            @Value("${app.sheet-shadow.reconciliation-token-sha256:}") String comparisonDigest,
            @Value("${app.sheet-shadow.intake-token-sha256:}") String intakeDigest) throws Exception {
        if (shadowEnabled && !intakeDigest.isEmpty() && intakeDigest.equals(comparisonDigest)) {
            throw new IllegalArgumentException("Sheet runner credentials must be distinct");
        }
        var comparisonToken = new SheetRunnerToken(shadowEnabled ? comparisonDigest : "");
        var intakeToken = new SheetRunnerToken(shadowEnabled ? intakeDigest : "");
        var matchers = PathPatternRequestMatcher.withDefaults();
        var comparison = matchers.matcher(HttpMethod.POST, SheetProjectionController.MACHINE_PATH);
        var intakeRead = matchers.matcher(HttpMethod.GET, SheetIntakeRunnerController.PATH);
        var intakeWrite = matchers.matcher(HttpMethod.POST, SheetIntakeRunnerController.PATH);
        return http.securityMatcher(new OrRequestMatcher(comparison, intakeRead, intakeWrite))
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(cache -> cache.disable())
                .formLogin(form -> form.disable())
                .httpBasic(basic -> basic.disable())
                .addFilterBefore(new SheetRunnerAuthenticationFilter(comparison, comparisonToken, intakeToken),
                    AnonymousAuthenticationFilter.class)
                .authorizeHttpRequests(rules -> rules.requestMatchers(comparison).hasAuthority("sheets.reconcile")
                    .anyRequest().hasAuthority("sheets.intake"))
                .exceptionHandling(errors -> errors.authenticationEntryPoint((request, response, exception) -> {
                    response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
                    if (comparison.matches(request)) {
                        writeProblem(response, mapper, HttpStatus.UNAUTHORIZED,
                            "SHEET_RECONCILIATION_AUTHENTICATION_REQUIRED", "Требуется ключ сверки Google Таблиц.");
                    } else {
                        writeProblem(response, mapper, HttpStatus.UNAUTHORIZED,
                            "SHEET_INTAKE_AUTHENTICATION_REQUIRED", "Требуется ключ загрузки событий Google Таблиц.");
                    }
                }))
                .build();
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, SessionAuthenticationFilter sessionFilter,
                                            ObjectMapper objectMapper) throws Exception {
        var csrfRepository = CookieCsrfTokenRepository.withHttpOnlyFalse();
        csrfRepository.setCookieCustomizer(cookie -> cookie.sameSite("Lax").path("/"));
        var csrfHandler = new CsrfTokenRequestAttributeHandler();
        csrfHandler.setCsrfRequestAttributeName(null);

        return http
                .csrf(csrf -> csrf.csrfTokenRepository(csrfRepository).csrfTokenRequestHandler(csrfHandler))
                .cors(Customizer.withDefaults())
                .sessionManagement(session -> session.disable())
                .requestCache(cache -> cache.disable())
                .formLogin(form -> form.disable())
                .httpBasic(basic -> basic.disable())
                .addFilterBefore(sessionFilter, AnonymousAuthenticationFilter.class)
                .authorizeHttpRequests(rules -> rules
                        // Only completion/error redispatch of an already-admitted stream.
                        // Initial access and every emitted frame retain session/role guards.
                        .requestMatchers(request -> request.getDispatcherType() == jakarta.servlet.DispatcherType.ASYNC
                                && "/api/v1/events".equals(request.getServletPath())).permitAll()
                        .requestMatchers("/api/**").access((authentication, context) -> {
                            var request = context.getRequest();
                            var auth = authentication.get();
                            if (auth.getPrincipal() instanceof AuthenticatedUser user && user.forcePasswordChange()) {
                                return new AuthorizationDecision(passwordChangeEndpoint(request));
                            }
                            boolean publicSession = ("GET".equals(request.getMethod()) && "/api/v1/session".equals(request.getServletPath()))
                                    || ("POST".equals(request.getMethod()) && "/api/v1/session/login".equals(request.getServletPath()));
                            return new AuthorizationDecision(publicSession || (auth.isAuthenticated() && !(auth instanceof AnonymousAuthenticationToken)));
                        })
                        .requestMatchers(HttpMethod.GET, "/actuator/health/**").permitAll()
                        .requestMatchers("/actuator/**").access((authentication, context) -> {
                            var auth = authentication.get();
                            boolean passwordChange = auth.getPrincipal() instanceof AuthenticatedUser user
                                    && user.forcePasswordChange();
                            return new AuthorizationDecision(!passwordChange && auth.getAuthorities().stream()
                                    .anyMatch(authority -> authority.getAuthority().equals("integrations.manage")));
                        })
                        .requestMatchers("/", "/index.html", "/assets/**", "/favicon.svg").permitAll()
                        .requestMatchers(HttpMethod.GET, "/status", "/status/", "/status/index.html", "/status/status.css", "/status/status.js").permitAll()
                        .anyRequest().authenticated())
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, exception) ->
                                writeProblem(response, objectMapper, HttpStatus.UNAUTHORIZED,
                                        "AUTHENTICATION_REQUIRED", "Требуется вход в систему."))
                        .accessDeniedHandler((request, response, exception) ->
                                writeProblem(response, objectMapper, HttpStatus.FORBIDDEN,
                                        passwordChangeRequired(request) ? "PASSWORD_CHANGE_REQUIRED" : "ACCESS_DENIED",
                                        passwordChangeRequired(request) ? "Перед началом работы смените временный пароль." : "Недостаточно прав для выполнения действия.")))
                .headers(headers -> headers
                        .contentSecurityPolicy(csp -> csp.policyDirectives(
                                "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; "
                                        + "img-src 'self' data:; connect-src 'self'; frame-ancestors 'none'"))
                        .referrerPolicy(policy -> policy.policy(
                                org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy.SAME_ORIGIN)))
                .build();
    }

    private static boolean passwordChangeEndpoint(HttpServletRequest request) {
        var path = request.getServletPath();
        return ("GET".equals(request.getMethod()) && "/api/v1/session".equals(path))
                || ("POST".equals(request.getMethod()) && ("/api/v1/session/change-password".equals(path)
                || "/api/v1/session/logout".equals(path)));
    }

    private static boolean passwordChangeRequired(HttpServletRequest request) {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication != null && authentication.getPrincipal() instanceof AuthenticatedUser user
                && user.forcePasswordChange() && !passwordChangeEndpoint(request);
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8();
    }

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    private void writeProblem(HttpServletResponse response, ObjectMapper mapper, HttpStatus status,
                              String code, String detail) throws IOException {
        var correlationId = UUID.randomUUID();
        response.setStatus(status.value());
        response.setHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setHeader("X-Correlation-ID", correlationId.toString());
        mapper.writeValue(response.getOutputStream(), new ApiProblem(
                URI.create("urn:vzljot:problem:" + code.toLowerCase().replace('_', '-')),
                status.getReasonPhrase(), status.value(), detail, code, List.of(), correlationId, null));
    }

    private static final class SheetRunnerAuthenticationFilter extends OncePerRequestFilter {
        private final RequestMatcher comparison;
        private final SheetRunnerToken comparisonToken;
        private final SheetRunnerToken intakeToken;

        private SheetRunnerAuthenticationFilter(RequestMatcher comparison, SheetRunnerToken comparisonToken,
                SheetRunnerToken intakeToken) {
            this.comparison = comparison;
            this.comparisonToken = comparisonToken;
            this.intakeToken = intakeToken;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            boolean compare = comparison.matches(request);
            var token = compare ? comparisonToken : intakeToken;
            if (token.matches(request.getHeaders(HttpHeaders.AUTHORIZATION))) {
                // The stateless route grants domain lookups only inside this request.
                var authorities = List.of(new SimpleGrantedAuthority(compare ? "sheets.reconcile" : "sheets.intake"),
                    new SimpleGrantedAuthority("inventory.read"));
                var context = SecurityContextHolder.createEmptyContext();
                context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                    compare ? "sheet-reconciliation" : "sheet-intake", null, authorities));
                SecurityContextHolder.setContext(context);
            }
            chain.doFilter(request, response);
        }
    }
}
