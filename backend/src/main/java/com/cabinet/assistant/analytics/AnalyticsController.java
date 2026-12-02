package com.cabinet.assistant.analytics;

import com.cabinet.assistant.analytics.AnalyticsDtos.AnalyticsAnswer;
import com.cabinet.assistant.analytics.AnalyticsDtos.AnalyticsQuestion;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Statistics questions in plain language (DOCTOR: own figures; ADMIN: the practice). */
@RestController
@RequestMapping("/api/v1/assistant/analytics")
@Tag(name = "Assistant")
public class AnalyticsController {

    @Autowired
    private AnalyticsService service;

    @PostMapping
    @PreAuthorize("hasAnyRole('DOCTOR', 'ADMIN')")
    @Operation(summary = "Answer a statistics question with aggregated figures (predefined functions only)")
    public AnalyticsAnswer ask(@Valid @RequestBody AnalyticsQuestion request) {
        return service.ask(request.question());
    }
}
