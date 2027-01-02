package com.ticketledger.service.login;

import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.ticketledger.domain.entity.OneTimeCode;
import com.ticketledger.domain.entity.User;
import com.ticketledger.domain.enums.CodePurpose;
import com.ticketledger.domain.repository.UserRepository;
import com.ticketledger.dto.login.ResetPasswordRequest;
import com.ticketledger.service.context.Client;
import com.ticketledger.service.mail.MailBudget;
import com.ticketledger.service.notification.AccountMails;

import lombok.RequiredArgsConstructor;

/** A new password for somebody who can read the mailbox. Nobody learns whether an email has an account. */
@Service
@RequiredArgsConstructor
public class ForgottenPasswordService {

    private final UserRepository userRepository;
    private final OneTimeCodes codes;
    private final SessionService sessionService;
    private final LoginLimits loginLimits;
    private final NewPasswords newPasswords;
    private final MailBudget mailBudget;
    private final AccountMails accountMails;
    private final TransactionTemplate transactionTemplate;

    /**
     * Writes the same rows whether there is an active account or not. A mail that nobody should get is dropped only when
     * it would go out, after this answer.
     *
     * @return the ID that has to come back together with the code
     */
    public UUID ask(String email, Client client) {
        loginLimits.countCodeRequest(email, client.address());

        return transactionTemplate.execute(status -> {
            mailBudget.requireRoomFor(CodePurpose.PASSWORD_RESET, client.address());
            Optional<User> user = userRepository.findByEmail(email).filter(found -> !found.isDisabled());
            UUID id = codes.open(
                    CodePurpose.PASSWORD_RESET, email, user.map(User::getId).orElse(null));
            // To the address that we know, not to one that the database only finds similar.
            accountMails.writePasswordResetCode(user.map(User::getEmail).orElse(email), id);
            return id;
        });
    }

    /** The password is checked first, so that a refused one does not use up the code. */
    public void reset(ResetPasswordRequest request, Client client) {
        String email = loginLimits.guardCode(client.address(), () -> {
            String newHash = newPasswords.hash(request.newPassword());
            return transactionTemplate.execute(
                    status -> codes.use(request.resetId(), CodePurpose.PASSWORD_RESET, request.code())
                            .filter(used -> replacePassword(used, newHash))
                            .map(OneTimeCode::getEmail));
        });
        loginLimits.endPauseAfterReset(email, client.address());
    }

    /** Whoever read the mailbox before may hold a code that would connect their own account at Google again. */
    private boolean replacePassword(OneTimeCode used, String newHash) {
        UUID userId = used.getUserId();
        if (userId == null) {
            return false;
        }
        codes.endUnused(CodePurpose.GOOGLE_LOGIN, used.getEmail());
        return sessionService.resetPassword(userId, used.getEmail(), newHash);
    }
}
