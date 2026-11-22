package com.cabinet.medical.api;

import com.cabinet.medical.service.DocumentService.DownloadedDocument;
import java.nio.charset.StandardCharsets;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/** Secure download response: detected type, attachment, nosniff, no caching. */
final class DocumentResponses {

    private DocumentResponses() {
    }

    static ResponseEntity<byte[]> download(DownloadedDocument doc) {
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(doc.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(doc.filename(), StandardCharsets.UTF_8).build()
                                .toString())
                .header("X-Content-Type-Options", "nosniff")
                .cacheControl(CacheControl.noStore())
                .contentLength(doc.content().length)
                .body(doc.content());
    }
}
