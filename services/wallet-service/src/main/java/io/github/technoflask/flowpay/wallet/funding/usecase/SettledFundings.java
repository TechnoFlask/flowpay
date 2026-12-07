package io.github.technoflask.flowpay.wallet.funding.usecase;

import io.github.technoflask.flowpay.wallet.funding.domain.Funding;
import io.github.technoflask.flowpay.wallet.funding.persistence.FundingRepository;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** What {@link FundWallet} and {@link CancelFunding} share when a Funding leaves Pending. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class SettledFundings {

    /**
     * Writes the settled Funding. The caller holds the Funding's row lock and found it Pending, so
     * the update must apply.
     *
     * @throws IllegalStateException if the stored row left Pending anyway: the lock was not held
     */
    static void write(FundingRepository fundings, Funding settled) {
        if (!fundings.settle(settled)) {
            throw new IllegalStateException(
                    "Funding " + settled.id() + " left Pending under its own row lock");
        }
    }
}
