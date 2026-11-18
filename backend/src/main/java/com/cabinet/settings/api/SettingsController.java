package com.cabinet.settings.api;

import com.cabinet.settings.service.SettingsService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/settings")
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "Settings", description = "Practice settings (admin only in Phase 1)")
public class SettingsController {

    private final SettingsService settings;

    public SettingsController(SettingsService settings) {
        this.settings = settings;
    }

    @GetMapping
    @Operation(summary = "Read the practice settings")
    public SettingsDto get() {
        return settings.get();
    }

    @PutMapping
    @Operation(summary = "Replace the practice settings (empty or null clears a value)")
    public SettingsDto update(@Valid @RequestBody SettingsDto request) {
        return settings.update(request);
    }
}
