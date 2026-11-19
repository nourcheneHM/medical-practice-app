package com.cabinet.billing.api;

import com.cabinet.billing.service.StripeWebhookService;
import com.cabinet.common.exception.ApiException;
import com.cabinet.common.exception.ErrorCode;
import com.cabinet.common.security.SecurityConfig;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.io.InputStream;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * Stripe webhook endpoint (approved plan §9.7). Public path without JWT: it is authenticated by the Stripe signature
 * over the raw body (at most 64 KB). 400 for a bad signature (nothing stored), 500 to ask Stripe to deliver again.
 */
@RestController
@Tag(name = "Stripe webhook")
public class StripeWebhookController {

    static final int MAX_BODY_BYTES = 64 * 1024;

    private final StripeWebhookService webhooks;

    public StripeWebhookController(StripeWebhookService webhooks) {
        this.webhooks = webhooks;
    }

    @PostMapping(SecurityConfig.STRIPE_WEBHOOK)
    @Operation(summary = "Stripe events (checkout.session.completed / expired); signature required")
    public ResponseEntity<Void> receive(HttpServletRequest request,
                                        @RequestHeader(name = "Stripe-Signature", required = false) String signature)
            throws IOException {
        byte[] body;
        try (InputStream in = request.getInputStream()) {
            body = in.readNBytes(MAX_BODY_BYTES + 1);
        }
        if (body.length > MAX_BODY_BYTES) {
            throw new ApiException(HttpStatus.CONTENT_TOO_LARGE, ErrorCode.BAD_REQUEST, "Event too large.");
        }
        webhooks.handle(body, signature);
        return ResponseEntity.ok().build();
    }

    @ExceptionHandler(StripeWebhookService.RedeliverException.class)
    public ResponseEntity<ProblemDetail> redeliver(StripeWebhookService.RedeliverException e) {
        ProblemDetail body = ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR,
                "Event not processed yet; it will be delivered again.");
        body.setProperty("code", ErrorCode.INTERNAL_ERROR.name());
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(body);
    }
}
