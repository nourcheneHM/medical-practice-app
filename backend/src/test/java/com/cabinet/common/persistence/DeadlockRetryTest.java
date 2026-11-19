package com.cabinet.common.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class DeadlockRetryTest {

    private final DeadlockRetry retry = new DeadlockRetry();
    private final AtomicInteger calls = new AtomicInteger();

    /** As Spring/Hibernate report it: the SQLException is a few causes deep. */
    private static RuntimeException failure(String sqlState) {
        SQLException sql = new SQLException("ERROR", sqlState);
        return new CannotAcquireLockException("could not execute statement", new RuntimeException("hibernate", sql));
    }

    @AfterEach
    void clearTransactionState() {
        TransactionSynchronizationManager.setActualTransactionActive(false);
    }

    @Test
    void aDeadlockVictimIsRunOnceMore() {
        String result = retry.once("test", () -> {
            if (calls.incrementAndGet() == 1) {
                throw failure("40P01");
            }
            return "second attempt";
        });
        assertThat(result).isEqualTo("second attempt");
        assertThat(calls).hasValue(2);
    }

    @Test
    void theRetryOutcomeIsReturnedAsIsEvenWhenItFails() {
        RuntimeException conflict = new DataIntegrityViolationException("slot taken",
                new SQLException("exclusion", "23P01"));
        assertThatThrownBy(() -> retry.once("test", () -> {
            throw calls.incrementAndGet() == 1 ? failure("40P01") : conflict;
        })).isSameAs(conflict);
        assertThat(calls).hasValue(2);
    }

    @Test
    void onlyOneRetry() {
        assertThatThrownBy(() -> retry.once("test", () -> {
            calls.incrementAndGet();
            throw failure("40P01");
        })).isInstanceOf(CannotAcquireLockException.class);
        assertThat(calls).hasValue(2);
    }

    @Test
    void otherErrorsAreNeverRetried() {
        for (String state : new String[] {"23P01", "55P03", "40001", "23505"}) {
            calls.set(0);
            assertThatThrownBy(() -> retry.once("test", () -> {
                calls.incrementAndGet();
                throw failure(state);
            })).isInstanceOf(CannotAcquireLockException.class);
            assertThat(calls).as(state).hasValue(1);
        }
        calls.set(0);
        assertThatThrownBy(() -> retry.once("test", () -> {
            calls.incrementAndGet();
            throw new IllegalStateException("no SQL at all");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(calls).hasValue(1);
    }

    @Test
    void noRetryInsideAnActiveTransaction() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        assertThatThrownBy(() -> retry.once("test", () -> {
            calls.incrementAndGet();
            throw failure("40P01");
        })).isInstanceOf(CannotAcquireLockException.class);
        assertThat(calls).hasValue(1);
    }
}
