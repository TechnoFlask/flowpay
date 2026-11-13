package io.github.technoflask.flowpay.wallet.transfer.usecase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import io.github.technoflask.flowpay.platform.Authorizer;
import io.github.technoflask.flowpay.platform.authz.TransferResource;
import io.github.technoflask.flowpay.wallet.TestCallers;
import io.github.technoflask.flowpay.wallet.TestMoney;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityItem;
import io.github.technoflask.flowpay.wallet.transfer.persistence.ListedTransfer;
import io.github.technoflask.flowpay.wallet.wallet.domain.Handle;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The policy, not the query, has the last word on which Transfers a list shows. */
class ShownTransfersTest {

    private static final UUID SENDER = UUID.randomUUID();
    private static final UUID RECIPIENT = UUID.randomUUID();
    private static final ActivityItem RECEIVED =
            ActivityItem.received(
                    UUID.randomUUID(),
                    TestMoney.inr("10"),
                    new Handle("ravi@flowpay"),
                    Instant.parse("2026-11-13T10:00:00Z"));

    private final ShownTransfers shown = new ShownTransfers(new Authorizer(Clock.systemUTC()));

    @BeforeEach
    void signIn() {
        TestCallers.signIn(RECIPIENT);
    }

    @AfterEach
    void signOut() {
        TestCallers.signOut();
    }

    @Test
    void showsWhatThePolicyAllows() {
        ListedTransfer completed =
                new ListedTransfer(RECEIVED, new TransferResource(SENDER, RECIPIENT, true));

        assertThat(shown.items(List.of(completed))).containsExactly(RECEIVED);
    }

    /** As if a query lost its filter: the page fails rather than show the recipient a decline. */
    @Test
    void refusesThePageWhenAQueryListedWhatThePolicyDenies() {
        ListedTransfer declined =
                new ListedTransfer(RECEIVED, new TransferResource(SENDER, RECIPIENT, false));

        assertThatIllegalStateException()
                .isThrownBy(() -> shown.items(List.of(declined)))
                .withMessageContaining("TRANSFER_DECLINED_TO_RECIPIENT");
    }

    @Test
    void refusesATransferOfSomeoneElses() {
        ListedTransfer strangers =
                new ListedTransfer(
                        RECEIVED, new TransferResource(UUID.randomUUID(), UUID.randomUUID(), true));

        assertThatIllegalStateException()
                .isThrownBy(() -> shown.items(List.of(strangers)))
                .withMessageContaining("NOT_A_TRANSFER_PARTY");
    }
}
