package com.ticketledger.support;

import java.time.Duration;

import com.ticketledger.config.MailDeliveryProperties;
import com.ticketledger.config.MailDeliveryProperties.Cleanup;
import com.ticketledger.config.MailDeliveryProperties.Delivery;
import com.ticketledger.config.MailDeliveryProperties.Local;
import com.ticketledger.config.MailDeliveryProperties.Real;

/** Settings for a test that needs no application. */
public final class MailSettings {

    private static final Duration ANY = Duration.ofMinutes(5);

    private MailSettings() {}

    /** Both servers are the same one on this computer, so nothing leaves it whatever is chosen. */
    public static MailDeliveryProperties of(Delivery delivery, int port, Duration timeout, Duration timeBudget) {
        return new MailDeliveryProperties(
                delivery,
                "Tickets <tickets@cinema.invalid>",
                "help@cinema.invalid",
                new Local("localhost", port),
                new Real("localhost", String.valueOf(port), "user", "password"),
                timeout,
                timeout,
                timeout,
                ANY,
                50,
                timeBudget,
                ANY,
                ANY,
                ANY,
                ANY,
                ANY,
                100,
                80,
                60,
                ANY,
                ANY,
                new Cleanup(ANY, ANY, ANY, ANY, ANY, ANY));
    }
}
