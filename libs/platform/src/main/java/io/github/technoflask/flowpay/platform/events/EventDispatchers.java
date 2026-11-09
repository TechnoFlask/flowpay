package io.github.technoflask.flowpay.platform.events;

import io.github.technoflask.flowpay.platform.constraints.ConstraintRegistry;
import jakarta.validation.Validator;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** Creates {@link EventDispatcher}s. Auto-configured for services with a database. */
public class EventDispatchers {

    private final Inbox inbox;
    private final JsonMapper jsonMapper;
    private final Validator validator;
    private final TransactionTemplate transaction;
    private final ConstraintRegistry constraints;

    /**
     * @param constraints the service's ADR-0007 categories, which decide whether a constraint
     *     violation in a handler is retried
     */
    public EventDispatchers(
            Inbox inbox,
            JsonMapper jsonMapper,
            Validator validator,
            TransactionTemplate transaction,
            ConstraintRegistry constraints) {
        this.inbox = inbox;
        this.jsonMapper = jsonMapper;
        this.validator = validator;
        this.transaction = transaction;
        this.constraints = constraints;
    }

    public EventDispatcher.Builder builder() {
        return new EventDispatcher.Builder(inbox, jsonMapper, validator, transaction, constraints);
    }
}
