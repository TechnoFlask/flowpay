package io.github.technoflask.flowpay.wallet.contact.api.dto;

import io.github.technoflask.flowpay.wallet.contact.domain.Contact;
import java.util.List;

/** Every name the caller gave to a Handle: {@code {"contacts": [{"handle": …, "name": …}]}}. */
public record ContactsResponse(List<Item> contacts) {

    public record Item(String handle, String name) {}

    public static ContactsResponse of(List<Contact> contacts) {
        return new ContactsResponse(
                contacts.stream()
                        .map(it -> new Item(it.handle().value(), it.name().value()))
                        .toList());
    }
}
