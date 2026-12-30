package com.ticketledger.domain.repository;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.ticketledger.domain.entity.Registration;

public interface RegistrationRepository extends JpaRepository<Registration, UUID> {}
