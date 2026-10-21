package io.github.technoflask.flowpay.platform.testapp;

import io.github.technoflask.flowpay.platform.CurrentCustomerId;
import io.github.technoflask.flowpay.platform.authz.Decision;
import io.github.technoflask.flowpay.platform.authz.PolicyDeniedException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** A minimal service built on the platform starter, as a real service would be. */
@SpringBootApplication
public class TestApplication {

    @RestController
    static class TestController {

        @GetMapping("/test/me")
        String me(@CurrentCustomerId UUID customerId) {
            return customerId.toString();
        }

        /** What the Authorizer throws for another Customer's resource. */
        @GetMapping("/test/concealed")
        String concealed() {
            throw new PolicyDeniedException(Decision.conceal("not-owner"));
        }

        /** What the Authorizer throws for a status gate on the caller's own resource. */
        @GetMapping("/test/forbidden")
        String forbidden() {
            throw new PolicyDeniedException(Decision.forbid("wallet-frozen"));
        }

        @PostMapping("/test/orders")
        String create(@Valid @RequestBody OrderRequest request) {
            return "created";
        }

        @GetMapping("/test/boom")
        String boom() {
            throw new IllegalStateException("SELECT secret FROM internals");
        }
    }

    record OrderRequest(@NotBlank String reference, @NotNull @Valid List<Line> lines) {}

    record Line(@Positive int quantity) {}
}
