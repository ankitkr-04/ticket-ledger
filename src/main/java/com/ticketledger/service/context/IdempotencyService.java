package com.ticketledger.service.context;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.config.properties.BookingProperties;
import com.ticketledger.domain.entity.IdempotencyKey;
import com.ticketledger.domain.repository.IdempotencyKeyRepository;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;

import lombok.RequiredArgsConstructor;
import tools.jackson.databind.JsonNode;

/** Joins the transaction of the caller, so that the key and what it did are saved together or not at all. */
@Service
@RequiredArgsConstructor
public class IdempotencyService {

    private final IdempotencyKeyRepository repository;
    private final BookingProperties bookingProperties;

    /**
     * @return true if the caller has to do the work, false if a response is already stored
     * @throws ApplicationException if the key belongs to a different request
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean lock(UUID key, UUID userId, String requestHash) {
        Instant expiresAt = Instant.now().plus(bookingProperties.idempotencyKeyTtl());
        while (repository.insertIfAbsent(key, userId, requestHash, expiresAt) == 0) {
            Optional<IdempotencyKey> stored = repository.findById(key);
            // Empty: the key was so old that the job has deleted it a moment ago, so this request is the first one.
            if (stored.isPresent()) {
                if (!requestHash.equals(stored.get().getRequestHash())) {
                    throw new ApplicationException(ErrorCode.IDEMPOTENCY_CONFLICT);
                }
                return false;
            }
        }
        return true;
    }

    public Optional<IdempotencyKey> findKey(UUID key) {
        return repository.findById(key);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void saveResponse(UUID key, int status, JsonNode body) {
        IdempotencyKey stored = repository.findById(key).orElseThrow();
        stored.setResponseStatus(status);
        stored.setResponseBody(body);
    }
}
