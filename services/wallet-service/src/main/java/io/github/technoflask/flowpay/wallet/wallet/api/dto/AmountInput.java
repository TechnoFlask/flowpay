package io.github.technoflask.flowpay.wallet.wallet.api.dto;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.deser.std.StdDeserializer;

/**
 * How wallet's API takes an amount from a client (ADR-0004), shared by every request that moves
 * money: a decimal string, validated by {@link #PATTERN}, and refused as a JSON number by {@link
 * JsonStringOnly}.
 */
public final class AmountInput {

    /**
     * A positive amount with at most two decimals (INR, the only currency) and at most twelve
     * integer digits, without leading zeros or an exponent: {@code "500"}, {@code "0.50"}, {@code
     * "1500.75"}. A currency with another scale would need this to follow the currency.
     */
    public static final String PATTERN =
            "^(?!0+(?:\\.0+)?$)(?:0|[1-9][0-9]{0,11})(?:\\.[0-9]{1,2})?$";

    public static final String MESSAGE =
            "must be a positive decimal string with at most 2 decimals and 12 digits before the"
                    + " point, no leading zeros";

    /** The only currency for now. */
    public static final String CURRENCY_PATTERN = "^INR$";

    private AmountInput() {}

    /**
     * Refuses a JSON number where an amount string belongs: Jackson would otherwise coerce {@code
     * 100.5} into {@code "100.5"}, and clients would come to rely on it. Refused as unreadable, a
     * 400, before validation.
     */
    public static final class JsonStringOnly extends StdDeserializer<String> {

        public JsonStringOnly() {
            super(String.class);
        }

        @Override
        public String deserialize(JsonParser parser, DeserializationContext context) {
            if (parser.currentToken() != JsonToken.VALUE_STRING) {
                return (String) context.handleUnexpectedToken(String.class, parser);
            }
            return parser.getString();
        }
    }
}
