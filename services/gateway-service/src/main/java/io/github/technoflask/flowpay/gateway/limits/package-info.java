/**
 * How many requests a caller may send: counted per Customer once they are logged in, and per
 * network address before that. Over the limit is a 429.
 */
@NullMarked
package io.github.technoflask.flowpay.gateway.limits;

import org.jspecify.annotations.NullMarked;
