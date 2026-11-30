package com.cabinet.settings.stamp;

import com.cabinet.settings.stamp.PracticeStampService.StampView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.net.URI;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * Practice stamp management (OBS-30 approved plan §5, D9): ADMIN only. Nobody else can read the image outside the
 * invoice and receipt PDFs, which embed it server-side whoever downloads them.
 */
@RestController
@RequestMapping("/api/v1/settings/stamp")
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "Practice stamp", description = "The practice stamp printed on issued invoices and receipts (admin only)")
public class PracticeStampController {

    @Autowired
    private PracticeStampService stamps;

    @GetMapping
    @Operation(summary = "The active stamp (metadata); 404 STAMP_NOT_SET when there is none")
    public StampView get() {
        return stamps.requireCurrent();
    }

    @GetMapping("/image")
    @Operation(summary = "The active stamp as PNG (preview)")
    public ResponseEntity<byte[]> image() {
        byte[] png = stamps.currentImage();
        return ResponseEntity.ok()
                .contentType(MediaType.IMAGE_PNG)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename("cachet.png").build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .cacheControl(CacheControl.noStore())
                .contentLength(png.length)
                .body(png);
    }

    @PutMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Upload a new stamp (PNG or JPEG, ≤ 512 KB, 50–2000 px); the previous one is retired")
    public ResponseEntity<StampView> upload(@RequestPart("file") MultipartFile file) {
        return ResponseEntity.created(URI.create("/api/v1/settings/stamp")).body(stamps.upload(file));
    }

    @DeleteMapping
    @Operation(summary = "Retire the active stamp: documents already issued keep theirs, the next ones have none")
    public ResponseEntity<Void> retire() {
        stamps.retire();
        return ResponseEntity.noContent().build();
    }
}
