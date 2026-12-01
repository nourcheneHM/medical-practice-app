package com.cabinet.reporting;

import com.cabinet.reporting.ReportingExportService.Csv;
import com.cabinet.reporting.ReportingExportService.DatasetInfo;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Anonymised CSV export of the ADMIN reporting views (approved plan §8; docs/api-phase7.md). The in-app statistics of
 * each role are in {@code stats} (OBS-25).
 */
@RestController
@RequestMapping("/api/v1/reporting")
@Tag(name = "Reporting")
public class ReportingController {

    @Autowired
    private ReportingExportService export;

    @GetMapping("/datasets")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Exportable reporting datasets (ADMIN views only)")
    public List<DatasetInfo> datasets() {
        return export.datasets();
    }

    @GetMapping("/export")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "CSV export of one reporting dataset (aggregates only; period of at most 366 days)")
    public ResponseEntity<byte[]> export(
            @RequestParam String dataset,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        Csv csv = export.export(dataset, from, to);
        return ResponseEntity.ok()
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(csv.filename(), StandardCharsets.UTF_8).build()
                                .toString())
                .header("X-Content-Type-Options", "nosniff")
                .cacheControl(CacheControl.noStore())
                .contentLength(csv.content().length)
                .body(csv.content());
    }
}
