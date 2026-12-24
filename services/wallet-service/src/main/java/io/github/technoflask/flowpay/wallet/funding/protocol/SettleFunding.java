package io.github.technoflask.flowpay.wallet.funding.protocol;

import io.github.technoflask.flowpay.wallet.funding.domain.Funding;
import io.github.technoflask.flowpay.wallet.funding.persistence.FundingRepository;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The last step of the settle protocol every Funding use case follows: lock the Funding row ({@link
 * FundingRepository#lock}), find it Pending, then write its outcome here. Fund Wallet and Cancel
 * Funding both end with it.
 */
@Component
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class SettleFunding {

    private final FundingRepository fundings;

    /**
     * Writes the settled Funding. The caller holds the Funding's row lock and found it Pending, so
     * the update must apply.
     *
     * @throws IllegalStateException if the stored row left Pending anyway: the lock was not held
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void settle(Funding settled) {
        if (!fundings.settle(settled)) {
            throw new IllegalStateException(
                    "Funding " + settled.id() + " left Pending under its own row lock");
        }
    }
}
