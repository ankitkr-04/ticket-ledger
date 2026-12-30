package com.ticketledger.exception;

/** A wrong field of a request, as the client reads it in {@code errors}. */
record FieldProblem(String field, String message) {}
