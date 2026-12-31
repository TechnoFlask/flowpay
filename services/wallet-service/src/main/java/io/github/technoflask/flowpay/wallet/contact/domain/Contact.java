package io.github.technoflask.flowpay.wallet.contact.domain;

import io.github.technoflask.flowpay.wallet.wallet.domain.Handle;

/**
 * A Handle and what one Customer calls its owner. Only they ever see the name. The Handle need not
 * exist: refusing one that doesn't would tell which ones do.
 */
public record Contact(Handle handle, ContactName name) {}
