package com.ticketledger.util;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.jpa.repository.JpaRepository;

import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;

/** What it means when PostgreSQL refuses a change. It decides also between two requests at the same moment. */
public final class Constraints {

    private Constraints() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /** @param constraint keeps the name unique */
    public static <T> T saveUnique(JpaRepository<T, ?> repository, T entity, String constraint) {
        try {
            return repository.saveAndFlush(entity);
        } catch (DataIntegrityViolationException e) {
            throw isRefusedBy(constraint, e) ? new ApplicationException(ErrorCode.NAME_TAKEN) : e;
        }
    }

    /** Looks into the message, because Hibernate does not name the constraint for every kind of it. */
    public static boolean isRefusedBy(String constraint, DataIntegrityViolationException failure) {
        return String.valueOf(failure.getMostSpecificCause().getMessage()).contains('"' + constraint + '"');
    }
}
