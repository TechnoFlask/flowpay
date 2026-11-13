package io.github.technoflask.flowpay.wallet.activity.api;

import io.github.technoflask.flowpay.platform.CurrentCustomerId;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityPosition;
import io.github.technoflask.flowpay.wallet.activity.usecase.ReadActivity;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /v1/wallets/me/activity} (#38): the caller's Activity, newest first, a cursor page at
 * a time for infinite scroll. {@code me}, not an id, so there is no other Customer's Activity to
 * probe (ADR-0009, ADR-0010).
 *
 * <p>Endpoints only; the response is {@link ActivityResponse.Page}.
 */
@RestController
@RequiredArgsConstructor
class ActivityController {

    private final ReadActivity readActivity;

    @GetMapping("/v1/wallets/me/activity")
    ActivityResponse.Page list(
            @CurrentCustomerId UUID customerId,
            @RequestParam(required = false) @ValidCursor String cursor,
            @RequestParam(defaultValue = "10") @Min(1) @Max(50) int limit) {
        ActivityPosition before =
                cursor == null ? null : ActivityPosition.fromCursor(cursor).orElseThrow();
        return ActivityResponse.Page.of(readActivity.page(customerId, before, limit));
    }
}
