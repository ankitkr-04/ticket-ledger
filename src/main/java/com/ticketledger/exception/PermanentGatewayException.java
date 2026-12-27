package com.ticketledger.exception;

/** The payment provider refused, and asking again would not help. */
public class PermanentGatewayException extends ApplicationException {

    public PermanentGatewayException(String internalDetail, Throwable cause) {
        super(ErrorCode.PAYMENT_GATEWAY_PERMANENT_ERROR, internalDetail, cause);
    }
}
