package io.github.technoflask.flowpay.wallet.ledger.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The rules of {@code trg_posting_balanced} and {@code trg_journal_entry_has_postings}, held in
 * Java, and applying an entry to locked accounts.
 */
class JournalEntryTest {

    private static final Instant NOW = Instant.parse("2026-11-11T10:00:00Z");
    private static final UUID A = UUID.randomUUID();
    private static final UUID B = UUID.randomUUID();
    private static final UUID C = UUID.randomUUID();

    @Test
    void aMoveDebitsOneAccountAndCreditsTheOther() {
        JournalEntry entry = JournalEntry.move(inr("500"), A, B, NOW);

        assertThat(entry.id()).isNotNull();
        assertThat(entry.postedAt()).isEqualTo(NOW);
        assertThat(entry.postings())
                .containsExactly(new Posting(A, inr("-500")), new Posting(B, inr("500")));
    }

    @Test
    void aMoveIsOfAPositiveAmount() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> JournalEntry.move(inr("0"), A, B, NOW));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> JournalEntry.move(inr("-1"), A, B, NOW));
    }

    @Test
    void postingsSumToZero() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> entry(new Posting(A, inr("-10")), new Posting(B, inr("10.01"))));
        assertThat(
                        entry(
                                        new Posting(A, inr("-10")),
                                        new Posting(B, inr("4")),
                                        new Posting(C, inr("6")))
                                .postings())
                .hasSize(3);
    }

    @Test
    void anEntryHasAtLeastTwoPostings() {
        assertThatIllegalArgumentException().isThrownBy(this::entry);
    }

    @Test
    void anAccountAppearsOnceInAnEntry() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> entry(new Posting(A, inr("-10")), new Posting(A, inr("10"))));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> JournalEntry.move(inr("10"), A, A, NOW));
    }

    @Test
    void aPostingIsNeverZero() {
        assertThatIllegalArgumentException().isThrownBy(() -> new Posting(A, inr("0")));
    }

    @Test
    void lockedAccountsApplyAnEntryWithoutChangingThemselves() {
        LedgerAccount clearing =
                new LedgerAccount(A, LedgerAccountKind.FUNDING_CLEARING, null, inr("-100"), NOW);
        LedgerAccount main =
                new LedgerAccount(
                        B, LedgerAccountKind.MAIN_BALANCE, UUID.randomUUID(), inr("100"), NOW);
        LockedLedgerAccounts locked =
                new LockedLedgerAccounts(List.of(clearing, main), Set.of(), Currency.INR);

        List<LedgerAccount> after = locked.apply(JournalEntry.move(inr("25.50"), A, B, NOW));

        assertThat(after)
                .extracting(LedgerAccount::balance)
                .containsExactly(inr("-125.50"), inr("125.50"));
        assertThat(locked.get(B).balance()).isEqualTo(inr("100"));
    }

    @Test
    void lockedAccountsRefuseAnEntryOnAnAccountTheyDoNotHold() {
        LedgerAccount clearing =
                new LedgerAccount(A, LedgerAccountKind.FUNDING_CLEARING, null, inr("0"), NOW);
        LockedLedgerAccounts locked =
                new LockedLedgerAccounts(List.of(clearing), Set.of(), Currency.INR);

        assertThatIllegalArgumentException()
                .isThrownBy(() -> locked.apply(JournalEntry.move(inr("1"), A, B, NOW)));
        assertThatIllegalArgumentException().isThrownBy(() -> locked.get(B));
    }

    private JournalEntry entry(Posting... postings) {
        return new JournalEntry(UUID.randomUUID(), NOW, List.of(postings));
    }

    private static Money inr(String amount) {
        return Money.parse(amount, Currency.INR);
    }
}
