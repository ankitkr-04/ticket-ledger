package com.ticketledger.service.mail;

/** What we know after handing a mail to the mail server. A reason never contains the recipient or the text. */
public sealed interface DeliveryResult {

    record Sent() implements DeliveryResult {}

    record Skipped(String reason) implements DeliveryResult {}

    /** This address will never work. */
    record AddressRefused(String reason) implements DeliveryResult {}

    record Failed(String reason) implements DeliveryResult {}

    /** No connection or no login, so no other mail would get through now either. */
    record NoServer(String reason) implements DeliveryResult {}
}
