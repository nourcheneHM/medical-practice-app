package com.cabinet.medical.service;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** {@code app.documents.*}: where encrypted medical documents are stored, and the maximum size. */
@Validated
@ConfigurationProperties(prefix = "app.documents")
public record DocumentProperties(@NotBlank String storageDir, @Min(1) long maxSizeBytes) {
}
