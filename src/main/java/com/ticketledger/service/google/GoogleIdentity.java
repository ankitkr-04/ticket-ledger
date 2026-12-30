package com.ticketledger.service.google;

/**
 * What a checked token says.
 *
 * @param subject the ID of the person at Google
 * @param vouched whether Google itself decides who has this email. Otherwise it only knows that the person could read
 *     the mailbox once.
 */
record GoogleIdentity(String subject, String email, boolean vouched, String nonce) {}
