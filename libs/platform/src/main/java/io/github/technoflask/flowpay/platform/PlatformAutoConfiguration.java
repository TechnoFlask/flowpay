package io.github.technoflask.flowpay.platform;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import io.github.technoflask.flowpay.platform.authz.StaffGate;
import io.github.technoflask.flowpay.platform.authz.StaffRole;
import io.github.technoflask.flowpay.platform.constraints.ConstraintRegistry;
import io.micrometer.tracing.Tracer;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.instrumentation.logback.appender.v1_0.OpenTelemetryAppender;
import java.time.Clock;
import java.util.Arrays;
import java.util.Collection;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.opentelemetry.autoconfigure.OpenTelemetrySdkAutoConfiguration;
import org.springframework.boot.security.autoconfigure.actuate.web.servlet.ManagementWebSecurityAutoConfiguration;
import org.springframework.boot.security.oauth2.server.resource.autoconfigure.OAuth2ResourceServerAutoConfiguration;
import org.springframework.boot.security.oauth2.server.resource.autoconfigure.web.OAuth2ResourceServerWebSecurityAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.oauth2.server.resource.web.access.BearerTokenAccessDeniedHandler;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.servlet.HandlerExceptionResolver;

/**
 * The cross-cutting baseline every service gets: JWT security (ADR-0009), the authorization
 * enforcement point (ADR-0010), ProblemDetail errors and logs sent over OTLP. Configuration lives
 * in {@code flowpay-platform.yml}, which each service imports.
 *
 * <p>Runs before Boot's resource-server and MVC auto-configuration so their default filter chain,
 * JWT converter and ProblemDetail handler back off. Boot still builds the {@code JwtDecoder} from
 * the properties and adds the token validator declared here to its checks.
 */
