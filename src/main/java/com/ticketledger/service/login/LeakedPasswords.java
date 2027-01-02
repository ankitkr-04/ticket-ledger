package com.ticketledger.service.login;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.springframework.stereotype.Service;

import com.ticketledger.config.properties.LoginProperties;

import lombok.extern.slf4j.Slf4j;

/**
 * Asks Have I Been Pwned whether a password is on a public list of leaked ones. It gets only the first five characters
 * of the hash, which fit to hundreds of passwords.
 *
 * <p>Not Spring's {@code HaveIBeenPwnedRestApiPasswordChecker}: as a bean it would also lock users with an old
 * password out at the login, and it writes those five characters into the log when the service is down.
 */
@Service
@Slf4j
public class LeakedPasswords {

    private static final int PREFIX_LENGTH = 5;

    private final HttpClient http = HttpClient.newHttpClient();
    private final LoginProperties.LeakedPasswords properties;

    public LeakedPasswords(LoginProperties properties) {
        this.properties = properties.leakedPasswords();
    }

    public enum Finding {
        LEAKED,
        NOT_LISTED,
        /** Switched off, or the service did not answer. */
        UNKNOWN
    }

    public boolean isEnabled() {
        return properties.enabled();
    }

    /**
     * Never call it inside a transaction, because it waits for the internet.
     *
     * @return false also if the service does not answer: nobody should be unable to register because of it
     */
    public boolean contains(String password) {
        return look(password) == Finding.LEAKED;
    }

    /** Never call it inside a transaction, because it waits for the internet. */
    public Finding look(String password) {
        if (!properties.enabled()) {
            return Finding.UNKNOWN;
        }
        String hash = sha1(password);
        String wanted = hash.substring(PREFIX_LENGTH);
        return linesFor(hash.substring(0, PREFIX_LENGTH))
                .map(lines ->
                        lines.lines().anyMatch(line -> isLeaked(line, wanted)) ? Finding.LEAKED : Finding.NOT_LISTED)
                .orElse(Finding.UNKNOWN);
    }

    /** A line is the rest of a hash and how often it was seen. Lines with 0 only hide the length of the answer. */
    private static boolean isLeaked(String line, String wanted) {
        String[] parts = line.strip().split(":", 2);
        return parts.length == 2 && parts[0].equalsIgnoreCase(wanted) && !parts[1].equals("0");
    }

    private Optional<String> linesFor(String prefix) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(properties.url() + prefix))
                .header("Add-Padding", "true")
                .build();
        CompletableFuture<HttpResponse<String>> call = http.sendAsync(request, BodyHandlers.ofString());
        try {
            HttpResponse<String> answer = call.get(properties.timeout().toMillis(), TimeUnit.MILLISECONDS);
            if (answer.statusCode() == 200) {
                return Optional.of(answer.body());
            }
            log.warn("Nobody can say whether a password has leaked, so it is accepted: status {}", answer.statusCode());
        } catch (ExecutionException | TimeoutException e) {
            call.cancel(true);
            // Only the kind of failure: the message could name the address, and with it a part of the hash.
            Throwable reason = e.getCause() != null ? e.getCause() : e;
            log.warn(
                    "Nobody can say whether a password has leaked, so it is accepted: {}",
                    reason.getClass().getSimpleName());
        } catch (InterruptedException e) {
            call.cancel(true);
            Thread.currentThread().interrupt();
        }
        return Optional.empty();
    }

    /** The service wants SHA-1. It protects nothing here. */
    private static String sha1(String password) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-1").digest(password.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().withUpperCase().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-1 algorithm not available", e);
        }
    }
}
