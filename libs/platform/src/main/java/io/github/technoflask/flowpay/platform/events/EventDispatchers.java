package io.github.technoflask.flowpay.platform.events;

import jakarta.validation.Validator;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** Creates {@link EventDispatcher}s. Auto-configured for services with a database. */
public class EventDispatchers {

    private final Inbox inbox;
    private final JsonMapper jsonMapper;
    private final Validator validator;
    private final TransactionTemplate transaction;

    public EventDispatchers(
            Inbox inbox,
            JsonMapper jsonMapper,
            Validator validator,
            TransactionTemplate transaction) {
        this.inbox = inbox;
        this.jsonMapper = jsonMapper;
        this.validator = validator;
        this.transaction = transaction;
    }

    public EventDispatcher.Builder builder() {
        return new EventDispatcher.Builder(inbox, jsonMapper, validator, transaction);
    }
}
