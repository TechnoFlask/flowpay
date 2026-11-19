package io.github.technoflask.flowpay.platform.constraints;

import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * A service's constraints by name, each in its ADR-0007 category. A service declares one as a bean;
 * the platform's exception handler answers the violations that reach it from there. Unregistered
 * constraints are {@link ConstraintCategory#INVARIANT_BREACH}, so a new, unmapped constraint fails
 * loudly.
 */
public final class ConstraintRegistry {

    /** ADR-0007's prefixes, so a Postgres default name such as {@code t_pkey} is caught here. */
    private static final Pattern NAME = Pattern.compile("(pk|uq|ck|fk|trg)_[a-z0-9_]+");

    private static final ConstraintRegistry EMPTY = new ConstraintRegistry(Map.of());

    private final Map<String, ConstraintCategory> categories;

    private ConstraintRegistry(Map<String, ConstraintCategory> categories) {
        this.categories = categories;
    }

    public static ConstraintRegistry of(Map<String, ConstraintCategory> categories) {
        categories.forEach(
                (name, category) -> {
                    if (!NAME.matcher(name).matches()) {
                        throw new IllegalArgumentException(
                                "Constraint name must start with pk_, uq_, ck_, fk_ or trg_: "
                                        + name);
                    }
                    Objects.requireNonNull(category, name);
                });
        return new ConstraintRegistry(Map.copyOf(categories));
    }

    public static ConstraintRegistry empty() {
        return EMPTY;
    }

    /**
     * @param constraint null when Postgres names none (a NOT NULL violation names the column)
     */
    public ConstraintCategory categoryOf(@Nullable String constraint) {
        if (constraint == null) {
            return ConstraintCategory.INVARIANT_BREACH;
        }
        return categories.getOrDefault(constraint, ConstraintCategory.INVARIANT_BREACH);
    }
}
