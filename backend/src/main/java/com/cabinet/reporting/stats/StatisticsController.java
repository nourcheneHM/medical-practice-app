package com.cabinet.reporting.stats;

import com.cabinet.common.exception.ApiException;
import com.cabinet.reporting.stats.StatisticsViews.AdminStatistics;
import com.cabinet.reporting.stats.StatisticsViews.DoctorStatistics;
import com.cabinet.reporting.stats.StatisticsViews.PatientStatistics;
import com.cabinet.reporting.stats.StatisticsViews.SecretaryStatistics;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * In-app statistics, one endpoint per role (OBS-25, docs/api-obs-25.md). The role and the person come only from the
 * access token: no endpoint takes a role, user, doctor, patient or dashboard identifier, and any query parameter other
 * than {@code months} is refused (400), so a tampered URL cannot widen the scope.
 */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "Statistics")
public class StatisticsController {

    private static final Set<String> PERIOD_ONLY = Set.of("months");

    @Autowired
    private StatisticsService statistics;

    @GetMapping("/statistics/admin")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Practice statistics (reporting views; k = 5 on age bands)")
    public AdminStatistics admin(@RequestParam(required = false) Integer months, HttpServletRequest request) {
        onlyParameters(request, PERIOD_ONLY);
        return statistics.admin(months);
    }

    @GetMapping("/statistics/doctor")
    @PreAuthorize("hasRole('DOCTOR')")
    @Operation(summary = "The calling doctor's own statistics (no amounts)")
    public DoctorStatistics doctor(@RequestParam(required = false) Integer months, HttpServletRequest request) {
        onlyParameters(request, PERIOD_ONLY);
        return statistics.doctor(months);
    }

    @GetMapping("/statistics/secretary")
    @PreAuthorize("hasRole('SECRETARY')")
    @Operation(summary = "Practice-wide scheduling, patient-file and e-mail statistics (no amounts)")
    public SecretaryStatistics secretary(@RequestParam(required = false) Integer months,
                                         HttpServletRequest request) {
        onlyParameters(request, PERIOD_ONLY);
        return statistics.secretary(months);
    }

    @GetMapping("/patients/me/statistics")
    @PreAuthorize("hasRole('PATIENT')")
    @Operation(summary = "My own appointment, invoice and document figures")
    public PatientStatistics patient(HttpServletRequest request) {
        onlyParameters(request, Set.of());
        return statistics.patient();
    }

    private static void onlyParameters(HttpServletRequest request, Set<String> allowed) {
        for (String name : request.getParameterMap().keySet()) {
            if (!allowed.contains(name)) {
                throw ApiException.fieldError(name, "unknown parameter");
            }
        }
    }
}
