package com.ticketledger.service.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.ticketledger.config.properties.PaymentProperties;
import com.ticketledger.domain.enums.PaymentProvider;

class PaymentGatewaysTest {

    private static final Duration ANY = Duration.ofMinutes(1);

    private final PaymentGateway stripe = mock(PaymentGateway.class);

    @Test
    void paymentIsServedByItsOwnProvider() {
        PaymentGateway other = mock(PaymentGateway.class);
        var gateways = new PaymentGateways(Map.of("STRIPE", stripe, "PAYPAL", other), newPaymentsGoTo("PAYPAL"));

        assertThat(gateways.of(PaymentProvider.STRIPE)).isSameAs(stripe);
        assertThat(gateways.of(PaymentProvider.PAYPAL)).isSameAs(other);
    }

    @Test
    void settingThatNamesAProviderWithoutAGatewayStopsTheStart() {
        assertThatThrownBy(() -> new PaymentGateways(Map.of("STRIPE", stripe), newPaymentsGoTo("PAYPAL")))
                .hasMessageContaining("PAYPAL");
    }

    private static PaymentProperties newPaymentsGoTo(String provider) {
        return new PaymentProperties(
                PaymentProvider.valueOf(provider),
                BigDecimal.ONE,
                BigDecimal.TEN,
                new PaymentProperties.FollowUp(ANY, 1, ANY, ANY, ANY, ANY, ANY));
    }
}
