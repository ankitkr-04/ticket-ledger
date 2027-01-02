package com.ticketledger.service.mail;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import jakarta.mail.internet.AddressException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.ticketledger.config.properties.MailDeliveryProperties.Delivery;
import com.ticketledger.service.mail.DeliveryResult.AddressRefused;
import com.ticketledger.service.mail.DeliveryResult.Failed;
import com.ticketledger.service.mail.DeliveryResult.NoServer;
import com.ticketledger.service.mail.DeliveryResult.Sent;
import com.ticketledger.service.mail.DeliveryResult.Skipped;
import com.ticketledger.service.mail.MailOutbox.Claim;
import com.ticketledger.support.MailSettings;

/** Answers that Mailpit cannot give. */
class MailDeliveryTest {

    private static final String RECIPIENT = "anna@cinema-hall.com";
    private static final Duration TIMEOUT = Duration.ofMillis(300);

    private final List<String> commands = new CopyOnWriteArrayList<>();

    private ServerSocket server;
    private String answerToRecipient = "250 OK";
    private String answerToText = "250 OK";
    private String extension = "250 HELP";
    private boolean silent;
    private boolean hangsUpInsteadOfGoodbye;

    @BeforeEach
    void startServer() throws IOException {
        server = new ServerSocket(0, 5, InetAddress.getLoopbackAddress());
        Thread.startVirtualThread(this::answer);
    }

    @AfterEach
    void stopServer() throws IOException {
        server.close();
    }

    @Test
    void acceptedMailIsSentAlsoIfTheServerHangsUpAfterwards() {
        hangsUpInsteadOfGoodbye = true;

        assertThat(send(Delivery.LOCAL, RECIPIENT)).isEqualTo(new Sent());
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "550 5.1.1 <anna@cinema-hall.com> does not exist",
                "553 5.1.3 anna@cinema-hall.com is not an address",
            })
    void addressIsRefusedForGood(String answer) {
        answerToRecipient = answer;

        assertThat(send(Delivery.LOCAL, RECIPIENT))
                .isInstanceOf(AddressRefused.class)
                .asString()
                .contains(answer.substring(0, 3))
                .doesNotContain("anna");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "550 5.7.1 You have reached your daily limit, anna@cinema-hall.com was not told",
                "550 No such user anna@cinema-hall.com",
                "554 5.7.1 Your domain is not verified",
                "552 5.2.2 Mailbox of anna@cinema-hall.com is full",
                "450 4.2.1 anna@cinema-hall.com gets too many mails",
                "503 5.5.1 Log in first",
            })
    void otherRefusalsOfARecipientAreTriedAgain(String answer) {
        answerToRecipient = answer;

        String codes = answer.replaceFirst("^([\\d. ]*\\d) .*", "$1");
        assertThat(send(Delivery.LOCAL, RECIPIENT))
                .isEqualTo(new Failed("The mail server did not take the recipient: " + codes));
    }

    @Test
    void refusedTextIsTriedAgain() {
        answerToText = "550 5.7.0 Daily quota exceeded for anna@cinema-hall.com";

        assertThat(send(Delivery.LOCAL, RECIPIENT))
                .isEqualTo(new Failed("The mail server did not take the mail: 550 5.7.0"));
    }

    @Test
    void silentServerDoesNotKeepUsWaiting() {
        silent = true;

        assertThat(send(Delivery.LOCAL, RECIPIENT)).isInstanceOf(NoServer.class);
    }

    @Test
    void refusedConnectionIsNoServer() throws IOException {
        server.close();

        assertThat(send(Delivery.LOCAL, RECIPIENT)).isInstanceOf(NoServer.class);
    }

    @Test
    void realNeverSendsWithoutEncryption() {
        extension = "250 AUTH PLAIN LOGIN";

        assertThat(send(Delivery.REAL, RECIPIENT)).isInstanceOf(NoServer.class);
        assertThat(commands)
                .isNotEmpty()
                .noneMatch(command -> command.startsWith("AUTH") || command.startsWith("MAIL"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "a@example.com",
                "a@Example.NET",
                "a@example.org",
                "a@mail.example.com",
                "a@cinema.example",
                "a@cinema.test",
                "a@cinema.invalid",
                "a@this.localhost",
                "a@localhost",
                "admin@ticketledger.local"
            })
    void realSkipsAddressesThatNobodyCanHave(String address) {
        assertThat(send(Delivery.REAL, address)).isInstanceOf(Skipped.class);
        assertThat(commands).isEmpty();

        assertThat(send(Delivery.LOCAL, address)).isEqualTo(new Sent());
    }

    @ParameterizedTest
    @ValueSource(strings = {"a@myexample.com", "a@example.com.cinema-hall.com", "a@contest"})
    void realDoesNotSkipSimilarAddresses(String address) {
        assertThat(send(Delivery.REAL, address)).isNotInstanceOf(Skipped.class);
    }

    private DeliveryResult send(Delivery delivery, String recipient) {
        try {
            return new MailDelivery(MailSettings.of(delivery, server.getLocalPort(), TIMEOUT, TIMEOUT))
                    .send(new Claim(UUID.randomUUID(), "sending", recipient, "Subject", "Text"));
        } catch (AddressException e) {
            throw new AssertionError(e);
        }
    }

    private void answer() {
        while (!server.isClosed()) {
            try (var client = server.accept();
                    var in =
                            new BufferedReader(new InputStreamReader(client.getInputStream(), StandardCharsets.UTF_8));
                    var out = new OutputStreamWriter(client.getOutputStream(), StandardCharsets.UTF_8)) {
                if (silent) {
                    in.readLine();
                    continue;
                }
                String answer = "220 ready";
                boolean inText = false;
                while (answer != null) {
                    out.write(answer + "\r\n");
                    out.flush();
                    String line = in.readLine();
                    while (inText && line != null && !line.equals(".")) {
                        line = in.readLine();
                    }
                    if (line == null) {
                        break;
                    }
                    commands.add(line);
                    answer = inText ? answerToText : answerTo(line.toUpperCase(Locale.ROOT));
                    inText = "354 go on".equals(answer);
                }
            } catch (IOException e) {
                // The client has hung up, or the test is over.
            }
        }
    }

    private String answerTo(String command) {
        if (command.startsWith("EHLO")) {
            return "250-localhost\r\n" + extension;
        }
        if (command.startsWith("RCPT")) {
            return answerToRecipient;
        }
        if (command.startsWith("DATA")) {
            return "354 go on";
        }
        if (command.startsWith("QUIT")) {
            return hangsUpInsteadOfGoodbye ? null : "221 bye";
        }
        return "250 OK";
    }
}
