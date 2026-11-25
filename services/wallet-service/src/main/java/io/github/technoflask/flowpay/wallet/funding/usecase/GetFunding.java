package io.github.technoflask.flowpay.wallet.funding.usecase;

import io.github.technoflask.flowpay.wallet.funding.domain.Funding;
import io.github.technoflask.flowpay.wallet.funding.persistence.FundingRepository;
import io.github.technoflask.flowpay.wallet.wallet.persistence.WalletRepository;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * One Funding, for its Wallet's owner only (S-18.11). Anyone else, and a Customer with no Wallet,
 * gets the answer for a Funding that does not exist: a different answer would confirm the id is
 * real and let a caller probe for other Customers' top-ups (ADR-0010).
 *
 * <p>No policy: a Funding is always its owner's own money, with nothing in it they may not see (the
 * same reason Activity shows Fundings unfiltered, I-18.7). Ownership is the whole rule.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class GetFunding {

    private final WalletRepository wallets;
    private final FundingRepository fundings;

    /**
     * @param fundingId the Funding's id, which is its top-up id
     * @return empty if there is no such Funding, or it is not in the caller's Wallet
     */
    @Transactional(readOnly = true)
    public Optional<Funding> get(UUID customerId, UUID fundingId) {
        return wallets.findByCustomer(customerId)
                .flatMap(
                        wallet ->
                                fundings.find(fundingId)
                                        .filter(funding -> funding.walletId().equals(wallet.id())));
    }
}
