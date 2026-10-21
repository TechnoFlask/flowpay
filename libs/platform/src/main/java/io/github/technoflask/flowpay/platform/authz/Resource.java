package io.github.technoflask.flowpay.platform.authz;

/**
 * The attributes of a resource that its policies read: owner and access-gating status flags, never
 * amounts or state-machine state (ADR-0010). One record per resource type, loaded in the same
 * transaction as the operation, after its rows are locked.
 */
public interface Resource {}
