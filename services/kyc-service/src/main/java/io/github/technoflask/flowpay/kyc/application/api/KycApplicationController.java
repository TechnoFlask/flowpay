package io.github.technoflask.flowpay.kyc.application.api;

import io.github.technoflask.flowpay.kyc.application.api.dto.KycApplicationResponse;
import io.github.technoflask.flowpay.kyc.application.api.dto.SubmitKycApplicationRequest;
import io.github.technoflask.flowpay.kyc.application.usecase.GetCurrentKycApplication;
import io.github.technoflask.flowpay.kyc.application.usecase.SubmitKycApplication;
import io.github.technoflask.flowpay.platform.CurrentCustomerId;
import io.github.technoflask.flowpay.platform.Problems;
import jakarta.validation.Valid;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * A Customer's KYC Application (#9). There is no resource id in the paths and no authz Action:
 * every call reads or writes only the caller's own applications, found by the token's {@code sub}
 * (ADR-0009).
 */
@RestController
@RequestMapping("/v1/kyc/applications")
@RequiredArgsConstructor
class KycApplicationController {

    private final SubmitKycApplication submit;
    private final GetCurrentKycApplication current;
    private final Clock clock;

    /**
     * 201 with the new application, or a refusal problem. An invalid detail is a 422 ({@link
     * KycApiExceptionHandler}). No {@code Location}: an application has no URL of its own, and the
     * client polls {@code /current}.
     */
    @PostMapping
    ResponseEntity<?> submit(
            @CurrentCustomerId UUID customerId,
            @Valid @RequestBody SubmitKycApplicationRequest request) {
        LocalDate dateOfBirth;
        try {
            dateOfBirth = LocalDate.parse(request.dateOfBirth());
        } catch (DateTimeParseException e) {
            // Not chained or logged: the parser's message quotes the input.
            return ResponseEntity.unprocessableContent()
                    .body(
                            KycProblems.invalidField(
                                    "dateOfBirth", "must be a real date as yyyy-MM-dd"));
        }
        SubmitKycApplication.Result result =
                submit.handle(
                        new SubmitKycApplication.Command(
                                customerId, request.legalName(), dateOfBirth, request.pan()));
        return switch (result) {
            case SubmitKycApplication.Submitted(var application) ->
                    ResponseEntity.status(HttpStatus.CREATED)
                            .body(KycApplicationResponse.submitted(application));
            case SubmitKycApplication.Refused(var refusal) ->
                    KycProblems.refused(refusal, clock.instant());
        };
    }

    /** The Customer's most recent application (D7), or 404 if they have never submitted one. */
    @GetMapping("/current")
    KycApplicationResponse current(@CurrentCustomerId UUID customerId) {
        return current.handle(customerId)
                .map(KycApplicationResponse::current)
                .orElseThrow(
                        () ->
                                new ErrorResponseException(
                                        HttpStatus.NOT_FOUND, Problems.notFound(), null));
    }
}
