package com.ticketledger.support;

import static org.awaitility.Awaitility.await;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.boot.test.context.TestComponent;
import org.springframework.jdbc.core.JdbcTemplate;

import com.ticketledger.support.MailServer.Mailbox;
import com.ticketledger.support.MailServer.Received;

import lombok.RequiredArgsConstructor;

/** Reads codes the only way there is: from the mail in the mailbox. */
@TestComponent
@RequiredArgsConstructor
public class MailCodes {

    private static final Pattern CODE = Pattern.compile("Your code: (\\S+)");

    private final JdbcTemplate jdbc;
    private final Mailbox mailbox;

    /** @param id of the registration, the reset or the invitation. Waits until its newest mail was sent. */
    public String of(UUID id) {
        return in(mailbox.text(mailAbout(id)));
    }

    public Received mailAbout(UUID id) {
        await().until(() -> "SENT".equals(newest(id).get("status")));
        Map<String, Object> row = newest(id);
        String messageId = row.get("id") + "-" + row.get("attempts") + "@";
        return mailbox.mailsTo((String) row.get("recipient")).stream()
                .filter(mail -> mail.messageId().startsWith(messageId))
                .findFirst()
                .orElseThrow();
    }

    public static String in(String text) {
        Matcher code = CODE.matcher(text);
        if (!code.find()) {
            throw new AssertionError("There is no code in this mail");
        }
        return code.group(1);
    }

    private Map<String, Object> newest(UUID id) {
        List<Map<String, Object>> rows =
                jdbc.queryForList("SELECT * FROM mails WHERE secret_id = ? ORDER BY created_at DESC LIMIT 1", id);
        return rows.isEmpty() ? Map.of() : rows.getFirst();
    }
}
