package com.cabinet.settings.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Practice settings (request and response). Empty or null values mean "not set". */
public record SettingsDto(
        @Size(max = 200) String practiceName,
        @Size(max = 500) String practiceAddress,
        @Schema(description = "Free format, for example +216 71 123 456")
        @Size(max = 30) @Pattern(regexp = "[+0-9 ().-]*", message = "may contain digits, spaces, +, (, ), . and - only")
        String practicePhone) {
}
