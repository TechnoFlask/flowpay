package io.github.technoflask.flowpay.wallet.shared.api;

import io.github.technoflask.flowpay.wallet.shared.text.OneLine;
import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * A typed line that {@link OneLine} accepts once trimmed. Null and blank pass: add
 * {@code @NotBlank} where one is needed. Checked by Bean Validation, so a bad one is a 422 before
 * the request claims an idempotency key.
 */
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = ValidLine.Validator.class)
public @interface ValidLine {

    /** The most characters it may have. */
    int max();

    String message() default "is not a valid line";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    class Validator implements ConstraintValidator<ValidLine, String> {

        private int max;

        @Override
        public void initialize(ValidLine line) {
            max = line.max();
        }

        @Override
        public boolean isValid(String value, ConstraintValidatorContext context) {
            if (value == null || value.isBlank()) {
                return true;
            }
            String problem = OneLine.problem(value.strip(), max);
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
