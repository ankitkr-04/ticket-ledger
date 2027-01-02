package com.ticketledger.support;

import java.time.Duration;

import com.ticketledger.config.properties.MailDeliveryProperties;
import com.ticketledger.config.properties.MailDeliveryProperties.Cleanup;
import com.ticketledger.config.properties.MailDeliveryProperties.Delivery;
import com.ticketledger.config.properties.MailDeliveryProperties.Local;
import com.ticketledger.config.properties.MailDeliveryProperties.Real;

/** Settings for a test that needs no application. */
public final class MailSettings {

    private static final Duration ANY = Duration.ofMinutes(5);

    private MailSettings() {}

    /** Both servers are the same one on this computer, so nothing leaves it whatever is chosen. */
    public static MailDeliveryProperties of(Delivery delivery, int port, Duration timeout, Duration timeBudget) {
        return withRoomForCodes(delivery, port, timeout, timeBudget, 0, 0);
    }

    public static MailDeliveryProperties withRoomForCodes(
            Delivery delivery,
            int port,
            Duration timeout,
            Duration timeBudget,
            int reservedForCodes,
            int reservedForNewPeople) {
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
                reservedForCodes,
                reservedForNewPeople,
                ANY,
                ANY,
                new Cleanup(ANY, ANY, ANY, ANY, ANY, ANY));
    }
}
