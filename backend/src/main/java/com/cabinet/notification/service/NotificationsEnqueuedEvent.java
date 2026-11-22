package com.cabinet.notification.service;

/** Published when notifications were added to the outbox; after commit it wakes the dispatcher up. */
public record NotificationsEnqueuedEvent() {
}
