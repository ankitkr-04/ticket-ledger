package com.ticketledger.domain.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.ticketledger.domain.entity.ExternalLogin;
import com.ticketledger.domain.enums.LoginProvider;

public interface ExternalLoginRepository extends JpaRepository<ExternalLogin, UUID> {

    Optional<ExternalLogin> findByProviderAndSubject(LoginProvider provider, String subject);

    List<ExternalLogin> findByUserId(UUID userId);
}
