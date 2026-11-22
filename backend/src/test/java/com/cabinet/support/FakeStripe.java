package com.cabinet.support;

import com.cabinet.billing.stripe.PaymentProviderException;
import com.cabinet.billing.stripe.PaymentProviderException.Kind;
import com.cabinet.billing.stripe.StripeGateway;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Test double of Stripe Checkout (approved plan §18), used only by the tests. It models Stripe's documented rules:
 * <ul>
 *   <li>its own clock: the server clock plus a configurable skew, so "Stripe time" can differ from the server's;</li>
 *   <li>{@code expires_at} accepted only 30 min to 24 h after the session's creation, else a validation error that
 *       creates nothing and saves nothing under the idempotency key;</li>
 *   <li>idempotency: the saved result (a session or a 5xx) is replayed for identical parameters, a different payload
 *       under the same key is an idempotency error; nothing is saved on a validation failure;</li>
 *   <li>{@code expire} only for open sessions; nobody can pay a session after its {@code expires_at};</li>
 *   <li>list by {@code created} (newest first, paginated), no metadata filter, with a configurable visibility delay;</li>
 *   <li>a {@code Date} header (Stripe's time) on every response, which tests can remove.</li>
 * </ul>
 * A create request can be <b>held</b>: the client sees a timeout, and the test delivers it to "Stripe" later, at any
 * Stripe time. Faults can be injected before arrival, after execution (lost response), as saved 5xx, 409 and 429.
 */
public class FakeStripe implements StripeGateway {

    public enum Fault {
        /** Never reaches Stripe; the client sees no response. */
        TIMEOUT_BEFORE_ARRIVAL,
        /** Executed by Stripe, but the response is lost (client: no response). */
        LOST_RESPONSE,
        /** Stripe began executing and failed with a 500, saved under the key (replayed for the same key). */
        SAVED_5XX,
        CONFLICT_409,
        RATE_LIMIT_429,
        /** A definite 400 for this request (nothing created, nothing saved). */
        REJECT_400,
        /** The request is held in transit; the client times out; {@link #deliverHeld} processes it later. */
        HOLD
    }

    public static final class Session {
        public final String id;
        public final Instant created;
        public final Instant expiresAt;
        public final long amount;
        public final String currency;
        public final String clientReferenceId;
        public final Map<String, String> metadata;
        String status = "open";
        String paymentStatus = "unpaid";
        String paymentIntent;

        Session(String id, Instant created, Instant expiresAt, long amount, String currency, String clientReferenceId,
                Map<String, String> metadata) {
            this.id = id;
            this.created = created;
            this.expiresAt = expiresAt;
            this.amount = amount;
            this.currency = currency;
            this.clientReferenceId = clientReferenceId;
            this.metadata = metadata;
        }

        public String paymentIntent() {
            return paymentIntent;
        }
    }

    private record Saved(CreateRequest request, String sessionId, boolean serverError) {
    }

    public record Call(String operation, Instant stripeTime, CreateRequest create) {
    }

    private final Clock serverClock;
    private final Map<String, Session> sessions = new LinkedHashMap<>();
    private final Map<String, Saved> idempotency = new HashMap<>();
    private final Deque<Fault> createFaults = new ArrayDeque<>();
    private final Deque<Kind> expireFaults = new ArrayDeque<>();
    private final Map<Integer, Kind> listPageFaults = new HashMap<>();
    private final List<CreateRequest> held = new ArrayList<>();
    private final List<Call> calls = new ArrayList<>();
    private final AtomicInteger sequence = new AtomicInteger();
    private Duration skew = Duration.ZERO;
    private Duration visibilityDelay = Duration.ZERO;
    private int pageSize = 100;
    private boolean dateHeader = true;
    private boolean dateOnLastListPage = true;
    private boolean configured = true;

    public FakeStripe(Clock serverClock) {
        this.serverClock = serverClock;
    }

    public synchronized void reset() {
        sessions.clear();
        idempotency.clear();
        createFaults.clear();
        expireFaults.clear();
        listPageFaults.clear();
        held.clear();
        calls.clear();
        skew = Duration.ZERO;
        visibilityDelay = Duration.ZERO;
        pageSize = 100;
        dateHeader = true;
        dateOnLastListPage = true;
        configured = true;
    }

    // ---------------------------------------------------------------- test controls

    public synchronized Instant now() {
        return serverClock.instant().plus(skew);
    }

    /** Stripe's clock minus the server's (positive: Stripe ahead). */
    public synchronized void setSkew(Duration stripeAheadOfServer) {
        this.skew = stripeAheadOfServer;
    }

    public synchronized void failNextCreate(Fault... faults) {
        createFaults.addAll(List.of(faults));
    }

    public synchronized void failNextExpire(Kind kind) {
        expireFaults.add(kind);
    }

    /** The given list page (1-based) of the next list operations fails with {@code kind} until cleared. */
    public synchronized void failListPage(int page, Kind kind) {
        listPageFaults.put(page, kind);
    }

    public synchronized void clearListFaults() {
        listPageFaults.clear();
    }

    public synchronized void setPageSize(int size) {
        this.pageSize = size;
    }

    public synchronized void setVisibilityDelay(Duration delay) {
        this.visibilityDelay = delay;
    }

    /** Removes the Date header from every response. */
    public synchronized void setDateHeader(boolean present) {
        this.dateHeader = present;
    }

    /** Removes the Date header from the last page of list responses only. */
    public synchronized void setDateOnLastListPage(boolean present) {
        this.dateOnLastListPage = present;
    }

    public synchronized void setConfigured(boolean configured) {
        this.configured = configured;
    }

    public synchronized int heldCount() {
        return held.size();
    }

    /**
     * Stripe finally processes the oldest held request, at the current Stripe time. Returns "created", "replayed" or
     * the error kind; the client never sees this result (it already timed out).
     */
    public synchronized String deliverHeld() {
        CreateRequest request = held.removeFirst();
        try {
            int before = sessions.size();
            execute(request);
            return sessions.size() > before ? "created" : "replayed";
        } catch (PaymentProviderException e) {
            return e.kind().name();
        }
    }

    /** Sessions of an attempt (by local id) that exist at Stripe. */
    public synchronized List<Session> sessionsOf(UUID attemptId) {
        return sessions.values().stream().filter(s -> attemptId.toString().equals(s.metadata.get("local_session_id")))
                .toList();
    }

    public synchronized Session session(String id) {
        return sessions.get(id);
    }

    public synchronized List<Call> calls() {
        return List.copyOf(calls);
    }

    public synchronized List<Call> calls(String operation) {
        return calls.stream().filter(c -> c.operation().equals(operation)).toList();
    }

    /** The customer pays the session on Stripe's page; only possible while it is open (before expires_at). */
    public synchronized boolean pay(String sessionId) {
        Session s = sessions.get(sessionId);
        if (s == null || !"open".equals(statusOf(s))) {
            return false;
        }
        s.status = "complete";
        s.paymentStatus = "paid";
        s.paymentIntent = "pi_test_" + sequence.incrementAndGet();
        return true;
    }

    // ---------------------------------------------------------------- StripeGateway

    @Override
    public synchronized boolean configured() {
        return configured;
    }

    @Override
    public synchronized CheckoutSession create(CreateRequest request) {
        requireConfigured();
        calls.add(new Call("create", now(), request));
        Fault fault = createFaults.pollFirst();
        if (fault == null) {
            return view(execute(request), dateHeader);
        }
        switch (fault) {
            case TIMEOUT_BEFORE_ARRIVAL -> throw new PaymentProviderException(Kind.NO_RESPONSE, "timeout");
            case LOST_RESPONSE -> {
                try {
                    execute(request);
                } catch (PaymentProviderException ignored) {
                    // the client never learns
                }
                throw new PaymentProviderException(Kind.NO_RESPONSE, "response lost");
            }
            case SAVED_5XX -> {
                if (!idempotency.containsKey(request.idempotencyKey())) {
                    idempotency.put(request.idempotencyKey(), new Saved(request, null, true));
                }
                throw new PaymentProviderException(Kind.SERVER_ERROR, "500");
            }
            case CONFLICT_409 -> throw new PaymentProviderException(Kind.CONFLICT, "409");
            case RATE_LIMIT_429 -> throw new PaymentProviderException(Kind.RATE_LIMITED, "429");
            case REJECT_400 -> throw new PaymentProviderException(Kind.DEFINITE_REJECTION, "400");
            case HOLD -> {
                held.add(request);
                throw new PaymentProviderException(Kind.NO_RESPONSE, "timeout (request held in transit)");
            }
            default -> throw new IllegalStateException();
        }
    }

    /** Stripe executing one create request at the current Stripe time. */
    private Session execute(CreateRequest request) {
        Saved saved = idempotency.get(request.idempotencyKey());
        if (saved != null) {
            if (!saved.request().equals(request)) {
                throw new PaymentProviderException(Kind.CONFLICT, "idempotency error: different parameters");
            }
            if (saved.serverError()) {
                throw new PaymentProviderException(Kind.SERVER_ERROR, "500 (replayed)");
            }
            return sessions.get(saved.sessionId());
        }
        Instant now = now();
        Duration validity = Duration.between(now, request.expiresAt());
        if (validity.compareTo(Duration.ofMinutes(30)) < 0 || validity.compareTo(Duration.ofHours(24)) > 0) {
            // validation error: nothing created, nothing saved under the key
            throw new PaymentProviderException(Kind.DEFINITE_REJECTION, "expires_at out of range");
        }
        String id = "cs_test_" + sequence.incrementAndGet() + "_" + UUID.randomUUID().toString().substring(0, 8);
        Session s = new Session(id, now, request.expiresAt(), request.amountCents(), "usd",
                request.clientReferenceId(), Map.copyOf(request.metadata()));
        sessions.put(id, s);
        idempotency.put(request.idempotencyKey(), new Saved(request, id, false));
        return s;
    }

    @Override
    public synchronized CheckoutSession expire(String sessionId) {
        requireConfigured();
        calls.add(new Call("expire", now(), null));
        Kind fault = expireFaults.pollFirst();
        if (fault != null) {
            throw new PaymentProviderException(fault, "expire failed");
        }
        Session s = sessions.get(sessionId);
        if (s == null || !"open".equals(statusOf(s))) {
            throw new PaymentProviderException(Kind.DEFINITE_REJECTION, "session is not open");
        }
        s.status = "expired";
        return view(s, dateHeader);
    }

    @Override
    public synchronized CheckoutSession retrieve(String sessionId) {
        requireConfigured();
        calls.add(new Call("retrieve", now(), null));
        Session s = sessions.get(sessionId);
        if (s == null) {
            throw new PaymentProviderException(Kind.DEFINITE_REJECTION, "no such session");
        }
        return view(s, dateHeader);
    }

    @Override
    public synchronized SessionPage list(Instant createdGte, Instant createdLte, String startingAfter) {
        requireConfigured();
        calls.add(new Call("list", now(), null));
        Instant now = now();
        List<Session> all = sessions.values().stream()
                .filter(s -> !s.created.isBefore(createdGte) && !s.created.isAfter(createdLte))
                .filter(s -> !now.isBefore(s.created.plus(visibilityDelay)))
                .sorted(Comparator.comparing((Session s) -> s.created).reversed().thenComparing(s -> s.id))
                .toList();
        int start = 0;
        if (startingAfter != null) {
            for (int i = 0; i < all.size(); i++) {
                if (all.get(i).id.equals(startingAfter)) {
                    start = i + 1;
                }
            }
        }
        int pageNumber = start / pageSize + 1;
        Kind fault = listPageFaults.get(pageNumber);
        if (fault != null) {
            throw new PaymentProviderException(fault, "list page " + pageNumber + " failed");
        }
        int end = Math.min(all.size(), start + pageSize);
        boolean hasMore = end < all.size();
        List<CheckoutSession> page = all.subList(start, end).stream().map(s -> view(s, dateHeader)).toList();
        boolean withDate = dateHeader && (hasMore || dateOnLastListPage);
        return new SessionPage(page, hasMore, withDate ? now : null);
    }

    private void requireConfigured() {
        if (!configured) {
            throw new PaymentProviderException(Kind.NOT_CONFIGURED, "not configured");
        }
    }

    private String statusOf(Session s) {
        if ("open".equals(s.status) && !now().isBefore(s.expiresAt)) {
            s.status = "expired";   // nobody can pay after expires_at
        }
        return s.status;
    }

    private CheckoutSession view(Session s, boolean withDate) {
        return new CheckoutSession(s.id, statusOf(s), s.paymentStatus, s.amount, s.currency, s.expiresAt, s.created,
                "open".equals(statusOf(s)) ? "https://checkout.stripe.test/c/pay/" + s.id : null,
                s.clientReferenceId, s.metadata, s.paymentIntent, withDate ? now() : null);
    }

    /** Equality helper for tests. */
    public static boolean sameRequest(CreateRequest a, CreateRequest b) {
        return Objects.equals(a, b);
    }
}
