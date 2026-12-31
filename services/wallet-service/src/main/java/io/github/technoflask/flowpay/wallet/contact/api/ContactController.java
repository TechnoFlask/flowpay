package io.github.technoflask.flowpay.wallet.contact.api;

import io.github.technoflask.flowpay.platform.CurrentCustomerId;
import io.github.technoflask.flowpay.wallet.contact.api.dto.ContactNameRequest;
import io.github.technoflask.flowpay.wallet.contact.api.dto.ContactsResponse;
import io.github.technoflask.flowpay.wallet.contact.domain.Contact;
import io.github.technoflask.flowpay.wallet.contact.usecase.ForgetHandle;
import io.github.technoflask.flowpay.wallet.contact.usecase.NameHandle;
import io.github.technoflask.flowpay.wallet.contact.usecase.ReadContacts;
import io.github.technoflask.flowpay.wallet.wallet.domain.Handle;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The caller's own names for Handles. Both writes can be repeated safely without an idempotency
 * key. A Handle that doesn't exist is answered like any other.
 *
 * <p>Endpoints only; problems are answered by {@link ContactExceptionHandler}.
 */
@RestController
@RequestMapping("/v1/wallets/me/contacts")
@RequiredArgsConstructor
class ContactController {

    private final ReadContacts readContacts;
    private final NameHandle nameHandle;
    private final ForgetHandle forgetHandle;

    @GetMapping
    ContactsResponse all(@CurrentCustomerId UUID customerId) {
        return ContactsResponse.of(readContacts.of(customerId));
    }

    @PutMapping("/{handle}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void name(
            @CurrentCustomerId UUID customerId,
            @PathVariable @Pattern(regexp = Handle.FORMAT_REGEX) String handle,
            @Valid @RequestBody ContactNameRequest request) {
        nameHandle.name(customerId, new Contact(new Handle(handle), request.contactName()));
    }

    @DeleteMapping("/{handle}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void forget(
            @CurrentCustomerId UUID customerId,
            @PathVariable @Pattern(regexp = Handle.FORMAT_REGEX) String handle) {
        forgetHandle.forget(customerId, new Handle(handle));
    }
}
