package io.github.technoflask.flowpay.wallet.transfer.api.dto;

import io.github.technoflask.flowpay.wallet.transfer.domain.TransferNote;
import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * A sender's note that {@link TransferNote} accepts (null or blank means none). Checked by Bean
 * Validation, so a bad note is a 422 before the request claims its idempotency key, and the rule
 * stays the domain's: characters are code points, which {@code @Size} would miscount.
 */
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = ValidNote.Validator.class)
@interface ValidNote {

    String message() default "is not a valid note";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    class Validator implements ConstraintValidator<ValidNote, String> {

        @Override
        public boolean isValid(String value, ConstraintValidatorContext context) {
            String problem = TransferNote.problemWithInput(value);
            if (problem == null) {
                return true;
            }
            context.disableDefaultConstraintViolation();
            context.buildConstraintViolationWithTemplate("must " + problem)
                    .addConstraintViolation();
            return false;
        }
    }
}
