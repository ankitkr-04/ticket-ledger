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
import com.ticketledger.dto.MeResponse;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;

import lombok.RequiredArgsConstructor;

/** What people read about their own account. */
@Service
@RequiredArgsConstructor
public class AccountService {

    private final UserRepository userRepository;
    private final AdminTheaterAccessRepository accessRepository;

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
        return new MeResponse(user.getId(), user.getEmail(), user.getFullName(), user.getRole(), theaters);
    }
}
