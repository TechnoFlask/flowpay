package io.github.technoflask.flowpay.platform.authz;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.platform.authz.Decision.Exposure;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** {@link Action#VIEW_TRANSFER} as a decision table (ADR-0010). */
class TransferPoliciesTest {

    private static final UUID SENDER = UUID.randomUUID();
    private static final UUID RECIPIENT = UUID.randomUUID();
    private static final UUID STRANGER = UUID.randomUUID();

    @ParameterizedTest(name = "{0} viewing a Transfer that is completed={1}: {2}")
    @CsvSource({
        "SENDER,    true,  ALLOW,",
        "SENDER,    false, ALLOW,",
        "RECIPIENT, true,  ALLOW,",
        "RECIPIENT, false, CONCEAL, TRANSFER_DECLINED_TO_RECIPIENT",
        "STRANGER,  true,  CONCEAL, NOT_A_TRANSFER_PARTY",
        "STRANGER,  false, CONCEAL, NOT_A_TRANSFER_PARTY",
        // An ops role grants nothing here: no ops action reads Transfers yet.
        "OPS,       true,  CONCEAL, NOT_A_TRANSFER_PARTY",
    })
    void view(String caller, boolean completed, String outcome, String reason) {
        Subject subject =
                switch (caller) {
                    case "SENDER" -> new Subject(SENDER, Set.of("customer"));
                    case "RECIPIENT" -> new Subject(RECIPIENT, Set.of("customer"));
                    case "STRANGER" -> new Subject(STRANGER, Set.of("customer"));
                    case "OPS" -> new Subject(STRANGER, Set.of("ops"));
                    default -> throw new IllegalArgumentException(caller);
                };
        AuthzContext context =
                new AuthzContext(
                        subject,
                        Action.VIEW_TRANSFER,
                        new TransferResource(SENDER, RECIPIENT, completed),
                        new Environment(Instant.parse("2026-11-12T10:00:00Z"), null));

        Decision decision = Action.VIEW_TRANSFER.policy().evaluate(context);

        if (outcome.equals("ALLOW")) {
            assertThat(decision).isInstanceOf(Decision.Allow.class);
        } else {
            assertThat(decision).isEqualTo(new Decision.Deny(reason, Exposure.valueOf(outcome)));
        }
    }
}
