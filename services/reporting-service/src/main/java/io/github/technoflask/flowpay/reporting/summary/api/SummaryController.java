package io.github.technoflask.flowpay.reporting.summary.api;

import io.github.technoflask.flowpay.platform.authz.Admin;
import io.github.technoflask.flowpay.reporting.summary.api.dto.SummaryResponse;
import io.github.technoflask.flowpay.reporting.summary.domain.SummaryRange;
import io.github.technoflask.flowpay.reporting.summary.usecase.ReadSummary;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /v1/admin/summary?days=N} (#69): the admin dashboard's daily totals for today and the
 * {@code N - 1} days before it, then the counts now. Only {@code admin} reaches it: the edge gate
 * guards the prefix ({@code ReportingAdmin}).
 *
 * <p>Endpoints only; the response is {@link SummaryResponse}. {@code days} outside 1 to {@value
 * SummaryRange#MAX_DAYS} is the platform's validation problem.
 */
@RestController
@RequiredArgsConstructor
class SummaryController {

    private final ReadSummary readSummary;

    @GetMapping(Admin.PATH_PREFIX + "/summary")
    SummaryResponse summary(
            @RequestParam(defaultValue = "7") @Min(1) @Max(SummaryRange.MAX_DAYS) int days) {
        return SummaryResponse.of(readSummary.read(days));
    }
}
