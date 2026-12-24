package io.github.technoflask.flowpay.payment.topup.usecase;

import io.github.technoflask.flowpay.payment.topup.domain.TopUp;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpSaga;
import io.github.technoflask.flowpay.payment.topup.persistence.TopUpRepository;
import io.github.technoflask.flowpay.platform.Authorizer;
import io.github.technoflask.flowpay.platform.authz.Action;
import io.github.technoflask.flowpay.platform.authz.TopUpResource;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * An operator brings back a Top-up whose workflow died: failed by a bug, or terminated by hand. A
 * crash or an outage only pauses a workflow, so those need nothing.
 *
 * <p>The workflow carries on from where it stopped, with the code deployed now: an unpaid one is
 * cancelled at the end of its window, a paid one funds the Wallet, and a step that says no undoes
 * the rest as usual. Fix what killed it first, or it dies again on the same step, with a new alert.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@Slf4j
public class RecoverTopUp {

    private final TopUpRepository topUps;
    private final TopUpSaga saga;
    private final Authorizer authorizer;

    /** What the operator is told. */
    public sealed interface Result {}

    /** Its workflow runs again. The Top-up as it was: it moves on from here in the background. */
    public record Recovering(TopUp topUp) implements Result {}

    /** No such Top-up. */
    public record NotFound() implements Result {}

    /** Its workflow didn't die: it is running, it ended by itself, or none is remembered. */
    public record NotRecoverable(TopUp topUp) implements Result {}

    /**
     * @throws io.github.technoflask.flowpay.platform.authz.PolicyDeniedException if the caller
     *     isn't {@code ops}
     * @throws TopUpSaga.UnavailableException if the workflow engine can't be reached
     */
    public Result recover(UUID topUpId) {
        authorizer.enforce(Action.RECOVER_TOP_UP, new TopUpResource(topUpId));
        Optional<TopUp> found = topUps.find(topUpId);
        if (found.isEmpty()) {
            return new NotFound();
        }
        TopUp topUp = found.get();
        if (!saga.recover(topUpId)) {
            return new NotRecoverable(topUp);
        }
        log.info("Top-up {} ({}) is recovering: its workflow runs again", topUpId, topUp.state());
        return new Recovering(topUp);
    }
}
