package com.cabinet.settings.service;

import com.cabinet.common.security.CurrentUser;
import com.cabinet.settings.api.SettingsDto;
import com.cabinet.settings.domain.SystemSetting;
import com.cabinet.settings.domain.SystemSettingRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Practice settings. Admin-only (Phase 1; the Phase 6 extension keeps that rule) (enforced in the controller). */
@Service
public class SettingsService {

    private final SystemSettingRepository settings;
    private final Clock clock;

    public SettingsService(SystemSettingRepository settings, Clock clock) {
        this.settings = settings;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public SettingsDto get() {
        Map<String, SystemSetting> all = load();
        return new SettingsDto(value(all, SystemSetting.PRACTICE_NAME), value(all, SystemSetting.PRACTICE_ADDRESS),
                value(all, SystemSetting.PRACTICE_PHONE), value(all, SystemSetting.PRACTICE_TAX_ID),
                value(all, SystemSetting.INVOICE_FOOTER));
    }

    @Transactional
    public SettingsDto update(SettingsDto request) {
        Map<String, SystemSetting> all = load();
        UUID by = CurrentUser.require().id();
        Instant now = clock.instant();
        set(all, SystemSetting.PRACTICE_NAME, request.practiceName(), by, now);
        set(all, SystemSetting.PRACTICE_ADDRESS, request.practiceAddress(), by, now);
        set(all, SystemSetting.PRACTICE_PHONE, request.practicePhone(), by, now);
        set(all, SystemSetting.PRACTICE_TAX_ID, request.practiceTaxId(), by, now);
        set(all, SystemSetting.INVOICE_FOOTER, request.invoiceFooter(), by, now);
        return get();
    }

    private Map<String, SystemSetting> load() {
        return settings.findAll().stream().collect(Collectors.toMap(SystemSetting::getKey, Function.identity()));
    }

    private static String value(Map<String, SystemSetting> all, String key) {
        SystemSetting setting = all.get(key);
        return setting == null ? null : setting.getValue();
    }

    private static void set(Map<String, SystemSetting> all, String key, String value, UUID by, Instant now) {
        SystemSetting setting = all.get(key);
        if (setting == null) {
            throw new IllegalStateException("Missing system_setting row: " + key);
        }
        String normalized = value == null || value.isBlank() ? null : value.strip();
        if (!java.util.Objects.equals(normalized, setting.getValue())) {
            setting.update(normalized, by, now);
        }
    }
}
