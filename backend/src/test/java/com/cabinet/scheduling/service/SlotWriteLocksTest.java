package com.cabinet.scheduling.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

/** Lock order: one global order (doctors before patients, then by lock key), duplicates taken once. */
class SlotWriteLocksTest {

    private final List<List<Object>> taken = new ArrayList<>();
    private final SlotWriteLocks locks;

    SlotWriteLocksTest() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        doAnswer(call -> {
            taken.add(Arrays.asList((Object[]) call.getRawArguments()[1]));
            return List.of();
        }).when(jdbc).queryForList(anyString(), org.mockito.ArgumentMatchers.<Object>any(),
                org.mockito.ArgumentMatchers.<Object>any());
        locks = new SlotWriteLocks();
        ReflectionTestUtils.setField(locks, "jdbc", jdbc);
    }

    private List<List<Object>> lockAndCollect(List<UUID> doctors, UUID patient) {
        taken.clear();
        locks.lock(doctors, patient);
        return List.copyOf(taken);
    }

    @Test
    void doctorsFirstThenPatientInKeyOrderWhateverTheInputOrder() {
        UUID d1 = UUID.randomUUID();
        UUID d2 = UUID.randomUUID();
        UUID p = UUID.randomUUID();

        List<List<Object>> forward = lockAndCollect(List.of(d1, d2), p);
        List<List<Object>> backward = lockAndCollect(List.of(d2, d1), p);

        assertThat(forward).isEqualTo(backward).hasSize(3);
        assertThat(forward.get(0).get(0)).isEqualTo(SlotWriteLocks.DOCTOR);
        assertThat(forward.get(1).get(0)).isEqualTo(SlotWriteLocks.DOCTOR);
        assertThat(forward.get(2)).containsExactly(SlotWriteLocks.PATIENT, p.hashCode());
        assertThat((int) forward.get(0).get(1)).isLessThan((int) forward.get(1).get(1));
    }

    @Test
    void theSameDoctorTwiceIsLockedOnce() {
        UUID d = UUID.randomUUID();
        UUID p = UUID.randomUUID();
        assertThat(lockAndCollect(List.of(d, d), p))
                .containsExactly(List.of(SlotWriteLocks.DOCTOR, d.hashCode()), List.of(SlotWriteLocks.PATIENT,
                        p.hashCode()));
    }
}
