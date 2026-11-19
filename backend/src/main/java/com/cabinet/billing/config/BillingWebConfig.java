package com.cabinet.billing.config;

import com.cabinet.common.security.ProblemDetailsSecurityHandlers;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Billing endpoints answer 503 {@code BILLING_NOT_CONFIGURED} while {@code APP_BILLING_CURRENCY} is empty (plan §3).
 * Authentication still runs first (security filters), so anonymous callers keep getting 401.
 */
@Configuration
public class BillingWebConfig implements WebMvcConfigurer {

    static final String[] BILLING_PATHS = {
            "/api/v1/billing/**",
            "/api/v1/invoices/**",
            "/api/v1/invoices",
            "/api/v1/payments/**",
            "/api/v1/patients/me/invoices/**",
            "/api/v1/patients/me/invoices",
            "/api/v1/patients/me/payments/**"};

    private final BillingProperties props;

    public BillingWebConfig(BillingProperties props) {
        this.props = props;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
                    throws Exception {
                if (props.configured()) {
                    return true;
                }
                ProblemDetailsSecurityHandlers.write(response, 503, "Service Unavailable", "BILLING_NOT_CONFIGURED",
                        "Billing is not configured on this server.");
                return false;
            }
        }).addPathPatterns(BILLING_PATHS);
    }
}
