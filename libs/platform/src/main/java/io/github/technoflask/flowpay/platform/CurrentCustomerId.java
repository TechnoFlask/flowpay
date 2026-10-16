package io.github.technoflask.flowpay.platform;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.security.core.annotation.AuthenticationPrincipal;

/**
 * Binds a controller parameter of type {@link java.util.UUID} to the authenticated Customer's ID,
 * the token's {@code sub} (ADR-0009). The token validator has already rejected any {@code sub} that
 * is not a UUID.
 *
 * <pre>{@code
 * @GetMapping("/wallet")
 * WalletResponse wallet(@CurrentCustomerId UUID customerId) { ... }
 * }</pre>
 */
@Target(ElementType.PARAMETER)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@AuthenticationPrincipal(expression = "T(java.util.UUID).fromString(subject)")
public @interface CurrentCustomerId {}
