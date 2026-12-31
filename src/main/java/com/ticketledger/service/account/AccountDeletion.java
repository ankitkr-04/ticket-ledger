package com.ticketledger.service.account;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.ticketledger.domain.entity.User;
import com.ticketledger.domain.enums.AccountNeed;
import com.ticketledger.domain.enums.SecurityEventKind;
import com.ticketledger.domain.enums.SessionEndReason;
import com.ticketledger.domain.enums.UserRole;
import com.ticketledger.domain.repository.ExternalLoginRepository;
import com.ticketledger.domain.repository.UserRepository;
import com.ticketledger.dto.AccountProof;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.security.AuthenticatedUser;
import com.ticketledger.service.OneTimeCodes;
import com.ticketledger.service.SecurityEvents;
import com.ticketledger.service.SessionService;
import com.ticketledger.service.context.Client;
import com.ticketledger.service.notification.AccountMails;
import com.ticketledger.service.secondfactor.SecondFactors;

import lombok.RequiredArgsConstructor;

/**
 * The end of an account. Its row, bookings and payments stay, because cinemas and refunds need them. Money that comes
 * later is paid back: whoever turns a payment into a ticket locks the user and looks first.
 */
@Service
@RequiredArgsConstructor
public class AccountDeletion {

    private final AccountProofs proofs;
    private final UserRepository userRepository;
    private final CustomerBookings bookings;
    private final OneTimeCodes codes;
    private final ExternalLoginRepository externalLogins;
    private final SecondFactors secondFactors;
    private final SessionService sessionService;
    private final SecurityEvents securityEvents;
    private final AccountMails accountMails;

    public void delete(AuthenticatedUser currentUser, AccountProof proof, Client client) {
        proofs.change(currentUser, proof, client, this::delete);
    }

    private void delete(User user) {
        UUID userId = user.getId();
        // From here on nobody can add a hold or a ticket.
        userRepository.lockForDeleting(userId);
        Set<AccountNeed> needs = bookings.stillNeedingTheAccount(userId);
        if (user.getRole() != UserRole.CUSTOMER) {
            needs.add(AccountNeed.ROLE);
        }
        if (!needs.isEmpty()) {
            throw new ApplicationException(ErrorCode.ACCOUNT_STILL_NEEDED, Map.of("neededFor", needs));
        }

        codes.endAllUnused(userId, user.getEmail());
        externalLogins.deleteAllInBatch(externalLogins.findByUserId(userId));
        secondFactors.removeWithAccount(user);
        sessionService.endAllOfLockedUser(userId, SessionEndReason.ACCOUNT_DELETED);
        securityEvents.record(SecurityEventKind.ACCOUNT_DELETED, userId, userId, null, null);
        accountMails.writeAccountDeleted(user);
        user.hide();
    }
}
