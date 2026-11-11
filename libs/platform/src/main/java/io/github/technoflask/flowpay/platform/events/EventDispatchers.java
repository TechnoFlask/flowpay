package io.github.technoflask.flowpay.platform.events;

import io.github.technoflask.flowpay.platform.constraints.ConstraintRegistry;
import jakarta.validation.Validator;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** Creates {@link EventDispatcher}s. Auto-configured for services with a database. */
@RequiredArgsConstructor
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
    public EventDispatcher.Builder builder() {
        return new EventDispatcher.Builder(inbox, jsonMapper, validator, transaction, constraints);
    }
}
