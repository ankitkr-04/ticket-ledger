package com.ticketledger.dto.login;

/** @param nonce give it to Google's button, which puts it into the token */
public record GoogleNonceResponse(String nonce) {}
