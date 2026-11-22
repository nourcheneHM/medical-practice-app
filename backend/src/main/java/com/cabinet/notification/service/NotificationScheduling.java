package com.cabinet.notification.service;

import java.time.Instant;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * When the dispatcher runs: right after a commit that enqueued notifications (so confirmations leave within
 * seconds), and periodically as the safety net (due reminders, retries, rows left by a stopped server). Both run on
 * the scheduler thread, never on the request thread nor on the {@code @Async} executor of the account e-mails.
 */
public final class NotificationScheduling {

    private NotificationScheduling() {
    }

    @Component
    public static class WakeUp {

        @Autowired
        private NotificationDispatcher dispatcher;
        @Autowired
        private TaskScheduler scheduler;
        @Autowired
        private NotificationProperties props;

        @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
        public void afterCommit(NotificationsEnqueuedEvent event) {
            if (props.enabled()) {
                scheduler.schedule(dispatcher::dispatchDueSafely, Instant.now());
            }
        }
    }

    @Component
    @ConditionalOnProperty(prefix = "app.notifications", name = "polling", havingValue = "true",
            matchIfMissing = true)
    public static class Poller {

        @Autowired
        private NotificationDispatcher dispatcher;

        @Scheduled(fixedDelayString = "${app.notifications.poll-interval:PT30S}",
                initialDelayString = "${app.notifications.poll-interval:PT30S}")
        public void poll() {
            dispatcher.dispatchDueSafely();
        }
    }
}
