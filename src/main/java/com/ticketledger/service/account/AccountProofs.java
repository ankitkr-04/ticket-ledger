package com.ticketledger.service.account;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.ticketledger.domain.entity.User;
import com.ticketledger.domain.entity.UserSession;
import com.ticketledger.domain.enums.AccountProofKind;
import com.ticketledger.domain.enums.CodePurpose;
import com.ticketledger.domain.repository.AuthenticatorRepository;
import com.ticketledger.domain.repository.UserRepository;
import com.ticketledger.dto.account.AccountProof;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.security.AuthenticatedUser;
import com.ticketledger.service.context.Client;
import com.ticketledger.service.login.AuthService;
import com.ticketledger.service.login.LoginLimits;
import com.ticketledger.service.login.OneTimeCodes;
import com.ticketledger.service.login.SessionService;
import com.ticketledger.service.mail.MailBudget;
import com.ticketledger.service.notification.AccountMails;
import com.ticketledger.service.secondfactor.SecondFactorCheck;

import lombok.RequiredArgsConstructor;

/**
 * Whoever changes who can get into an account proves first that it is theirs, because a session can be stolen or left
 * open. Whoever has an app needs its code, as everywhere: a password alone is not enough then.
 */
@Service
@RequiredArgsConstructor
public class AccountProofs {

    private final UserRepository userRepository;
    private final AuthenticatorRepository authenticators;
    private final SecondFactorCheck secondFactorCheck;
    private final AuthService authService;
    private final SessionService sessionService;
    private final OneTimeCodes codes;
    private final LoginLimits loginLimits;
    private final MailBudget mailBudget;
    private final AccountMails accountMails;
    private final TransactionTemplate transactionTemplate;

    /** Only for an account that can prove nothing else. */
    public void sendCode(AuthenticatedUser currentUser, Client client) {
        User user = find(currentUser.getId());
        AccountProofKind needed = neededBy(user);
        if (needed != AccountProofKind.EMAIL_CODE) {
            throw required(needed);
        }
        loginLimits.countCodeRequest(user.getEmail(), client.address());

        transactionTemplate.executeWithoutResult(status -> {
            mailBudget.requireRoomFor(CodePurpose.ACCOUNT_PROOF, client.address());
            accountMails.writeAccountProofCode(
                    user, codes.open(CodePurpose.ACCOUNT_PROOF, user.getEmail(), user.getId()));
        });
    }

    /**
     * Runs the change in one transaction with the user locked, and all unused codes of the account before that. If the
     * change refuses, a code from a mail is not used up.
     */
    public void change(AuthenticatedUser currentUser, AccountProof proof, Client client, Consumer<User> change) {
        change(currentUser, proof, client, userRepository::lockAlsoIfDeleted, change);
    }

    /** The same with the lock that keeps everybody from adding a booking or a ticket. */
    public void delete(AuthenticatedUser currentUser, AccountProof proof, Client client, Consumer<User> deletion) {
        change(currentUser, proof, client, userRepository::lockForDeleting, deletion);
    }

    private void change(
            AuthenticatedUser currentUser,
            AccountProof proof,
            Client client,
            Consumer<UUID> lock,
            Consumer<User> change) {
        User user = find(currentUser.getId());
        AccountProofKind needed = neededBy(user);
        switch (needed) {
            case APP_CODE ->
                transactionTemplate.executeWithoutResult(status -> {
                    codes.lockAllUnused(user.getId(), user.getEmail());
                    change.accept(lockProven(currentUser, lock, needed, null));
                });
            case PASSWORD -> {
                String password = proof.password();
                if (password == null) {
                    throw required(needed);
                }
                String checkedHash = authService.checkCurrentPassword(user, password, client);
                transactionTemplate.executeWithoutResult(status -> {
                    codes.lockAllUnused(user.getId(), user.getEmail());
                    change.accept(lockProven(currentUser, lock, needed, checkedHash));
                });
            }
            case EMAIL_CODE -> {
                String code = proof.emailCode();
                if (code == null) {
                    throw required(needed);
                }
                loginLimits.guardCode(
                        client.address(),
                        () -> transactionTemplate.execute(status -> {
                            codes.lockAllUnused(user.getId(), user.getEmail());
                            return codes.findNewest(user.getId(), CodePurpose.ACCOUNT_PROOF)
                                    .flatMap(id -> codes.use(id, CodePurpose.ACCOUNT_PROOF, code))
                                    .flatMap(used -> {
                                        User proven = lockProven(currentUser, lock, needed, null);
                                        // The code says who reads that mailbox, and the email may have changed since.
                                        if (!used.getEmail().equalsIgnoreCase(proven.getEmail())) {
                                            return Optional.empty();
                                        }
                                        change.accept(proven);
                                        return Optional.of(true);
                                    });
                        }));
            }
        }
    }

    /**
     * Locks the user and looks again whether the account and this session may still be used: somebody may have logged
     * all devices out since the request came in.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public User lock(AuthenticatedUser currentUser) {
        return lockWithSession(currentUser, userRepository::lockAlsoIfDeleted).getUser();
    }

    private UserSession lockWithSession(AuthenticatedUser currentUser, Consumer<UUID> lock) {
        lock.accept(currentUser.getId());
        return sessionService
                .findOpen(currentUser.getSessionId(), currentUser.getId())
                .orElseThrow(() -> new ApplicationException(ErrorCode.UNAUTHORIZED));
    }

    /** @param checkedHash of the password that was right */
    private User lockProven(
            AuthenticatedUser currentUser, Consumer<UUID> lock, AccountProofKind shown, @Nullable String checkedHash) {
        UserSession session = lockWithSession(currentUser, lock);
        User user = session.getUser();
        AccountProofKind needed = neededBy(user);
        if (needed != shown || (needed == AccountProofKind.APP_CODE && isCodeOfTheAppMissing(session))) {
            throw required(needed);
        }
        if (checkedHash != null && !checkedHash.equals(user.getPasswordHash())) {
            throw new ApplicationException(ErrorCode.CONCURRENCY_FAILURE);
        }
        return user;
    }

    private boolean isCodeOfTheAppMissing(UserSession session) {
        var asSaved = new AuthenticatedUser(
                session.getUser().getId(), session.getId(), session.getSecondFactorAt(), session.isHalfOpen());
        return secondFactorCheck.refusalIfAppExists(asSaved).isPresent();
    }

    private AccountProofKind neededBy(User user) {
        if (authenticators.existsById(user.getId())) {
            return AccountProofKind.APP_CODE;
        }
        return user.getPasswordHash() != null ? AccountProofKind.PASSWORD : AccountProofKind.EMAIL_CODE;
    }

    private User find(UUID userId) {
        return userRepository
                .findById(userId)
                .filter(User::mayLogIn)
                .orElseThrow(() -> new ApplicationException(ErrorCode.USER_NOT_FOUND));
    }

    private static ApplicationException required(AccountProofKind kind) {
        return new ApplicationException(ErrorCode.PROOF_REQUIRED, Map.of("proof", kind));
    }
}
