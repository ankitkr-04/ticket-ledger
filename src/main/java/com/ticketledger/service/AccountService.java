package com.ticketledger.service;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.domain.entity.User;
import com.ticketledger.domain.enums.UserRole;
import com.ticketledger.domain.repository.AdminTheaterAccessRepository;
import com.ticketledger.domain.repository.UserRepository;
import com.ticketledger.dto.AdminResponse.TheaterName;
import com.ticketledger.dto.ChangeMeRequest;
import com.ticketledger.dto.MeResponse;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.service.account.ExternalLogins;

import lombok.RequiredArgsConstructor;

/** What people read about their own account, and what they may change in it without a proof. */
@Service
@RequiredArgsConstructor
public class AccountService {

    private final UserRepository userRepository;
    private final AdminTheaterAccessRepository accessRepository;
    private final ExternalLogins externalLogins;

    @Transactional(readOnly = true)
    public MeResponse find(UUID userId) {
        User user =
                userRepository.findById(userId).orElseThrow(() -> new ApplicationException(ErrorCode.USER_NOT_FOUND));
        // Without a role such rows mean nothing.
        List<TheaterName> theaters = user.getRole() == UserRole.CUSTOMER
                ? List.of()
                : accessRepository.findActiveInVisibleTheaters(userId).stream()
                        .map(access -> new TheaterName(
                                access.getTheater().getId(), access.getTheater().getName()))
                        .toList();
        return new MeResponse(
                user.getId(),
                user.getEmail(),
                user.getFullName(),
                user.getProfileImageUrl(),
                user.getRole(),
                user.getPasswordHash() != null,
                externalLogins.list(userId),
                theaters);
    }

    @Transactional
    public MeResponse change(UUID userId, ChangeMeRequest request) {
        userRepository.lockAlsoIfDeleted(userId);
        User user = userRepository
                .findById(userId)
                .filter(User::mayLogIn)
                .orElseThrow(() -> new ApplicationException(ErrorCode.USER_NOT_FOUND));
        if (request.fullName() != null) {
            user.setFullName(request.fullName().filter(name -> !name.isEmpty()).orElse(null));
        }
        if (request.profileImageUrl() != null) {
            user.setProfileImageUrl(request.profileImageUrl().orElse(null));
        }
        return find(userId);
    }
}
