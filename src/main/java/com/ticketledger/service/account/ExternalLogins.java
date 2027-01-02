package com.ticketledger.service.account;

import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.domain.entity.ExternalLogin;
import com.ticketledger.domain.entity.User;
import com.ticketledger.domain.enums.CodePurpose;
import com.ticketledger.domain.enums.SecurityEventKind;
import com.ticketledger.domain.enums.SessionEndReason;
import com.ticketledger.domain.repository.ExternalLoginRepository;
import com.ticketledger.dto.account.AccountProof;
import com.ticketledger.dto.account.ExternalLoginResponse;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.security.AuthenticatedUser;
import com.ticketledger.service.context.Client;
import com.ticketledger.service.login.OneTimeCodes;
import com.ticketledger.service.login.SessionService;
import com.ticketledger.service.notification.AccountMails;
import com.ticketledger.service.rights.SecurityEvents;

import lombok.RequiredArgsConstructor;

/** The accounts at other providers that open an account here, as their owner sees them. */
@Service
@RequiredArgsConstructor
public class ExternalLogins {

    private final AccountProofs proofs;
    private final ExternalLoginRepository repository;
    private final OneTimeCodes codes;
    private final SessionService sessionService;
    private final SecurityEvents securityEvents;
    private final AccountMails accountMails;

    /** The oldest first. */
    @Transactional(readOnly = true)
    public List<ExternalLoginResponse> list(UUID userId) {
        return repository.findByUserId(userId).stream()
                .sorted(Comparator.comparing(ExternalLogin::getId))
                .map(ExternalLoginResponse::fromEntity)
                .toList();
    }

    public void remove(AuthenticatedUser currentUser, UUID loginId, AccountProof proof, Client client) {
        proofs.change(currentUser, proof, client, user -> remove(user, loginId, currentUser.getSessionId()));
    }

    private void remove(User user, UUID loginId, UUID sessionId) {
        // Read only now that the user is locked: of two requests at once, the second one finds one login less.
        List<ExternalLogin> logins = repository.findByUserId(user.getId());
        ExternalLogin login = logins.stream()
                .filter(found -> found.getId().equals(loginId))
                .findFirst()
                .orElseThrow(() -> new ApplicationException(ErrorCode.EXTERNAL_LOGIN_NOT_FOUND));
        if (user.getPasswordHash() == null && logins.size() == 1) {
            throw new ApplicationException(ErrorCode.LAST_WAY_TO_LOG_IN);
        }
        // Whoever read the mailbox before may hold a code that would connect their account again.
        codes.endUnused(CodePurpose.GOOGLE_LOGIN, user.getEmail());
        repository.delete(login);
        // A session does not remember how it was opened, so each other one may belong to that account at Google.
        sessionService.endOthersOfLockedUser(user.getId(), sessionId, SessionEndReason.EXTERNAL_LOGIN_REMOVED);
        securityEvents.record(
                SecurityEventKind.EXTERNAL_LOGIN_REMOVED,
                user.getId(),
                user.getId(),
                null,
                login.getProvider().name());
        accountMails.writeGoogleLoginRemoved(user);
    }
}
