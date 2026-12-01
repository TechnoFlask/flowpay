package io.github.technoflask.flowpay.platform.authz;

/**
 * The admin summary, as its policy sees it: totals over everyone, so it has no owner and no id, and
 * the policy is a role gate.
 */
public record SummaryResource() implements Resource {}
