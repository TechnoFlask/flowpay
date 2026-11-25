package io.github.technoflask.flowpay.wallet.activity.api;

import io.github.technoflask.flowpay.platform.CurrentCustomerId;
import io.github.technoflask.flowpay.wallet.activity.api.dto.ActivityCursor;
import io.github.technoflask.flowpay.wallet.activity.api.dto.ActivityResponse;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityFilter;
import io.github.technoflask.flowpay.wallet.activity.usecase.ReadActivity;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /v1/wallets/me/activity} (#38): the caller's Activity, newest first, a cursor page at
 * a time for infinite scroll. {@code me}, not an id, so there is no other Customer's Activity to
 * probe (ADR-0009, ADR-0010). Pull-to-refresh starts again without a cursor: a cursor never shows
 * what committed after its page was read.
 *
 * <p>Endpoints only; the response is {@link ActivityResponse.Page}.
 */
@RestController
@RequiredArgsConstructor
class ActivityController {

    private static final String INCLUDE_CANCELLED = "cancelled";

    private final ReadActivity readActivity;

    @GetMapping("/v1/wallets/me/activity")
    ActivityResponse.Page list(
            @CurrentCustomerId UUID customerId,
            @RequestParam(required = false) @ValidCursor @Nullable String cursor,
            @RequestParam(defaultValue = "10") @Min(1) @Max(50) int limit,
            @RequestParam(required = false) @Pattern(regexp = INCLUDE_CANCELLED)
                    @Nullable String include) {
        return ActivityResponse.Page.of(
                readActivity.page(
                        customerId, filterOf(include), ActivityCursor.positionOf(cursor), limit));
    }

    /**
     * {@code include=cancelled} adds Cancelled movements (abandoned top-ups), hidden by default
     * (S-18.11). Any other value is a validation problem, so a typo is not silently ignored. A
     * cursor stays valid across both: the order never changes, only which rows are in it.
     */
    private static ActivityFilter filterOf(@Nullable String include) {
        return include == null ? ActivityFilter.DEFAULT : ActivityFilter.WITH_CANCELLED;
    }
}
