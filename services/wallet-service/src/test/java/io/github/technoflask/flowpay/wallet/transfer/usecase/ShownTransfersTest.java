package io.github.technoflask.flowpay.wallet.transfer.usecase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import io.github.technoflask.flowpay.platform.Authorizer;
import io.github.technoflask.flowpay.wallet.TestCallers;
import io.github.technoflask.flowpay.wallet.TestMoney;
import io.github.technoflask.flowpay.wallet.transfer.domain.Transfer;
import io.github.technoflask.flowpay.wallet.transfer.domain.TransferDeclineReason;
import io.github.technoflask.flowpay.wallet.transfer.domain.TransferStatus;
import io.github.technoflask.flowpay.wallet.transfer.persistence.TransferWithParties;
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
    private static final Transfer COMPLETED = transfer(TransferStatus.COMPLETED);
    private static final Transfer DECLINED = transfer(TransferStatus.DECLINED);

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
        TransferWithParties completed = new TransferWithParties(COMPLETED, SENDER, RECIPIENT);

        assertThat(shown.allowed(List.of(completed))).containsExactly(COMPLETED);
    }

    /** As if a query lost its filter: the page fails rather than show the recipient a decline. */
    @Test
    void refusesThePageWhenAQueryListedWhatThePolicyDenies() {
        TransferWithParties declined = new TransferWithParties(DECLINED, SENDER, RECIPIENT);

        assertThatIllegalStateException()
                .isThrownBy(() -> shown.allowed(List.of(declined)))
                .withMessageContaining("TRANSFER_DECLINED_TO_RECIPIENT");
    }

    @Test
    void refusesATransferOfSomeoneElses() {
        TransferWithParties strangers =
                new TransferWithParties(COMPLETED, UUID.randomUUID(), UUID.randomUUID());

        assertThatIllegalStateException()
                .isThrownBy(() -> shown.allowed(List.of(strangers)))
                .withMessageContaining("NOT_A_TRANSFER_PARTY");
    }

    private static Transfer transfer(TransferStatus status) {
        boolean completed = status == TransferStatus.COMPLETED;
        return new Transfer(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                new Handle("asha@flowpay"),
                new Handle("ravi@flowpay"),
                TestMoney.inr("10"),
                status,
                completed ? null : TransferDeclineReason.WALLET_RECIPIENT_NOT_OPEN,
                null,
                null,
                completed ? UUID.randomUUID() : null,
                Instant.parse("2026-11-13T10:00:00Z"));
    }
}
