package com.cabinet.common.persistence;

import java.sql.SQLException;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Runs a whole transactional operation a second time when PostgreSQL aborted the first one as a deadlock victim
 * (SQLState {@code 40P01}), and only then.
 *
 * <p>Why: two requests writing overlapping appointments at the same moment can each wait for the other inside the
 * exclusion-constraint check, and PostgreSQL aborts one of them. The first attempt has been rolled back entirely
 * (appointment, history, outbox rows), so running it again is safe; by then the other request has committed (or is about
 * to), and the retry ends with the normal outcome, e.g. 409 {@code SLOT_CONFLICT}. One retry only: a second deadlock
 * is reported as an error.
 *
 * <p>Must be called <em>outside</em> any transaction, around the {@code @Transactional} service call (e.g. from a
 * controller): inside an active transaction the work could not be re-run in a fresh transaction, so no retry happens.
 */
@Component
public class DeadlockRetry {

    static final String DEADLOCK_DETECTED = "40P01";

    private static final Logger log = LoggerFactory.getLogger(DeadlockRetry.class);

    public <T> T once(String operation, Supplier<T> work) {
        try {
            return work.get();
        } catch (RuntimeException e) {
            if (!isDeadlock(e) || TransactionSynchronizationManager.isActualTransactionActive()) {
                throw e;
            }
            log.warn("{}: deadlock detected by PostgreSQL, the transaction was rolled back; retrying once", operation);
            return work.get();
        }
    }

    /** True if the cause chain contains a SQL error with SQLState 40P01 (deadlock detected). */
    static boolean isDeadlock(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof SQLException sql && DEADLOCK_DETECTED.equals(sql.getSQLState())) {
                return true;
            }
        }
        return false;
    }
}
