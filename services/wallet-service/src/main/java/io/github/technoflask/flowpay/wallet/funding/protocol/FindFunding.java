package io.github.technoflask.flowpay.wallet.funding.protocol;

import io.github.technoflask.flowpay.wallet.funding.domain.Funding;
import io.github.technoflask.flowpay.wallet.funding.persistence.FundingRepository;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** How the other features read a Funding: dispute holds find the disputed top-up's. */
@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class FindFunding {

    private final FundingRepository fundings;

    /** The Funding with this id (a top-up id), as committed; no lock. */
    public Optional<Funding> byId(UUID topUpId) {
        return fundings.find(topUpId);
    }
}
