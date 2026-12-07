package io.github.technoflask.flowpay.wallet.activity.api;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.jspecify.annotations.Nullable;

/**
 * A cursor a previous Activity page handed out (null means the first page). Checked by Bean
 * Validation, so a bad one is the platform's 422 {@code VALIDATION_FAILED} naming the {@code
 * cursor} parameter, like every other bad parameter.
 */
@Target(ElementType.PARAMETER)
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = ValidCursor.Validator.class)
@interface ValidCursor {

    String message() default "must be a nextCursor from a previous page";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    class Validator implements ConstraintValidator<ValidCursor, String> {

        /** Bean Validation passes null for a missing parameter: the first page. */
        @Override
        public boolean isValid(@Nullable String value, ConstraintValidatorContext context) {
            return value == null || ActivityCursor.decode(value).isPresent();
        }
    }
}
