package io.github.technoflask.flowpay.platform;

import io.github.technoflask.flowpay.platform.authz.Action;
import io.github.technoflask.flowpay.platform.authz.AuthzContext;
import io.github.technoflask.flowpay.platform.authz.Decision;
import io.github.technoflask.flowpay.platform.authz.Decision.Deny;
import io.github.technoflask.flowpay.platform.authz.Environment;
import io.github.technoflask.flowpay.platform.authz.PolicyDeniedException;
import io.github.technoflask.flowpay.platform.authz.Resource;
import io.github.technoflask.flowpay.platform.authz.StaffRole;
import io.github.technoflask.flowpay.platform.authz.Subject;
import java.time.Clock;
import java.util.Arrays;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * The policy enforcement point (ADR-0010). A use case calls it inside its transaction, after
 * loading and locking the resource's rows. It takes the subject from the request's token and the
 * environment from the clock and the request, then evaluates the action's policy.
 *
 * <p>{@link #enforce} is for commands: a Deny is audited and thrown as {@link
 * PolicyDeniedException}. {@link #decide} is for queries that need the decision as a value, such as
 * leaving items out of a list, so it does not audit Denies. Both audit every Permit given to staff
 * ({@link StaffRole}): what staff did, or looked at, is always on record.
 *
 * <p>Audit records go to their own logger, {@value #AUDIT_LOGGER}, as key-value pairs: never
 * request values (ADR-0010).
 */
@Slf4j(topic = Authorizer.AUDIT_LOGGER)
@RequiredArgsConstructor
public class Authorizer {

    static final String AUDIT_LOGGER = "io.github.technoflask.flowpay.authz.audit";

    private static final String ROLE_PREFIX = "ROLE_";

    private final Clock clock;

    public Decision decide(Action action, Resource resource) {
        AuthzContext context = context(action, resource);
        Decision decision = action.policy().evaluate(context);
        auditStaffPermit(context, decision);
        return decision;
    }

    public void enforce(Action action, Resource resource) {
        AuthzContext context = context(action, resource);
        switch (action.policy().evaluate(context)) {
            case Decision.Allow allow -> auditStaffPermit(context, allow);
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
     * The filter chain refused a caller without {@code role} on that role's path. Audited like a
     * policy's Deny, and returned so it is answered the same way: 403 with {@code deniedCode}.
     */
    static PolicyDeniedException denyStaffPath(StaffRole role, String deniedCode) {
        Deny deny = Decision.forbid(deniedCode);
        auditDeny(role.pathAction(), null, deny, currentSubject().customerId());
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

    private static void auditStaffPermit(AuthzContext context, Decision decision) {
        boolean staff =
                Arrays.stream(StaffRole.values())
                        .anyMatch(role -> context.subject().hasRole(role.role()));
        if (decision instanceof Decision.Allow && staff) {
            log.atInfo()
                    .setMessage("Authorization permitted for staff")
                    .addKeyValue("authz.decision", "permit")
                    .addKeyValue("authz.action", context.action().name())
                    .addKeyValue(
                            "authz.resourceType", context.action().resourceType().getSimpleName())
                    .addKeyValue("authz.customerId", context.subject().customerId())
                    .log();
        }
    }

    /**
     * The caller, from a bearer token or, at the gateway, a browser session. Both are named by the
     * {@code sub} of a token that was validated first, so the name is a UUID.
     */
    static Subject currentSubject() {
        Authentication caller = SecurityContextHolder.getContext().getAuthentication();
        if (caller == null || caller instanceof AnonymousAuthenticationToken) {
            throw new AuthenticationCredentialsNotFoundException("No caller to authorize");
        }
        Set<String> roles =
                caller.getAuthorities().stream()
                        .map(GrantedAuthority::getAuthority)
                        .filter(authority -> authority != null && authority.startsWith(ROLE_PREFIX))
                        .map(authority -> authority.substring(ROLE_PREFIX.length()))
                        .collect(Collectors.toUnmodifiableSet());
        return new Subject(UUID.fromString(caller.getName()), roles);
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
