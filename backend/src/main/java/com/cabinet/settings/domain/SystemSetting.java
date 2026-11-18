package com.cabinet.settings.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** One practice setting (key/value). The set of keys is fixed by a database CHECK (V6). */
@Entity
@Table(name = "system_setting")
public class SystemSetting {

    public static final String PRACTICE_NAME = "practice_name";
    public static final String PRACTICE_ADDRESS = "practice_address";
    public static final String PRACTICE_PHONE = "practice_phone";

    @Id
    @Column(length = 50)
    private String key;

    @Column(length = 500)
    private String value;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "updated_by")
    private UUID updatedBy;

    protected SystemSetting() {
        // for JPA
    }

    public void update(String newValue, UUID by, Instant at) {
        this.value = newValue;
        this.updatedBy = by;
        this.updatedAt = at;
    }

    public String getKey() {
        return key;
    }

    public String getValue() {
        return value;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public UUID getUpdatedBy() {
        return updatedBy;
    }
}
