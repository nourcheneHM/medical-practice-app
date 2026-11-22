package com.cabinet.support;

import com.cabinet.notification.service.NotificationDispatcher;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Fixtures for the Phase 5 tests. In the test profile the periodic poll is off: rows are delivered by the after-commit
 * wake-up (asynchronous) or by {@link #drain()} called by the test. Assertions on asynchronous results use the
 * {@code await…} helpers.
 */
public abstract class NotificationTestSupport extends SchedulingTestSupport {

    @Autowired
    protected NotificationDispatcher dispatcher;

    protected void moveClockTo(Instant instant) {
        clock.advance(Duration.between(clock.instant(), instant));
    }

    /** Runs the dispatcher until nothing due is left (other tests' rows may be due too). */
    protected void drain() {
        for (int i = 0; i < 100 && dispatcher.dispatchDue() > 0; i++) {
            // keep going
        }
    }

    protected List<Map<String, Object>> rows(String appointmentId) {
        return jdbc.queryForList("select * from notification where appointment_id = ?::uuid order by created_at, id",
                appointmentId);
    }

    /** Latest row of that type for the appointment (fails if none). */
    protected Map<String, Object> row(String appointmentId, String type) {
        return jdbc.queryForMap("select * from notification where appointment_id = ?::uuid and type = ? "
                + "order by created_at desc, id desc limit 1", appointmentId, type);
    }

    protected Map<String, Object> rowById(Object id) {
        return jdbc.queryForMap("select * from notification where id = ?", id);
    }

    /** Waits (10 s) until the latest row of that type has the given status. */
    protected Map<String, Object> awaitStatus(String appointmentId, String type, String status) {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        Map<String, Object> current = null;
        while (System.nanoTime() < deadline) {
            current = row(appointmentId, type);
            if (status.equals(current.get("status"))) {
                return current;
            }
            sleep(20);
        }
        throw new AssertionError("Notification " + type + " of " + appointmentId + " still " + current);
    }

    /** Waits until no row of the appointment is SENDING or due-PENDING being processed by a wake-up. */
    protected void awaitSettled(String appointmentId) {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (System.nanoTime() < deadline) {
            Long busy = jdbc.queryForObject("select count(*) from notification where appointment_id = ?::uuid "
                    + "and (status = 'SENDING' or (status = 'PENDING' and attempts = 0 and type <> "
                    + "'APPOINTMENT_REMINDER'))", Long.class, appointmentId);
            if (busy == 0) {
                return;
            }
            sleep(20);
        }
        throw new AssertionError("Notifications of " + appointmentId + " did not settle: " + rows(appointmentId));
    }

    protected static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }
}
