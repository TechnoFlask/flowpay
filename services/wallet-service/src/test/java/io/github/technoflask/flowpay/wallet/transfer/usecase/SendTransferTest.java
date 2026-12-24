package io.github.technoflask.flowpay.wallet.transfer.usecase;

import static io.github.technoflask.flowpay.wallet.jooq.tables.Outbox.OUTBOX;
import static io.github.technoflask.flowpay.wallet.jooq.tables.Posting.POSTING;
import static io.github.technoflask.flowpay.wallet.jooq.tables.Transfer.TRANSFER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.technoflask.flowpay.contracts.events.wallet.TransferCompleted;
import io.github.technoflask.flowpay.contracts.events.wallet.TransferDeclined;
import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.github.technoflask.flowpay.wallet.TestFundings;
import io.github.technoflask.flowpay.wallet.TestLedger;
import io.github.technoflask.flowpay.wallet.TestWallets;
import io.github.technoflask.flowpay.wallet.jooq.tables.records.OutboxRecord;
import io.github.technoflask.flowpay.wallet.jooq.tables.records.TransferRecord;
import io.github.technoflask.flowpay.wallet.transfer.domain.SenderDecline;
import io.github.technoflask.flowpay.wallet.transfer.domain.Transfer;
import io.github.technoflask.flowpay.wallet.transfer.domain.TransferDeclineReason;
import io.github.technoflask.flowpay.wallet.transfer.domain.TransferNote;
import io.github.technoflask.flowpay.wallet.transfer.domain.TransferStatus;
import io.github.technoflask.flowpay.wallet.transfer.usecase.exception.HandleNotFoundException;
import io.github.technoflask.flowpay.wallet.transfer.usecase.exception.SelfTransferException;
import io.github.technoflask.flowpay.wallet.wallet.domain.Handle;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import io.github.technoflask.flowpay.wallet.wallet.domain.WalletStatus;
import io.github.technoflask.flowpay.wallet.wallet.protocol.WalletNotProvisionedException;
import io.github.technoflask.flowpay.wallet.wallet.usecase.ProvisionWallet;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * #36's Transfer against the wallet database: one Journal Entry between the two Main Balances, the
 * Declines in their order, the cases that are not a Transfer. The concurrency criteria are in
 * {@link SendTransferConcurrencyTest}.
 */
