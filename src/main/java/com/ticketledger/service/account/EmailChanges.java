package com.ticketledger.service.account;

import java.time.Instant;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.ticketledger.domain.entity.User;
import com.ticketledger.domain.enums.CodePurpose;
import com.ticketledger.domain.enums.SecurityEventKind;
import com.ticketledger.domain.enums.SessionEndReason;
import com.ticketledger.domain.repository.UserRepository;
import com.ticketledger.dto.account.ChangeEmailRequest;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.security.AuthenticatedUser;
import com.ticketledger.service.context.Client;
import com.ticketledger.service.login.LoginLimits;
import com.ticketledger.service.login.OneTimeCodes;
import com.ticketledger.service.login.SessionService;
import com.ticketledger.service.mail.MailBudget;
import com.ticketledger.service.notification.AccountMails;
import com.ticketledger.service.rights.SecurityEvents;
import com.ticketledger.util.Constraints;

import lombok.RequiredArgsConstructor;

/**
 * Another email for an account, after a code from the new mailbox. Whoever asks does not learn whether somebody has the
 * new email already: only its mailbox is told.
 */
@Service
@RequiredArgsConstructor
public class EmailChanges {

    private static final String ONE_ACCOUNT_PER_EMAIL = "idx_users_email_active";

    private final AccountProofs proofs;
    private final UserRepository userRepository;
    private final OneTimeCodes codes;
    private final SessionService sessionService;
    private final LoginLimits loginLimits;
    private final MailBudget mailBudget;
    private final AccountMails accountMails;
    private final SecurityEvents securityEvents;
    private final TransactionTemplate transactionTemplate;

    /** Writes the same rows whether the new email has an account or not. */
    public void ask(AuthenticatedUser currentUser, ChangeEmailRequest request, Client client) {
        String newEmail = request.newEmail();
        loginLimits.countCodeRequest(newEmail, client.address());

        proofs.change(currentUser, request.proof(), client, user -> {
            if (newEmail.equalsIgnoreCase(user.getEmail())) {
                throw ApplicationException.wrongField("newEmail", "This is the email of your account already");
            }
            mailBudget.requireRoomFor(CodePurpose.EMAIL_CHANGE, client.address());
            UUID id = codes.open(CodePurpose.EMAIL_CHANGE, newEmail, user.getId());
            accountMails.writeEmailChangeCode(user, newEmail, userRepository.existsByEmail(newEmail), id);
        });
    }

    /** A joined login with Google stays: it does not depend on the email. */
    public void confirm(AuthenticatedUser currentUser, String code, Client client) {
        UUID userId = currentUser.getId();
        String oldEmail = userRepository
                .findById(userId)
                .map(User::getEmail)
                .orElseThrow(() -> new ApplicationException(ErrorCode.USER_NOT_FOUND));
        loginLimits.guardCode(
                client.address(),
                () -> transactionTemplate.execute(status -> {
                    codes.lockAllUnused(userId, oldEmail);
                    return codes.findNewest(userId, CodePurpose.EMAIL_CHANGE)
                            .flatMap(id -> codes.use(id, CodePurpose.EMAIL_CHANGE, code))
                            .map(used -> {
                                change(proofs.lock(currentUser), currentUser.getSessionId(), used.getEmail());
                                return true;
                            });
                }));
    }

    private void change(User user, UUID sessionId, String newEmail) {
        // Whoever gets here has read the mailbox, so this tells nobody anything about a stranger.
        if (userRepository.existsByEmail(newEmail)) {
            throw new ApplicationException(ErrorCode.EMAIL_ALREADY_EXISTS);
        }
        String oldEmail = user.getEmail();
        codes.endAllUnused(user.getId(), oldEmail);
        user.setEmail(newEmail);
        user.setEmailVerifiedAt(Instant.now());
        try {
            userRepository.saveAndFlush(user);
        } catch (DataIntegrityViolationException e) {
            throw Constraints.isRefusedBy(ONE_ACCOUNT_PER_EMAIL, e)
                    ? new ApplicationException(ErrorCode.EMAIL_ALREADY_EXISTS, "The email was taken meanwhile", e)
                    : e;
        }
        sessionService.endOthersOfLockedUser(user.getId(), sessionId, SessionEndReason.EMAIL_CHANGED);
        securityEvents.record(SecurityEventKind.EMAIL_CHANGED, user.getId(), user.getId(), null, null);
        accountMails.writeEmailChanged(oldEmail);
    }
}
