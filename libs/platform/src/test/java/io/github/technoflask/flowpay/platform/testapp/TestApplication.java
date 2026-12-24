package io.github.technoflask.flowpay.platform.testapp;

import io.github.technoflask.flowpay.platform.CurrentCustomerId;
import io.github.technoflask.flowpay.platform.authz.Admin;
import io.github.technoflask.flowpay.platform.authz.Decision;
import io.github.technoflask.flowpay.platform.authz.Ops;
import io.github.technoflask.flowpay.platform.authz.PolicyDeniedException;
import io.github.technoflask.flowpay.platform.authz.StaffGate;
import io.github.technoflask.flowpay.platform.authz.StaffRole;
import io.github.technoflask.flowpay.platform.constraints.ConstraintCategory;
import io.github.technoflask.flowpay.platform.constraints.ConstraintRegistry;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** A minimal service built on the platform starter, as a real service would be. */
@SpringBootApplication
public class TestApplication {

    /** As a service with ops endpoints declares it. No admin gate: admin paths get the default. */
    @Bean
    StaffGate opsGate() {
        return new StaffGate(StaffRole.OPS, "TEST_OPS_ONLY");
    }

    @RestController
    static class TestController {

        @GetMapping("/test/me")
        String me(@CurrentCustomerId UUID customerId) {
            return customerId.toString();
        }

        /** What the Authorizer throws for another Customer's resource. */
        @GetMapping("/test/concealed")
        String concealed() {
            throw new PolicyDeniedException(Decision.conceal("NOT_OWNER"));
        }

        /** What the Authorizer throws for a status gate on the caller's own resource. */
        @GetMapping("/test/forbidden")
        String forbidden() {
            throw new PolicyDeniedException(Decision.forbid("WALLET_FROZEN"));
        }

        /** An ops endpoint whose use case forgot its policy check: only the edge guards it. */
        @GetMapping(Ops.PATH_PREFIX + "/test/unchecked")
        String opsUnchecked() {
            return "reached";
        }

        /** An admin endpoint in a service that declared no admin gate: only the edge guards it. */
        @GetMapping(Admin.PATH_PREFIX + "/test/unchecked")
        String adminUnchecked() {
            return "reached";
        }

        @PostMapping("/test/orders")
        String create(@Valid @RequestBody OrderRequest request) {
            return "created";
        }

        @GetMapping("/test/boom")
        String boom() {
            throw new IllegalStateException("SELECT secret FROM internals");
        }

        @GetMapping("/test/violations/validation-gap")
        String validationGap() {
            throw PostgresErrors.violation("23514", "ck_test_order_reference", "test_order");
        }

        @GetMapping("/test/violations/unregistered")
        String unregistered() {
            throw PostgresErrors.violation("23505", "uq_test_order_unmapped", "test_order");
        }

        /** An Expected constraint that a call site forgot to turn into a domain outcome. */
        @GetMapping("/test/violations/expected-unhandled")
        String expectedUnhandled() {
            throw PostgresErrors.violation("23505", "uq_test_order_open", "test_order");
        }

        /** A database error that is not a constraint violation (40001: serialization failure). */
        @GetMapping("/test/violations/other-database-error")
        String otherDatabaseError() {
            throw PostgresErrors.violation("40001", null, null);
        }

        /** A wait past lock_timeout (55P03, ADR-0006). */
        @GetMapping("/test/violations/lock-timeout")
        String lockTimeout() {
            throw PostgresErrors.violation("55P03", null, null);
        }

        /** A deadlock (40P01): the lock ordering was broken. */
        @GetMapping("/test/violations/deadlock")
        String deadlock() {
            throw PostgresErrors.violation("40P01", null, null);
        }
    }

    @Bean
    ConstraintRegistry constraintRegistry() {
        return ConstraintRegistry.of(
                Map.of(
                        "ck_test_order_reference", ConstraintCategory.VALIDATION_GAP,
                        "uq_test_order_open", ConstraintCategory.EXPECTED));
    }

    record OrderRequest(@NotBlank String reference, @NotNull @Valid List<Line> lines) {}

    record Line(@Positive int quantity) {}
}
