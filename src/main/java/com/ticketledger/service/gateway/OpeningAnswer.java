package com.ticketledger.service.gateway;

/** What we know after asking the payment provider to open a payment. */
public sealed interface OpeningAnswer {

    /** @param clientSecret lets the customer pay. Goes to the customer only, never into a table or the log. */
    record Opened(String providerTransactionId, String clientSecret) implements OpeningAnswer {

        @Override
        public String toString() {
            return "Opened[providerTransactionId=" + providerTransactionId + "]";
        }
    }

    /** A clear no, which a repeat would not change. */
    record Refused(String reason) implements OpeningAnswer {}

    /** No answer, or one that proves nothing. The payment may exist. */
    record Unclear(String reason) implements OpeningAnswer {}
}
