package com.ticketledger.service.report;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class InternalTextsTest {

    @Test
    void messageOfAnExceptionStaysInTheLog() {
        assertThat(InternalTexts.withoutExceptions(
                        "No answer: org.postgresql.util.PSQLException: ERROR: relation \"refunds\"\n  Detail: x"))
                .isEqualTo("No answer: an error that stands in our log");
    }

    @Test
    void nameAtTheProviderIsHiddenWhereverItStands() {
        assertThat(InternalTexts.withoutProviderIds("Stripe could not pay out re_3Nx81: No such charge: 'ch_9'"))
                .isEqualTo("Stripe could not pay out (ID hidden): No such charge: '(ID hidden)'");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Stripe could not pay out: expired_or_canceled_card",
                "We asked for 250.00 INR and got 1.00 INR.",
                "No such payment_intent. See https://stripe.com/docs.",
                "The projector is broken. Sorry."
            })
    void ordinaryTextStaysAsItIs(String text) {
        assertThat(InternalTexts.withoutProviderIds(InternalTexts.withoutExceptions(text)))
                .isEqualTo(text);
    }
}
