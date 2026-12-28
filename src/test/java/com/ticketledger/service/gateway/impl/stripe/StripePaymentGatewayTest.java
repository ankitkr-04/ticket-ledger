package com.ticketledger.service.gateway.impl.stripe;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.ticketledger.domain.enums.ProviderPaymentState;

class StripePaymentGatewayTest {

    @Test
    void stateOf_shouldTellAPaymentThatCanStillBePaidFromOneThatCannot() {
        assertThat(StripePayments.stateOf("requires_payment_method")).isEqualTo(ProviderPaymentState.OPEN);
        assertThat(StripePayments.stateOf("requires_confirmation")).isEqualTo(ProviderPaymentState.OPEN);
        assertThat(StripePayments.stateOf("canceled")).isEqualTo(ProviderPaymentState.CLOSED);
    }

    @Test
    void stateOf_shouldMapKnownAndUnknownStates() {
        assertThat(StripePayments.stateOf("succeeded")).isEqualTo(ProviderPaymentState.PAID);
        assertThat(StripePayments.stateOf("requires_action")).isEqualTo(ProviderPaymentState.RUNNING);
        assertThat(StripePayments.stateOf("processing")).isEqualTo(ProviderPaymentState.RUNNING);
        assertThat(StripePayments.stateOf("requires_capture")).isEqualTo(ProviderPaymentState.RUNNING);
        assertThat(StripePayments.stateOf("something_else")).isEqualTo(ProviderPaymentState.RUNNING);
    }
}
