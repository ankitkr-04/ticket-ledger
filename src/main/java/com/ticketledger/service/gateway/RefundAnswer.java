package com.ticketledger.service.gateway;

/** What we know after asking the payment provider for a refund. */
public sealed interface RefundAnswer {

    /** The provider has it. Its status says whether the customer has the money. */
    record Accepted(ProviderRefund refund) implements RefundAnswer {}

    /** A clear no: nothing was paid. */
    record Refused(String reason) implements RefundAnswer {}

    /** No answer, or one that proves nothing. The money may be on its way. */
    record Unclear(String reason) implements RefundAnswer {}
}
