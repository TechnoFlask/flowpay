package io.github.technoflask.flowpay.reporting.flow.api;

/** A consumed payload that moved money: all a fact takes from it. */
interface MovedMoney {

    String amount();

    String currency();
}