@SpringBootTest
class SendTransferTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "wallet");
    }

    @Autowired private SendTransfer sendTransfer;
    @Autowired private TestFundings testFundings;
    @Autowired private TestLedger ledger;
    @Autowired private ProvisionWallet provision;
    @Autowired private TransactionTemplate tx;
    @Autowired private DSLContext dsl;
    @Autowired private ObjectMapper json;

    private Wallet asha;
    private Wallet ravi;

    @BeforeEach
    void setUp() {
        asha = TestWallets.provision(provision, tx);
        ravi = TestWallets.provision(provision, tx);
    }

    @Test
    void movesTheMoneyBetweenTheMainBalancesInOneJournalEntry() {
        fund(asha, "500");

        SendTransfer.Result result = send(asha, ravi.handle(), "120.50", "dinner");

        assertThat(result).isInstanceOf(SendTransfer.Completed.class);
        Transfer transfer = result.transfer();
        assertThat(transfer.status()).isEqualTo(TransferStatus.COMPLETED);
        assertThat(transfer.senderWalletId()).isEqualTo(asha.id());
        assertThat(transfer.recipientWalletId()).isEqualTo(ravi.id());
        assertThat(ledger.mainBalance(asha.id())).isEqualTo(inr("379.50"));
        assertThat(ledger.mainBalance(ravi.id())).isEqualTo(inr("120.50"));

        TransferRecord row = dsl.fetchSingle(TRANSFER, TRANSFER.ID.eq(transfer.id()));
        assertThat(row.getStatus()).isEqualTo(TransferStatus.COMPLETED);
        assertThat(row.getAmount()).isEqualByComparingTo("120.50");
        assertThat(row.getNote()).isEqualTo("dinner");
        assertThat(row.getDeclineReason()).isNull();
        assertThat(row.getJournalEntryId()).isEqualTo(transfer.journalEntryId());
        assertThat(row.getCreatedAt()).isEqualTo(transfer.createdAt());
        assertThat(row.getSenderCustomerId()).isEqualTo(asha.customerId());
        assertThat(row.getRecipientCustomerId()).isEqualTo(ravi.customerId());

        UUID ashaMain = ledger.mainBalanceId(asha.id());
        UUID raviMain = ledger.mainBalanceId(ravi.id());
        assertThat(
                        dsl.select(POSTING.LEDGER_ACCOUNT_ID, POSTING.AMOUNT)
                                .from(POSTING)
                                .where(POSTING.JOURNAL_ENTRY_ID.eq(transfer.journalEntryId()))
                                .fetchMap(POSTING.LEDGER_ACCOUNT_ID, POSTING.AMOUNT))
                .hasSize(2)
                .hasEntrySatisfying(ashaMain, a -> assertThat(a).isEqualByComparingTo("-120.50"))
                .hasEntrySatisfying(raviMain, a -> assertThat(a).isEqualByComparingTo("120.50"));
    }

    @Test
    void announcesTheCompletedTransferToBothParties() {
        fund(asha, "500");

        Transfer transfer = send(asha, ravi.handle(), "100", "rent 🏠").transfer();

        OutboxRecord event = event(transfer.id());
        assertThat(event.getAggregateType()).isEqualTo("transfer");
        assertThat(event.getType()).isEqualTo(TransferCompleted.TYPE);
        assertThat(event.getEventVersion()).isEqualTo((short) TransferCompleted.VERSION);
        Map<String, Object> expected = new HashMap<>();
        expected.put("transferId", transfer.id().toString());
        expected.put("senderWalletId", asha.id().toString());
        expected.put("senderCustomerId", asha.customerId().toString());
        expected.put("senderHandle", asha.handle().value());
        expected.put("recipientWalletId", ravi.id().toString());
        expected.put("recipientCustomerId", ravi.customerId().toString());
        expected.put("recipientHandle", ravi.handle().value());
        expected.put("amount", "100.00");
        expected.put("currency", "INR");
        expected.put("note", "rent 🏠");
        assertThat(json.readTree(event.getPayload().data())).isEqualTo(json.valueToTree(expected));
    }

    @Test
    void declinesLessMainBalanceThanTheAmountAndMovesNothing() {
        fund(asha, "50");

        SendTransfer.Result result = send(asha, ravi.handle(), "50.01", null);

        assertThat(result).isInstanceOf(SendTransfer.Declined.class);
        assertThat(result.transfer().declineReason())
                .isEqualTo(TransferDeclineReason.WALLET_INSUFFICIENT_MAIN_BALANCE);
        assertThat(((SendTransfer.Declined) result).decline().reason())
                .isEqualTo(SenderDecline.Reason.WALLET_INSUFFICIENT_MAIN_BALANCE);
        assertThat(ledger.mainBalance(asha.id())).isEqualTo(inr("50"));
        assertThat(ledger.mainBalance(ravi.id())).isEqualTo(inr("0"));

        TransferRecord row = dsl.fetchSingle(TRANSFER, TRANSFER.ID.eq(result.transfer().id()));
        assertThat(row.getStatus()).isEqualTo(TransferStatus.DECLINED);
        assertThat(row.getJournalEntryId()).isNull();
        assertThat(row.getLimitValue()).isNull();
    }

    @ParameterizedTest
    @EnumSource(
            value = WalletStatus.class,
            names = {"FROZEN", "CLOSED"})
    void declinesASenderThatIsNotOpen(WalletStatus status) {
        fund(asha, "500");
        TestWallets.setStatus(asha.id(), status);

        SendTransfer.Result result = send(asha, ravi.handle(), "10", null);

        assertThat(result.transfer().declineReason())
                .isEqualTo(TransferDeclineReason.WALLET_SENDER_NOT_OPEN);
        assertThat(ledger.mainBalance(asha.id())).isEqualTo(inr("500"));
    }

    /**
     * The database keeps the precise reason; the sender, and the event to notification-service, get
     * the one generic code.
     */
    @Test
    void aRecipientThatIsNotOpenIsHiddenFromTheSender() {
        fund(asha, "500");
        TestWallets.setStatus(ravi.id(), WalletStatus.FROZEN);

        SendTransfer.Result result = send(asha, ravi.handle(), "10", null);

        assertThat(result.transfer().declineReason())
                .isEqualTo(TransferDeclineReason.WALLET_RECIPIENT_NOT_OPEN);
        assertThat(((SendTransfer.Declined) result).decline().reason())
                .isEqualTo(SenderDecline.Reason.WALLET_RECIPIENT_CANNOT_RECEIVE);
        assertThat(ledger.mainBalance(asha.id())).isEqualTo(inr("500"));

        OutboxRecord event = event(result.transfer().id());
        assertThat(event.getType()).isEqualTo(TransferDeclined.TYPE);
        assertThat(json.readTree(event.getPayload().data()))
                .isEqualTo(
                        json.valueToTree(
                                Map.of(
                                        "transferId", result.transfer().id().toString(),
                                        "senderWalletId", asha.id().toString(),
                                        "senderCustomerId", asha.customerId().toString(),
                                        "recipientHandle", ravi.handle().value(),
                                        "amount", "10.00",
                                        "currency", "INR",
                                        "reason", "WALLET_RECIPIENT_CANNOT_RECEIVE")));
    }

    /** The free probe: an empty sender is told about their balance, not about the recipient. */
    @Test
    void anEmptySenderLearnsNothingAboutAFrozenRecipient() {
        TestWallets.setStatus(ravi.id(), WalletStatus.FROZEN);

        SendTransfer.Result result = send(asha, ravi.handle(), "1", null);

        assertThat(result.transfer().declineReason())
                .isEqualTo(TransferDeclineReason.WALLET_INSUFFICIENT_MAIN_BALANCE);
    }

    @Test
    void aCallerWithoutAWalletIsNotATransfer() {
        int before = dsl.fetchCount(TRANSFER, TRANSFER.RECIPIENT_WALLET_ID.eq(ravi.id()));

        assertThatThrownBy(
                        () -> sendTransfer.send(UUID.randomUUID(), ravi.handle(), inr("1"), null))
                .isInstanceOf(WalletNotProvisionedException.class);

        assertThat(dsl.fetchCount(TRANSFER, TRANSFER.RECIPIENT_WALLET_ID.eq(ravi.id())))
                .isEqualTo(before);
    }

    @Test
    void anUnknownHandleIsNotATransfer() {
        fund(asha, "10");

        assertThatThrownBy(() -> send(asha, new Handle("no.such.99999@flowpay"), "1", null))
                .isInstanceOf(HandleNotFoundException.class);
        assertThat(dsl.fetchCount(TRANSFER, TRANSFER.SENDER_WALLET_ID.eq(asha.id()))).isZero();
    }

    /** A Customer who changed their Handle is not reachable by the old one. */
    @Test
    void aRetiredHandleIsNotFound() {
        fund(asha, "10");
        Handle old = ravi.handle();
        // The UUIDv7's last digits are random; its first ones are a timestamp shared by nearby ids.
        String id = ravi.id().toString();
        Handle current = new Handle("renamed." + id.substring(id.length() - 12) + "@flowpay");
        TestWallets.changeHandle(ravi.id(), current.value());

        assertThatThrownBy(() -> send(asha, old, "1", null))
                .isInstanceOf(HandleNotFoundException.class);
        assertThat(send(asha, current, "1", null)).isInstanceOf(SendTransfer.Completed.class);
    }

    @Test
    void sendingToYourselfIsNotATransfer() {
        fund(asha, "10");

        assertThatThrownBy(() -> send(asha, asha.handle(), "1", null))
                .isInstanceOf(SelfTransferException.class);
        assertThat(dsl.fetchCount(TRANSFER, TRANSFER.SENDER_WALLET_ID.eq(asha.id()))).isZero();
    }

    @Test
    void refusesANonPositiveAmount() {
        assertThatIllegalArgumentException().isThrownBy(() -> send(asha, ravi.handle(), "0", null));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> send(asha, ravi.handle(), "-5", null));
    }

    private SendTransfer.Result send(Wallet from, Handle to, String amount, String note) {
        return sendTransfer.send(
                from.customerId(), to, inr(amount), TransferNote.fromInput(note).orElse(null));
    }

    private void fund(Wallet wallet, String amount) {
        testFundings.fund(wallet, amount);
    }

    private OutboxRecord event(UUID transferId) {
        return dsl.selectFrom(OUTBOX).where(OUTBOX.AGGREGATE_ID.eq(transferId)).fetchSingle();
    }

    private static Money inr(String amount) {
        return Money.parse(amount, Currency.INR);
    }
}
