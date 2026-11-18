package com.cabinet.audit;

/** What was done to the audited (medical) data. */
public enum AuditAction {
    READ,
    CREATE,
    UPDATE,
    DELETE,
    DOWNLOAD
}