@AutoConfiguration(
        before = {
            OAuth2ResourceServerAutoConfiguration.class,
            OAuth2ResourceServerWebSecurityAutoConfiguration.class,
            ManagementWebSecurityAutoConfiguration.class,
            WebMvcAutoConfiguration.class
        },
        after = OpenTelemetrySdkAutoConfiguration.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class PlatformAutoConfiguration {

    static final String OPEN_TELEMETRY_APPENDER = "OpenTelemetry";

    @Bean
    SecurityFilterChain platformSecurityFilterChain(
            HttpSecurity http,
            @Qualifier("handlerExceptionResolver") HandlerExceptionResolver exceptionResolver,
            ObjectProvider<StaffGate> staffGates,
            ObjectProvider<ApiPrefix> apiPrefix)
            throws Exception {
        // The bearer handlers set the status and the RFC 6750 WWW-Authenticate header but write no
        // body. The MVC exception resolver then writes it through PlatformExceptionHandler, so
        // 401 and 403 look like every other problem response.
        AuthenticationEntryPoint bearerEntryPoint = new BearerTokenAuthenticationEntryPoint();
        AccessDeniedHandler bearerAccessDenied = new BearerTokenAccessDeniedHandler();
        AuthenticationEntryPoint entryPoint =
                (request, response, exception) -> {
                    bearerEntryPoint.commence(request, response, exception);
                    exceptionResolver.resolveException(request, response, null, exception);
                };
        // ADR-0010's outer layer: one rule per staff role gates every endpoint under its prefix
        // before a controller runs, in every service, so a staff use case that forgot its policy
        // check is still guarded. A refusal is audited and answered with the service's code for
        // that role, like the policy's own.
        Map<StaffRole, String> deniedCodes = deniedCodes(staffGates);
        String prefix = apiPrefix.getIfAvailable(() -> ApiPrefix.NONE).value();
        List<StaffPath> staffPaths =
                Arrays.stream(StaffRole.values())
                        .map(
                                role ->
                                        new StaffPath(
                                                role,
                                                PathPatternRequestMatcher.withDefaults()
                                                        .matcher(
                                                                prefix + role.pathPrefix() + "/**"),
                                                deniedCodes.getOrDefault(
                                                        role, PlatformProblems.ACCESS_DENIED)))
                        .toList();
        AccessDeniedHandler accessDenied =
                (request, response, exception) -> {
                    bearerAccessDenied.handle(request, response, exception);
                    Exception answered =
                            staffPaths.stream()
                                    .filter(path -> path.matcher().matches(request))
                                    .findFirst()
                                    .<Exception>map(
                                            path ->
                                                    Authorizer.denyStaffPath(
                                                            path.role(), path.deniedCode()))
                                    .orElse(exception);
                    exceptionResolver.resolveException(request, response, null, answered);
                };

        return http.authorizeHttpRequests(
                        requests -> {
                            requests.requestMatchers(
                                            "/actuator/health", "/actuator/health/**", "/error")
                                    .permitAll();
                            staffPaths.forEach(
                                    path ->
                                            requests.requestMatchers(path.matcher())
                                                    .hasRole(path.role().role()));
                            requests.anyRequest().authenticated();
                        })
                .oauth2ResourceServer(
                        resourceServer ->
                                resourceServer
                                        .jwt(jwt -> {})
                                        .authenticationEntryPoint(entryPoint)
                                        .accessDeniedHandler(accessDenied))
                .exceptionHandling(
                        exceptions ->
                                exceptions
                                        .authenticationEntryPoint(entryPoint)
                                        .accessDeniedHandler(accessDenied))
                .sessionManagement(
                        session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // Bearer tokens only, no cookies, so there is nothing for CSRF to protect.
                .csrf(AbstractHttpConfigurer::disable)
                .build();
    }

    /** Picked up by the resource server in place of Boot's converter. */
    @Bean
    JwtAuthenticationConverter jwtAuthenticationConverter() {
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(PlatformAutoConfiguration::realmRoles);
        return converter;
    }

    /** Boot adds this to its JwtDecoder's signature, issuer and expiry checks. */
    @Bean
    OAuth2TokenValidator<Jwt> subjectIsCustomerIdValidator() {
        OAuth2Error invalidSubject =
                new OAuth2Error(
                        OAuth2ErrorCodes.INVALID_TOKEN, "The sub claim is not a Customer ID", null);
        return jwt ->
                isCanonicalUuid(jwt.getSubject())
                        ? OAuth2TokenValidatorResult.success()
                        : OAuth2TokenValidatorResult.failure(invalidSubject);
    }

    /** ADR-0010's enforcement point. Uses the service's {@link Clock} if it declares one. */
    @Bean
    Authorizer authorizer(ObjectProvider<Clock> clock) {
        return new Authorizer(clock.getIfAvailable(Clock::systemUTC));
    }

    @Bean
    PlatformExceptionHandler platformExceptionHandler(
            ObjectProvider<ConstraintRegistry> constraints) {
        // A service without a registry gets the ADR-0007 default: every violation is an
        // Invariant breach.
        return new PlatformExceptionHandler(
                new DatabaseFailureAnswers(constraints.getIfAvailable(ConstraintRegistry::empty)));
    }

    @Bean
    ProblemDetailStamper problemDetailStamper(ObjectProvider<Tracer> tracer) {
        return new ProblemDetailStamper(tracer);
    }

    /**
     * Sends application logs through the OpenTelemetry SDK, so they reach Loki carrying the active
     * span's trace ID. Boot configures the SDK's log exporter but does not bridge Logback into it.
     */
    @Bean
    @ConditionalOnBean(OpenTelemetry.class)
    SmartInitializingSingleton openTelemetryLogbackAppenderInstaller(OpenTelemetry openTelemetry) {
        return () -> {
            if (!(LoggerFactory.getILoggerFactory() instanceof LoggerContext context)) {
                return;
            }
            // Attached in code, not via logback-spring.xml, so services keep Boot's console and
            // structured logging setup. Boot re-initialises Logback per application context, which
            // drops the appender; the name check stops duplicates when it survives.
            Logger root = context.getLogger(Logger.ROOT_LOGGER_NAME);
            if (root.getAppender(OPEN_TELEMETRY_APPENDER) == null) {
                OpenTelemetryAppender appender = new OpenTelemetryAppender();
                appender.setName(OPEN_TELEMETRY_APPENDER);
                appender.setContext(context);
                // Key-value pairs, such as the authorization audit's, become log attributes.
                appender.setCaptureKeyValuePairAttributes(true);
                appender.start();
                root.addAppender(appender);
            }
            OpenTelemetryAppender.install(openTelemetry);
        };
    }

    /**
     * Each staff role's code for this service: its {@link StaffGate}'s, else the platform's generic
     * one. Two gates for one role are a wiring bug, refused at startup.
     */
    private static Map<StaffRole, String> deniedCodes(ObjectProvider<StaffGate> staffGates) {
        Map<StaffRole, String> codes = new EnumMap<>(StaffRole.class);
        staffGates
                .orderedStream()
                .forEach(
                        gate -> {
                            if (codes.putIfAbsent(gate.role(), gate.deniedCode()) != null) {
                                throw new IllegalStateException(
                                        "More than one StaffGate for " + gate.role());
                            }
                        });
        return codes;
    }

    /** Keycloak realm roles ({@code realm_access.roles}) become {@code ROLE_<name>}. */
    private static Collection<GrantedAuthority> realmRoles(Jwt jwt) {
        Map<String, Object> realmAccess = jwt.getClaimAsMap("realm_access");
        if (realmAccess == null || !(realmAccess.get("roles") instanceof Collection<?> roles)) {
            return List.of();
        }
        return roles.stream()
                .filter(String.class::isInstance)
                .map(role -> (GrantedAuthority) new SimpleGrantedAuthority("ROLE_" + role))
                .toList();
    }

    /** {@link UUID#fromString} alone also accepts non-canonical forms like {@code 1-1-1-1-1}. */
    private static boolean isCanonicalUuid(@Nullable String value) {
        try {
            return value != null && UUID.fromString(value).toString().equals(value);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** One staff role's edge rule: its prefix, and the code this service refuses it with. */
    private record StaffPath(StaffRole role, RequestMatcher matcher, String deniedCode) {}
}
