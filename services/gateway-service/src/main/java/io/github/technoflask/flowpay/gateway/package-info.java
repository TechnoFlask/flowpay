/**
 * gateway-service: the one address clients call (ADR-0015). It sends each path to the service that
 * owns it and knows nothing about Transfers, Wallets or any other domain rule.
 */
@NullMarked
package io.github.technoflask.flowpay.gateway;

import org.jspecify.annotations.NullMarked;
