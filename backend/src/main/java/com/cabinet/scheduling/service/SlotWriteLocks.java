package com.cabinet.scheduling.service;

import java.util.Collection;
import java.util.Comparator;
import java.util.Objects;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Serialises competing appointment writes (bookings and reschedules) per doctor and per patient with PostgreSQL
 * transaction-scoped advisory locks, taken just before the INSERT/UPDATE.
 *
 * <p>Why: two transactions writing overlapping appointments at the same moment both put their row in the exclusion
 * index, then each waits for the other in the constraint check, and PostgreSQL aborts one as a deadlock victim. With
 * these locks, any two writes that could conflict (they share a doctor or the patient) run one after the other: the
 * second one sees the committed first one and gets the ordinary constraint violation (409 SLOT_CONFLICT or
 * PATIENT_OVERLAP). The exclusion constraints and the availability triggers stay the final authority; these locks
 * only order the writers. {@link com.cabinet.common.persistence.DeadlockRetry} remains as a safety net (e.g. for
 * writes made outside this service).
 *
 * <p>Deadlock-free by construction: every caller takes all its keys in one global order (doctors before patients,
 * then by lock key). Locks are released automatically at commit or rollback. Two different ids sharing a lock key
 * (hash collision) are one lock, taken once: they only cost an unnecessary wait.
 */
@Component
public class SlotWriteLocks {

    /** Namespaces of the two-key advisory locks (first key); the second key is derived from the id. */
    static final int DOCTOR = 0x41505044;    // "APPD"
    static final int PATIENT = 0x41505050;   // "APPP"

    /** The lock key itself: ordering and de-duplication use exactly what PostgreSQL locks. */
    record Key(int namespace, int hash) {
        static Key of(int namespace, UUID id) {
            return new Key(namespace, id.hashCode());
        }
    }

    static final Comparator<Key> ORDER = Comparator.comparingInt(Key::namespace).thenComparingInt(Key::hash);

    private final JdbcTemplate jdbc;

    public SlotWriteLocks(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Locks the doctor(s) (null and duplicates ignored) and the patient for the rest of the current transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lock(Collection<UUID> doctorIds, UUID patientId) {
        TreeSet<Key> keys = new TreeSet<>(ORDER);
        doctorIds.stream().filter(Objects::nonNull).forEach(id -> keys.add(Key.of(DOCTOR, id)));
        keys.add(Key.of(PATIENT, Objects.requireNonNull(patientId)));
        for (Key key : keys) {
            jdbc.queryForList("SELECT pg_advisory_xact_lock(?, ?)", key.namespace(), key.hash());
        }
    }
}
