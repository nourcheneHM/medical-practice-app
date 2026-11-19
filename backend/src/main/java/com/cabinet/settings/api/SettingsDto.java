package com.cabinet.settings.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Practice settings (request and response). Empty or null values mean "not set". PUT replaces every value: a field left
 * out is cleared. {@code practiceTaxId} and {@code invoiceFooter} were added in Phase 6 (copied into each invoice when
 * it is issued, so later changes never alter issued invoices).
 */
public record SettingsDto(
        @Size(max = 200) String practiceName,
        @Size(max = 500) String practiceAddress,
        @Schema(description = "Free format, for example +216 71 123 456")
        @Size(max = 30) @Pattern(regexp = "[+0-9 ().-]*", message = "may contain digits, spaces, +, (, ), . and - only")
        String practicePhone,
        @Schema(description = "Phase 6 (extension of the practice settings): printed on invoices as entered")
        @Size(max = 50) String practiceTaxId,
        @Schema(description = "Phase 6 (extension of the practice settings): plain-text footer printed on invoices")
        @Size(max = 500) String invoiceFooter) {
}
