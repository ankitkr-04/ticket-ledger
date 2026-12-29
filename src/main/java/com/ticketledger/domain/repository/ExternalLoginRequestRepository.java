package com.ticketledger.domain.repository;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.ticketledger.domain.entity.ExternalLoginRequest;

public interface ExternalLoginRequestRepository extends JpaRepository<ExternalLoginRequest, UUID> {}
