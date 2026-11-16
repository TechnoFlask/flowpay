package io.github.technoflask.flowpay.wallet.ledger.domain;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.platform.ids.UuidV7;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * One atomic, immutable movement of money: Postings in one currency that sum to zero, at most one
 * per Ledger Account. It knows nothing of Transfers, Funding or Pots; the business record that
 * caused it points to it (S-11.3).
 *
 * <p>The constructor holds the rules of {@code trg_posting_balanced} and {@code
 * trg_journal_entry_has_postings}, so an unbalanced entry fails here, not at commit.
 */
public record JournalEntry(UUID id, Instant postedAt, List<Posting> postings) {

    public JournalEntry {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(postedAt, "postedAt");
        postings = List.copyOf(postings);
        // Non-zero amounts that sum to zero need at least two.
        if (postings.size() < 2) {
            throw new IllegalArgumentException("A Journal Entry has at least two Postings");
        }
        Currency currency = postings.getFirst().amount().currency();
        Money sum = Money.zero(currency);
        Set<UUID> accounts = new HashSet<>();
        for (Posting posting : postings) {
            if (posting.amount().currency() != currency) {
                throw new IllegalArgumentException(
                        "A Journal Entry's Postings are all in one currency");
            }
            // pk_posting
            if (!accounts.add(posting.ledgerAccountId())) {
                throw new IllegalArgumentException(
                        "A Journal Entry has at most one Posting per Ledger Account");
            }
            sum = sum.plus(posting.amount());
        }
        if (!sum.isZero()) {
            throw new IllegalArgumentException(
                    "A Journal Entry's Postings sum to zero, not " + sum);
        }
    }

    /**
     * A new Journal Entry moving {@code amount} from one Ledger Account to another; it has its
     * identity before it is posted (ADR-0005).
     *
     * @param amount positive
     */
    public static JournalEntry move(Money amount, UUID from, UUID to, Instant postedAt) {
        if (!amount.isPositive()) {
            throw new IllegalArgumentException("The amount moved is positive, not " + amount);
        }
        return new JournalEntry(
                UuidV7.generate(),
                postedAt,
                List.of(new Posting(from, amount.negate()), new Posting(to, amount)));
    }

    public Currency currency() {
        return postings.getFirst().amount().currency();
    }
}
