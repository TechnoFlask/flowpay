package io.github.technoflask.flowpay.wallet.transfer.api;

import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.platform.Problems;
import io.github.technoflask.flowpay.wallet.shared.api.MoneyResponse;
import io.github.technoflask.flowpay.wallet.transfer.domain.SenderDecline;
import io.github.technoflask.flowpay.wallet.transfer.domain.Transfer;
import java.util.Objects;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

/**
 * A Declined Transfer as its sender's 422 problem (ADR-0012): {@code code} is the reason as the
 * sender may see it, never the precise one, and {@code transferId} names the recorded Transfer. A
 * decline by the sender's own Limit also carries {@code limitValue}, the Limit's amount, for the
 * app to show; a recipient's Limit never appears.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class TransferDeclinedProblem {

    static ProblemDetail of(Transfer transfer, SenderDecline decline) {
        ProblemDetail problem =
                Problems.of(
                        HttpStatus.UNPROCESSABLE_CONTENT, decline.reason().code(), detail(decline));
        problem.setProperty("transferId", transfer.id());
        if (decline.limitValue() != null) {
            problem.setProperty("limitValue", MoneyResponse.of(decline.limitValue()));
        }
        return problem;
    }

    private static String detail(SenderDecline decline) {
        return switch (decline.reason()) {
            case WALLET_SENDER_NOT_OPEN -> "Your Wallet is not open, so it cannot send money.";
            case WALLET_INSUFFICIENT_MAIN_BALANCE -> "Your Main Balance is less than the amount.";
            case WALLET_TRANSFER_MAXIMUM_EXCEEDED ->
                    "A single Transfer may carry at most " + limit(decline) + ".";
            case WALLET_OUTFLOW_LIMIT_EXCEEDED ->
                    "This Transfer would take you over your Outflow Limit of "
                            + limit(decline)
                            + ".";
            case WALLET_RECIPIENT_CANNOT_RECEIVE -> "The recipient can't receive this Transfer.";
        };
    }

    /** Only for the sender's own Limit reasons, which always carry the Limit's value. */
    private static String limit(SenderDecline decline) {
        Money value = Objects.requireNonNull(decline.limitValue(), "limitValue");
        return value.toPlainString() + " " + value.currency();
    }
}
