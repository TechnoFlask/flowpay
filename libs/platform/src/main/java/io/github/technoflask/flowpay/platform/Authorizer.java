package io.github.technoflask.flowpay.platform;

import io.github.technoflask.flowpay.platform.authz.Action;
import io.github.technoflask.flowpay.platform.authz.AuthzContext;
import io.github.technoflask.flowpay.platform.authz.Decision;
import io.github.technoflask.flowpay.platform.authz.Decision.Deny;
import io.github.technoflask.flowpay.platform.authz.Environment;
import io.github.technoflask.flowpay.platform.authz.Ops;
import io.github.technoflask.flowpay.platform.authz.PolicyDeniedException;
import io.github.technoflask.flowpay.platform.authz.Resource;
import io.github.technoflask.flowpay.platform.authz.Subject;
import java.time.Clock;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * The policy enforcement point (ADR-0010). A use case calls it inside its transaction, after
 * loading and locking the resource's rows. It takes the subject from the request's token and the
 * environment from the clock and the request, then evaluates the action's policy.
 *
 * <p>{@link #enforce} is for commands: a Deny is audited and thrown as {@link
 * PolicyDeniedException}. {@link #decide} is for queries that need the decision as a value, such as
 * leaving items out of a list, so it does not audit Denies. Both audit every {@code ops} Permit.
 *
 * <p>Audit records go to their own logger, {@value #AUDIT_LOGGER}, as key-value pairs: never
 * request values (ADR-0010).
 */
@Slf4j(topic = Authorizer.AUDIT_LOGGER)
@RequiredArgsConstructor
public class Authorizer {

    static final String AUDIT_LOGGER = "io.github.technoflask.flowpay.authz.audit";

    private static final String ROLE_PREFIX = "ROLE_";

    /** The audited action name for the filter chain's ops gate, which runs before any use case. */
    static final String OPS_PATH_ACTION = "OPS_PATH";

    private final Clock clock;

    public Decision decide(Action action, Resource resource) {
        AuthzContext context = context(action, resource);
        Decision decision = action.policy().evaluate(context);
        auditOpsPermit(context, decision);
        return decision;
    }

    public void enforce(Action action, Resource resource) {
        AuthzContext context = context(action, resource);
        switch (action.policy().evaluate(context)) {
            case Decision.Allow allow -> auditOpsPermit(context, allow);
            case Deny deny -> {
                auditDeny(
                        action.name(),
                        action.resourceType().getSimpleName(),
                        deny,
                        context.subject().customerId());
                throw new PolicyDeniedException(deny);
            }
        }
    }

    /**
     * The filter chain refused a caller without the {@code ops} role on an ops path. Audited like a
     * policy's Deny, and returned so it is answered the same way: 403 with {@code deniedCode}.
     */
    static PolicyDeniedException denyOpsPath(String deniedCode) {
        Deny deny = Decision.forbid(deniedCode);
        auditDeny(OPS_PATH_ACTION, null, deny, currentSubject().customerId());
        return new PolicyDeniedException(deny);
    }

    private static void auditDeny(
            String action, @Nullable String resourceType, Deny deny, UUID customerId) {
        log.atInfo()
                .setMessage("Authorization denied")
                .addKeyValue("authz.decision", "deny")
                .addKeyValue("authz.action", action)
                .addKeyValue("authz.resourceType", resourceType)
                .addKeyValue("authz.reason", deny.reason())
                .addKeyValue("authz.customerId", customerId)
                .log();
    }

    private AuthzContext context(Action action, Resource resource) {
        return new AuthzContext(currentSubject(), action, resource, currentEnvironment());
    }

    private static void auditOpsPermit(AuthzContext context, Decision decision) {
        if (decision instanceof Decision.Allow && context.subject().hasRole(Ops.ROLE)) {
            log.atInfo()
                    .setMessage("Authorization permitted for ops")
                    .addKeyValue("authz.decision", "permit")
                    .addKeyValue("authz.action", context.action().name())
                    .addKeyValue(
                            "authz.resourceType", context.action().resourceType().getSimpleName())
                    .addKeyValue("authz.customerId", context.subject().customerId())
                    .log();
        }
    }

    /** The security filter chain has already validated the token, so {@code sub} is a UUID. */
    static Subject currentSubject() {
        if (!(SecurityContextHolder.getContext().getAuthentication()
                instanceof JwtAuthenticationToken token)) {
            throw new AuthenticationCredentialsNotFoundException("No bearer token to authorize");
        }
        Set<String> roles =
                token.getAuthorities().stream()
                        .map(GrantedAuthority::getAuthority)
                        .filter(authority -> authority != null && authority.startsWith(ROLE_PREFIX))
                        .map(authority -> authority.substring(ROLE_PREFIX.length()))
                        .collect(Collectors.toUnmodifiableSet());
        return new Subject(UUID.fromString(token.getToken().getSubject()), roles);
    }

    /**
     * The client IP is the direct peer's; behind the M5 gateway it needs forwarded-header support.
     */
    Environment currentEnvironment() {
        String clientIp =
                RequestContextHolder.getRequestAttributes()
                                instanceof ServletRequestAttributes request
                        ? request.getRequest().getRemoteAddr()
                        : null;
        return new Environment(clock.instant(), clientIp);
    }
}
