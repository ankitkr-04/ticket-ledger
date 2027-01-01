package com.ticketledger.exception;

import org.springframework.util.ErrorHandler;

import lombok.extern.slf4j.Slf4j;

/** What a scheduled job throws ends here, and its next run comes as planned. */
@Slf4j
public class JobFailureHandler implements ErrorHandler {

    @Override
    public void handleError(Throwable failure) {
        if (NoFreeConnection.caused(failure)) {
            log.warn(
                    "A job got no connection to the database and goes on at its next run: {}",
                    NoFreeConnection.stateOfPool(failure));
        } else {
            log.error("A job failed and goes on at its next run", failure);
        }
    }
}
