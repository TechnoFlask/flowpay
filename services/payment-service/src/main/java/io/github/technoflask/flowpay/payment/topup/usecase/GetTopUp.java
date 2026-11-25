package io.github.technoflask.flowpay.payment.topup.usecase;

import io.github.technoflask.flowpay.payment.topup.domain.TopUp;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpSaga;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpState;
import io.github.technoflask.flowpay.payment.topup.persistence.TopUpRepository;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/**
 * One Top-up, for its owner only (S-19.8): anyone else gets the answer for a Top-up that does not
 * exist, so the id can't be probed (ADR-0010). The state comes from the row; the {@code
 * client_secret} from the workflow, and only while the Top-up awaits payment: it is never stored.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class GetTopUp {

    private final TopUpRepository topUps;
    private final TopUpSaga saga;

    /**
     * @param clientSecret set only while awaiting payment
     */
    public record View(TopUp topUp, @Nullable String clientSecret) {}

    /**
     * @return empty if there is no such Top-up, or it is not the caller's
     */
    public Optional<View> get(UUID customerId, UUID topUpId) {
        return topUps.find(topUpId)
                .filter(topUp -> topUp.customerId().equals(customerId))
                .map(topUp -> new View(topUp, secretOf(topUp)));
    }

    private @Nullable String secretOf(TopUp topUp) {
        return topUp.state() == TopUpState.AWAITING_PAYMENT ? saga.clientSecret(topUp.id()) : null;
    }
}
