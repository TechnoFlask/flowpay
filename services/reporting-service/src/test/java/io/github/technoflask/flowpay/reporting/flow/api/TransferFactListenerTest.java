package io.github.technoflask.flowpay.reporting.flow.api;

import static io.github.technoflask.flowpay.reporting.Events.TRANSFER_TOPIC;
import static io.github.technoflask.flowpay.reporting.jooq.Tables.FLOW_FACT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.technoflask.flowpay.contracts.events.wallet.TransferCompleted;
import io.github.technoflask.flowpay.reporting.Events;
import io.github.technoflask.flowpay.reporting.Rows;
import io.github.technoflask.flowpay.reporting.TestKafka;
import io.github.technoflask.flowpay.reporting.jooq.tables.records.FlowFactRecord;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** Completed Transfers become Transfer facts. */
@ExtendWith(OutputCaptureExtension.class)
class TransferFactListenerTest extends FactListenerTest {

    /** The stored flow code, pinned by {@code FlowFactRepositoryTest}. */
    private static final short TRANSFER = 2;

    /**
     * Issue #67, ADR-0014: a Transfer's Customer IDs, Wallet IDs, Handles, note and its own id
     * reach neither the database nor the logs.
     */
    @Test
    void aTransferLeavesNoPersonalDataBehind(CapturedOutput output) {
        UUID transferId = UUID.randomUUID();
        TransferCompleted transfer = Events.transfer(transferId, "300.00");
        UUID event =
                TestKafka.send(
                        Events.transferCompleted(
                                transferId, UUID.randomUUID(), Events.now(), transfer));

        FlowFactRecord fact = awaitFact(event);
        await().atMost(WITHIN).until(() -> output.getAll().contains("Recorded event " + event));

        assertThat(fact.getFlow()).isEqualTo(TRANSFER);
        assertThat(fact.getAmount()).isEqualByComparingTo(new BigDecimal("300.00"));
        List<String> personal =
                List.of(
                        transfer.transferId().toString(),
                        transfer.senderWalletId().toString(),
                        transfer.senderCustomerId().toString(),
                        transfer.senderHandle(),
                        transfer.recipientWalletId().toString(),
                        transfer.recipientCustomerId().toString(),
                        transfer.recipientHandle(),
                        transfer.note());
        String everyRow = Rows.everyRowAsText(dsl);
        String logs = output.getAll();
        for (String value : personal) {
            assertThat(everyRow).as("the database").doesNotContain(value);
            assertThat(logs).as("the logs").doesNotContain(value);
        }
    }

    @Test
    void aDeclinedTransferIsSkipped() {
        UUID transfer = UUID.randomUUID();
        UUID declined =
                TestKafka.send(Events.transferDeclined(transfer, UUID.randomUUID(), Events.now()));
        awaitFact(
                TestKafka.send(
                        Events.transferCompleted(
                                transfer,
                                UUID.randomUUID(),
                                Events.now(),
                                Events.transfer(transfer, "1.00"))));

        assertThat(dsl.fetchCount(FLOW_FACT, FLOW_FACT.EVENT_ID.eq(declined))).isZero();
        assertThat(TestKafka.deadLettered(TRANSFER_TOPIC, declined)).isFalse();
    }
}
