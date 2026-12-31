package io.github.technoflask.flowpay.wallet.contact.api.dto;

import io.github.technoflask.flowpay.wallet.contact.domain.ContactName;
import io.github.technoflask.flowpay.wallet.shared.api.ValidLine;
import jakarta.validation.constraints.NotBlank;

/**
 * @param name what the caller calls the Handle's owner: one line, at most 40 characters
 */
public record ContactNameRequest(
        @NotBlank @ValidLine(max = ContactName.MAX_CHARACTERS) String name) {

    public ContactName contactName() {
        return new ContactName(name.strip());
    }
}
