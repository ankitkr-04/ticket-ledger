package com.ticketledger.service.refund;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.SQLTransientConnectionException;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.CannotCreateTransactionException;

import com.ticketledger.service.gateway.PaymentGateways;

class RefundProcessorTest {

    private static final UUID REFUND = UUID.randomUUID();

    private final RefundLedger ledger = mock();
    private final RefundProcessor processor = new RefundProcessor(ledger, mock(PaymentGateways.class));

    /** Otherwise a job would wait for a connection twice for each of its refunds. */
    @Test
    void withoutAConnectionTheJobIsStopped() {
        var noConnection = new CannotCreateTransactionException(
                "No transaction", new SQLTransientConnectionException("Connection is not available"));
        when(ledger.claim(REFUND)).thenThrow(noConnection);

        assertThatThrownBy(() -> processor.process(REFUND)).isSameAs(noConnection);

        verify(ledger, never()).recordOwnFailure(any(), any());
    }

    @Test
    void anyOtherFailureConcernsOnlyThisRefund() {
        when(ledger.claim(REFUND)).thenThrow(new IllegalStateException("broken row"));

        assertThatCode(() -> processor.process(REFUND)).doesNotThrowAnyException();

        verify(ledger).recordOwnFailure(eq(REFUND), any());
    }
}
