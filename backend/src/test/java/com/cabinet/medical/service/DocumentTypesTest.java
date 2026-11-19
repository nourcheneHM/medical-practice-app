package com.cabinet.medical.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class DocumentTypesTest {

    @Test
    void detectsAllowedTypesFromContentOnly() {
        assertThat(DocumentTypes.detect("%PDF-1.7\n...".getBytes(StandardCharsets.US_ASCII)))
                .contains(DocumentTypes.PDF);
        assertThat(DocumentTypes.detect(new byte[] {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 0}))
                .contains(DocumentTypes.PNG);
        assertThat(DocumentTypes.detect(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0}))
                .contains(DocumentTypes.JPEG);
    }

    @Test
    void rejectsEverythingElse() {
        assertThat(DocumentTypes.detect("<html><script>".getBytes(StandardCharsets.US_ASCII))).isEmpty();
        assertThat(DocumentTypes.detect("MZ\u0090\u0000".getBytes(StandardCharsets.ISO_8859_1))).isEmpty();
        assertThat(DocumentTypes.detect("%PD".getBytes(StandardCharsets.US_ASCII))).isEmpty();
        assertThat(DocumentTypes.detect(new byte[0])).isEmpty();
        assertThat(DocumentTypes.detect(null)).isEmpty();
    }

    @Test
    void filenamesAreReducedToASafeDisplayName() {
        assertThat(DocumentService.safeFilename("../../etc/passwd")).isEqualTo("passwd");
        assertThat(DocumentService.safeFilename("C:\\Users\\x\\scan.pdf")).isEqualTo("scan.pdf");
        assertThat(DocumentService.safeFilename("a\"b\r\nc.pdf")).isEqualTo("abc.pdf");
        assertThat(DocumentService.safeFilename(null)).isEqualTo("document");
        assertThat(DocumentService.safeFilename("  /  ")).isEqualTo("document");
        assertThat(DocumentService.safeFilename("x".repeat(300))).hasSize(200);
    }
}
