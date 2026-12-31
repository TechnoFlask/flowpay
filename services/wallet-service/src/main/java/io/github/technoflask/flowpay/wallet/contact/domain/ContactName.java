package io.github.technoflask.flowpay.wallet.contact.domain;

import io.github.technoflask.flowpay.wallet.shared.text.OneLine;
import java.util.Objects;

/** What a Customer calls the owner of a Handle. Often somebody's real name, so never printed. */
public record ContactName(String value) {

    /** Same rule as {@code ck_contact_name}. */
    public static final int MAX_CHARACTERS = 40;

    public ContactName {
        Objects.requireNonNull(value, "value");
        String problem = OneLine.problem(value, MAX_CHARACTERS);
        if (problem != null) {
            throw new IllegalArgumentException("A name must " + problem);
        }
    }

    @Override
    public String toString() {
        return "ContactName[***]";
    }
}
