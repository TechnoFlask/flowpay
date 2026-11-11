package io.github.technoflask.flowpay.wallet.funding.api;

import io.github.technoflask.flowpay.platform.CurrentCustomerId;
import io.github.technoflask.flowpay.platform.Problems;
import io.github.technoflask.flowpay.platform.idempotency.Idempotent;
import io.github.technoflask.flowpay.wallet.funding.domain.Funding;
import io.github.technoflask.flowpay.wallet.funding.usecase.FundWallet;
import io.github.technoflask.flowpay.wallet.funding.usecase.WalletNotFoundException;
import io.github.technoflask.flowpay.wallet.ledger.domain.Currency;
import io.github.technoflask.flowpay.wallet.ledger.domain.Money;
import io.github.technoflask.flowpay.wallet.wallet.api.MoneyResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.annotation.JsonDeserialize;
import tools.jackson.databind.deser.std.StdDeserializer;

/**
 * Funds the caller's own Wallet from nowhere, for development (#35): M2 has no payment gateway, and
 * every Wallet starts empty. It is a trigger only; {@link FundWallet} does the work, and M3's
 * payment-service confirmation will call the same use case.
 *
 * <p>The bean exists only under the {@code dev} profile, so everywhere else the path is a plain
 * 404, the same as any path that does not exist. Under {@code /v1/dev}, so a gateway can also
 * refuse the whole prefix outside development.
 *
 * <p>Idempotent (S-11.10): a retry with the same {@code Idempotency-Key} replays the first answer,
 * Completed or Declined, without funding twice.
 */
@Profile("dev")
@RestController
@RequestMapping("/v1/dev/wallets/me/fundings")
@RequiredArgsConstructor
class DevFundingController {

    /**
     * A positive amount with at most two decimals (INR, the only currency) and at most twelve
     * integer digits, without leading zeros or an exponent: {@code "500"}, {@code "0.50"}, {@code
     * "1500.75"}. A currency with another scale would need this to follow the currency.
     */
    static final String AMOUNT = "^(?!0+(?:\\.0+)?$)(?:0|[1-9][0-9]{0,11})(?:\\.[0-9]{1,2})?$";

    private final FundWallet fundWallet;

    /**
     * @param amount a decimal string, never a JSON number (ADR-0004)
     * @param currency ISO 4217; only {@code INR} for now
     */
    record FundingRequest(
            @NotNull
                    @JsonDeserialize(using = JsonStringOnly.class)
                    @Pattern(
                            regexp = AMOUNT,
                            message =
                                    "must be a positive decimal string with at most 2 decimals"
                                            + " and 12 digits before the point, no leading"
                                            + " zeros")
                    String amount,
            @NotNull @Pattern(regexp = "^INR$", message = "must be INR") String currency) {}

    /**
     * Refuses a JSON number where an amount string belongs (ADR-0004): Jackson would otherwise
     * coerce {@code 100.5} into {@code "100.5"}, and clients would come to rely on it. Refused as
     * unreadable, a 400, before validation.
     */
    static final class JsonStringOnly extends StdDeserializer<String> {

        JsonStringOnly() {
            super(String.class);
        }

        @Override
        public String deserialize(JsonParser parser, DeserializationContext context) {
            if (parser.currentToken() != JsonToken.VALUE_STRING) {
                return (String) context.handleUnexpectedToken(String.class, parser);
            }
            return parser.getString();
        }
    }

    /** {@code status} is always {@code COMPLETED}: a Declined Funding is a 422 problem. */
    record FundingResponse(UUID id, String status, MoneyResponse amount, Instant createdAt) {

        static FundingResponse of(Funding funding) {
            return new FundingResponse(
                    funding.id(),
                    funding.status().name(),
                    MoneyResponse.of(funding.amount()),
                    funding.createdAt());
        }
    }

    /**
     * 201 with the Funding when Completed. A Declined Funding is committed and answered with a 422
     * problem whose {@code code} is the reason ({@code WALLET_NOT_OPEN}; {@code
     * BALANCE_CAP_EXCEEDED} from #37) and whose {@code fundingId} names the recorded Funding. No
     * {@code Location}: a Funding has no resource of its own; it appears in Activity (#38).
     */
    @Idempotent
    @PostMapping
    ResponseEntity<?> fund(
            @CurrentCustomerId UUID customerId, @Valid @RequestBody FundingRequest request) {
        Money amount = Money.parse(request.amount(), Currency.valueOf(request.currency()));
        return switch (fundWallet.fund(customerId, amount)) {
            case FundWallet.Completed completed ->
                    ResponseEntity.status(HttpStatus.CREATED)
                            .body(FundingResponse.of(completed.funding()));
            case FundWallet.Declined declined -> {
                Funding funding = declined.funding();
                ProblemDetail problem =
                        Problems.of(
                                HttpStatus.UNPROCESSABLE_CONTENT,
                                funding.declineReason().name(),
                                detail(funding));
                problem.setProperty("fundingId", funding.id());
                yield ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT).body(problem);
            }
        };
    }

    /** Thrown, so it rolls back and is not stored: a retry once the Wallet exists funds it. */
    @ExceptionHandler(WalletNotFoundException.class)
    ResponseEntity<ProblemDetail> noWallet() {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Problems.notFound());
    }

    private static String detail(Funding funding) {
        return switch (funding.declineReason()) {
            case WALLET_NOT_OPEN -> "Your Wallet is not open, so money cannot be added to it.";
            case BALANCE_CAP_EXCEEDED ->
                    "Your Wallet would hold more than its Balance Cap of "
                            + funding.limitValue().toPlainString()
                            + " "
                            + funding.limitValue().currency()
                            + ".";
        };
    }
}
