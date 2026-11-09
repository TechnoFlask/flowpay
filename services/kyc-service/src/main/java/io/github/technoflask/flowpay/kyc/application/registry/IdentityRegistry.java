package io.github.technoflask.flowpay.kyc.application.registry;

import io.github.technoflask.flowpay.kyc.application.domain.IdentityDetails;

/**
 * The external authority that confirms identity details (ADR-0005: an interface because a real
 * registry would be a second implementation). In FlowPay it is simulated and trusted.
 *
 * <p>Three kinds of result, kept apart on purpose:
 *
 * <ul>
 *   <li>An answer, {@link RegistryAnswer}: the registry worked. A denial is an answer, not an
 *       error, and asking again gives the same one.
 *   <li>A transient failure, {@link IdentityRegistryUnavailableException}: a timeout or an outage.
 *       It may succeed on a retry, and it never becomes Rejected.
 *   <li>A permanent failure (an answer we don't recognise) is the adapter's to report as
 *       non-retryable; the simulator has none.
 * </ul>
 *
 * <p>The check is a read-only question, so asking twice (on a redelivered event) is harmless.
 */
public interface IdentityRegistry {

    /**
     * @throws IdentityRegistryUnavailableException if the registry could not answer this time
     */
    RegistryAnswer check(IdentityDetails details);
}
