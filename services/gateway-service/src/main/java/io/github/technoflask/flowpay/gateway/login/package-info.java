/**
 * Browser login (ADR-0015). The browser holds a random session id in a cookie; the tokens stay in
 * the session, here. Spring Security does the work, and this package chooses how:
 *
 * <ul>
 *   <li>{@link io.github.technoflask.flowpay.gateway.login.BrowserSecurity}: the filter chain;
 *   <li>{@link io.github.technoflask.flowpay.gateway.login.KeycloakLogin}: the gateway as
 *       Keycloak's client;
 *   <li>{@link io.github.technoflask.flowpay.gateway.login.EndedLoginHandler}: what a request hears
 *       when the login behind its session is over.
 * </ul>
 */
@NullMarked
package io.github.technoflask.flowpay.gateway.login;

import org.jspecify.annotations.NullMarked;
