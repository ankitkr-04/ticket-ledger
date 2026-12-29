package com.ticketledger.service.mail;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;

import org.eclipse.angus.mail.smtp.SMTPAddressFailedException;
import org.eclipse.angus.mail.smtp.SMTPSendFailedException;
import org.jspecify.annotations.Nullable;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

import com.ticketledger.config.MailDeliveryProperties;
import com.ticketledger.config.MailDeliveryProperties.Delivery;
import com.ticketledger.config.MailDeliveryProperties.Real;
import com.ticketledger.service.mail.DeliveryResult.AddressRefused;
import com.ticketledger.service.mail.DeliveryResult.Failed;
import com.ticketledger.service.mail.DeliveryResult.NoServer;
import com.ticketledger.service.mail.DeliveryResult.Sent;
import com.ticketledger.service.mail.DeliveryResult.Skipped;
import com.ticketledger.service.mail.MailOutbox.Claim;

/**
 * Hands one mail to the mail server. Never call this inside a transaction: it can wait for minutes.
 *
 * <p>Not Spring Boot's {@code spring.mail.*}: with it, the values of the real service would also count in development,
 * and a silent mail server would make the whole application unhealthy.
 */
@Component
public class MailDelivery {

    /** Nobody can own these names (RFC 2606, RFC 6762), so a mail to them always comes back. */
    private static final List<String> RESERVED_DOMAINS =
            List.of("example.com", "example.net", "example.org", "example", "test", "invalid", "localhost", "local");

    private static final List<Integer> CODES_ABOUT_THE_ADDRESS = List.of(501, 550, 551, 553);
    private static final Pattern DETAILED_CODE = Pattern.compile("^\\d{3}[ -](\\d\\.\\d{1,3}\\.\\d{1,3})\\b");

    private final JavaMailSenderImpl sender;
    private final InternetAddress from;
    private final InternetAddress support;
    private final boolean skipsReservedDomains;

    public MailDelivery(MailDeliveryProperties properties) throws AddressException {
        sender = senderFor(properties);
        from = new InternetAddress(properties.from(), true);
        support = new InternetAddress(properties.support(), true);
        skipsReservedDomains = properties.delivery() == Delivery.REAL;
    }

    public DeliveryResult send(Claim mail) {
        InternetAddress recipient;
        try {
            recipient = new InternetAddress(mail.recipient(), true);
        } catch (AddressException e) {
            return new AddressRefused("The recipient is not an email address");
        }
        if (skipsReservedDomains && isReserved(recipient)) {
            return new Skipped("Nobody can have an address at this domain");
        }
        try {
            sender.send(messageTo(recipient, mail));
            return new Sent();
        } catch (MailAuthenticationException e) {
            return new NoServer("The mail server refused the login");
        } catch (MailSendException e) {
            return resultOf(e);
        } catch (MessagingException e) {
            return new Failed("The mail could not be built: " + e.getClass().getSimpleName());
        }
    }

    /**
     * Both IDs are the same at each try, so that the service or the mail program can drop a second copy. Only a text with
     * a new code gets new ones: the copy that is dropped would be the one that works.
     */
    private MimeMessage messageTo(InternetAddress recipient, Claim mail) throws MessagingException {
        MimeMessage message = sender.createMimeMessage();
        message.setHeader("Message-ID", "<" + mail.sendingId() + "@" + domainOf(from) + ">");
        message.setHeader("Resend-Idempotency-Key", mail.sendingId());
        MimeMessageHelper content = new MimeMessageHelper(message);
        content.setFrom(from);
        content.setReplyTo(support);
        content.setTo(recipient);
        content.setSubject(mail.subject());
        content.setText(mail.body());
        return message;
    }

    private static DeliveryResult resultOf(MailSendException e) {
        Exception failure = e.getFailedMessages().values().stream().findFirst().orElse(null);
        if (failure == null) {
            return new Sent(); // Only saying goodbye to the server has failed.
        }
        if (failure.equals(e.getCause())) { // Spring names it twice only if there was no connection at all.
            return new NoServer(
                    "No connection to the mail server: " + failure.getClass().getSimpleName());
        }
        for (Exception next = failure; next != null; next = causeOf(next)) {
            if (next instanceof SMTPAddressFailedException refused) {
                String code = codeOf(refused.getReturnCode(), refused.getMessage());
                return isAboutTheAddress(refused.getReturnCode(), code)
                        ? new AddressRefused("The mail server refused the recipient for good: " + code)
                        : new Failed("The mail server did not take the recipient: " + code);
            }
            if (next instanceof SMTPSendFailedException refused) {
                return new Failed("The mail server did not take the mail: "
                        + codeOf(refused.getReturnCode(), refused.getMessage()));
            }
        }
        return new Failed(
                "No clear answer from the mail server: " + failure.getClass().getSimpleName());
    }

    private static @Nullable Exception causeOf(Exception failure) {
        return failure instanceof MessagingException known ? known.getNextException() : null;
    }

    /**
     * A detailed code beginning with 5.1 is about the address. Any other one, for example 5.7 for a rule of the server,
     * can be about us or about a limit, and then the mail must not get lost.
     */
    private static boolean isAboutTheAddress(int code, String codes) {
        return CODES_ABOUT_THE_ADDRESS.contains(code)
                && (codes.equals(String.valueOf(code)) || codes.startsWith(code + " 5.1."));
    }

    /** Only the numbers: the words after them often repeat the address. */
    private static String codeOf(int code, @Nullable String answer) {
        Matcher detailed = DETAILED_CODE.matcher(answer == null ? "" : answer);
        return detailed.find() ? code + " " + detailed.group(1) : String.valueOf(code);
    }

    private static boolean isReserved(InternetAddress address) {
        String domain = domainOf(address);
        return RESERVED_DOMAINS.stream().anyMatch(name -> domain.equals(name) || domain.endsWith("." + name));
    }

    private static String domainOf(InternetAddress address) {
        String email = address.getAddress();
        return email.substring(email.lastIndexOf('@') + 1).toLowerCase(Locale.ROOT);
    }

    private static JavaMailSenderImpl senderFor(MailDeliveryProperties properties) {
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setDefaultEncoding("UTF-8");
        Properties smtp = new Properties();
        // Without these three, Angus Mail waits for ever.
        smtp.setProperty("mail.smtp.connectiontimeout", millis(properties.connectTimeout()));
        smtp.setProperty("mail.smtp.timeout", millis(properties.readTimeout()));
        smtp.setProperty("mail.smtp.writetimeout", millis(properties.writeTimeout()));
        switch (properties.delivery()) {
            case LOCAL -> {
                sender.setHost(properties.local().host());
                sender.setPort(properties.local().port());
            }
            case REAL -> {
                Real real = properties.real();
                sender.setHost(real.host());
                sender.setPort(Integer.parseInt(real.port()));
                sender.setUsername(real.username());
                sender.setPassword(real.password());
                smtp.setProperty("mail.smtp.auth", "true");
                smtp.setProperty("mail.smtp.starttls.enable", "true");
                smtp.setProperty("mail.smtp.starttls.required", "true");
            }
        }
        sender.setJavaMailProperties(smtp);
        return sender;
    }

    private static String millis(Duration timeout) {
        return String.valueOf(timeout.toMillis());
    }
}
