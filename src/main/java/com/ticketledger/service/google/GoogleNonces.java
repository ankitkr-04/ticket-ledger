package com.ticketledger.service.google;

import java.sql.Timestamp;
import java.time.Instant;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import com.ticketledger.config.properties.GoogleProperties;
import com.ticketledger.util.CryptoUtil;

import lombok.RequiredArgsConstructor;

/** Ties a token of Google to a login that began here, so that a stolen token opens nothing. Each statement is one step. */
@Component
@RequiredArgsConstructor
class GoogleNonces {

    private final JdbcClient jdbc;
    private final GoogleProperties properties;

    String create() {
        String nonce = CryptoUtil.generateOpaqueToken();
        jdbc.sql("INSERT INTO google_nonces (nonce_hash, expires_at) VALUES (:hash, :end)")
                .param("hash", CryptoUtil.sha256(nonce))
                .param("end", Timestamp.from(Instant.now().plus(properties.nonceLifetime())))
                .update();
        return nonce;
    }

    /** @return whether it was open. Of two that come at the same moment, one waits for the other and finds nothing. */
    boolean use(String nonce) {
        return jdbc.sql("DELETE FROM google_nonces WHERE nonce_hash = :hash AND expires_at > :now")
                        .param("hash", CryptoUtil.sha256(nonce))
                        .param("now", Timestamp.from(Instant.now()))
                        .update()
                == 1;
    }

    /** May run twice at the same time. */
    int deleteOld() {
        return jdbc.sql("DELETE FROM google_nonces WHERE expires_at <= :now")
                .param("now", Timestamp.from(Instant.now()))
                .update();
    }
}
