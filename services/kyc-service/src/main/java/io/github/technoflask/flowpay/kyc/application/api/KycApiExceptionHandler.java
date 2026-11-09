package io.github.technoflask.flowpay.kyc.application.api;

import io.github.technoflask.flowpay.kyc.application.domain.InvalidIdentityDetailException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Turns the domain's rule failures into 422s. Ordered before the platform's catch-all handler,
 * which would otherwise answer them with a 500.
 */
@RestControllerAdvice(basePackageClasses = KycApiExceptionHandler.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
class KycApiExceptionHandler {

    /** Not logged: a Customer's typo is not an error of the service. */
    @ExceptionHandler(InvalidIdentityDetailException.class)
    ResponseEntity<ProblemDetail> invalidIdentityDetail(InvalidIdentityDetailException ex) {
        return ResponseEntity.unprocessableContent()
                .body(KycProblems.invalidField(ex.field(), ex.rule()));
    }
}
