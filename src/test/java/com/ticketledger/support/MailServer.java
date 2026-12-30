package com.ticketledger.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.StreamSupport;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.springframework.web.client.RestClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

import tools.jackson.databind.JsonNode;

/** The mailbox of docker-compose.yaml in a throw-away container, behind a door that a test can close. */
@TestConfiguration(proxyBeanMethods = false)
public class MailServer {

    private static final int SMTP = 1025;
    private static final int PAGE = 8025;

    @Bean
    GenericContainer<?> mailpit() {
        return new GenericContainer<>(ComposeImages.imageOf("mailpit"))
                .withEnv("MP_ENABLE_CHAOS", "true")
                .withExposedPorts(SMTP, PAGE)
                .waitingFor(Wait.forHttp("/readyz").forPort(PAGE));
    }

    @Bean
    Mailbox mailbox(GenericContainer<?> mailpit) {
        return new Mailbox(
                mailpit.getHost(),
                mailpit.getMappedPort(SMTP),
                "http://" + mailpit.getHost() + ":" + mailpit.getMappedPort(PAGE));
    }

    @Bean
    DynamicPropertyRegistrar mailServerPort(Mailbox mailbox) {
        return registry -> registry.add("ticketledger.mail.local.port", mailbox::port);
    }

    /** @param id of Mailpit, not ours */
    public record Received(String id, String messageId, String subject, List<String> recipients) {}

    public static class Mailbox implements AutoCloseable {

        private final String host;
        private final int smtpPort;
        private final RestClient page;
        private final int port;
        private final Set<Socket> open = ConcurrentHashMap.newKeySet();
        private volatile ServerSocket door;
        private volatile boolean silent;

        Mailbox(String host, int smtpPort, String page) {
            this.host = host;
            this.smtpPort = smtpPort;
            this.page = RestClient.create(page);
            this.door = listen(0);
            this.port = door.getLocalPort();
        }

        public int port() {
            return port;
        }

        /** Nobody listens any more. */
        public void goAway() {
            close();
        }

        /** Takes connections and says nothing. */
        public void fallSilent() {
            silent = true;
        }

        public int openConnections() {
            return open.size();
        }

        /** Works again and takes everybody. Connections from before are cut. */
        public void comeBack() {
            silent = false;
            cutConnections();
            if (door.isClosed()) {
                door = listen(port);
            }
            answerRecipientsWith(550, 0);
        }

        /** Every recipient gets this answer. */
        public void refuseRecipientsWith(int code) {
            answerRecipientsWith(code, 100);
        }

        public List<Received> mailsTo(String recipient) {
            JsonNode found = page.get()
                    .uri("/api/v1/search?query={query}&limit=100", "to:\"" + recipient + "\"")
                    .retrieve()
                    .body(JsonNode.class);
            return StreamSupport.stream(found.get("messages").spliterator(), false)
                    .map(mail -> new Received(
                            mail.get("ID").asString(),
                            mail.get("MessageID").asString(),
                            mail.get("Subject").asString(),
                            StreamSupport.stream(mail.get("To").spliterator(), false)
                                    .map(to -> to.get("Address").asString())
                                    .toList()))
                    .toList();
        }

        /** The whole mail as it came over the wire. */
        public String source(Received mail) {
            return page.get()
                    .uri("/api/v1/message/{id}/raw", mail.id())
                    .retrieve()
                    .body(String.class);
        }

        public String text(Received mail) {
            return page.get()
                    .uri("/api/v1/message/{id}", mail.id())
                    .retrieve()
                    .body(JsonNode.class)
                    .get("Text")
                    .asString();
        }

        private void answerRecipientsWith(int code, int percent) {
            Map<String, Integer> never = Map.of("ErrorCode", 451, "Probability", 0);
            page.put()
                    .uri("/api/v1/chaos")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of(
                            "Authentication", never,
                            "Sender", never,
                            "Recipient", Map.of("ErrorCode", code, "Probability", percent)))
                    .retrieve()
                    .toBodilessEntity();
        }

        private ServerSocket listen(int wantedPort) {
            try {
                var socket = new ServerSocket(wantedPort, 50, InetAddress.getLoopbackAddress());
                Thread.startVirtualThread(() -> letIn(socket));
                return socket;
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        private void letIn(ServerSocket from) {
            while (!from.isClosed()) {
                try {
                    Socket client = from.accept();
                    open.add(client);
                    if (!silent) {
                        connect(client);
                    }
                } catch (SocketException e) {
                    return; // The door was closed.
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
        }

        private void connect(Socket client) throws IOException {
            var server = new Socket(host, smtpPort);
            Thread.startVirtualThread(() -> copy(client, server));
            Thread.startVirtualThread(() -> copy(server, client));
        }

        private void copy(Socket from, Socket to) {
            try (from;
                    to) {
                from.getInputStream().transferTo(to.getOutputStream());
            } catch (IOException e) {
                // One side has hung up.
            } finally {
                open.remove(from);
                open.remove(to);
            }
        }

        private void cutConnections() {
            for (Socket connection : open) {
                try {
                    connection.close();
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
            open.clear();
        }

        @Override
        public void close() {
            try {
                door.close();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            cutConnections();
        }
    }
}
