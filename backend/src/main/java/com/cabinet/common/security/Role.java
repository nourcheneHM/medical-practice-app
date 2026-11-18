package com.cabinet.common.security;

/** The four application roles. Stored as text in {@code users.role}; the database CHECK constraint lists the same values. */
public enum Role {
    PATIENT,
    DOCTOR,
    SECRETARY,
    ADMIN
}
