package com.cabinet.billing.api;

import java.nio.charset.StandardCharsets;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/** Download responses for PDFs and CSV: attachment, nosniff, no caching (plan §10, §11). */
final class BillingFiles {

    private BillingFiles() {
    }

    static ResponseEntity<byte[]> pdf(String filename, byte[] content) {
        return file(MediaType.APPLICATION_PDF, filename, content);
    }

    static ResponseEntity<byte[]> csv(String filename, byte[] content) {
        return file(new MediaType("text", "csv", StandardCharsets.UTF_8), filename, content);
    }

    private static ResponseEntity<byte[]> file(MediaType type, String filename, byte[] content) {
        return ResponseEntity.ok()
                .contentType(type)
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(filename, StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .cacheControl(CacheControl.noStore())
                .contentLength(content.length)
                .body(content);
    }
}
