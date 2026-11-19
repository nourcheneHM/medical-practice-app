package com.cabinet.scheduling;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cabinet.common.security.Role;
import com.cabinet.support.SchedulingTestSupport;
import com.cabinet.user.domain.UserAccount;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Working hours are local times (Africa/Tunis) stored exactly as entered, whatever the JVM's default time zone
 * (bug fix after Phase 6: they used to be shifted by the JVM's UTC offset, so a day starting at 00:00 was refused).
 */
class WorkingHoursTimeIT extends SchedulingTestSupport {

    private String secretary;
    private UserAccount doctor;

    @BeforeEach
    void setUpDoctor() {
        secretary = bearer(activeUser(Role.SECRETARY));
        doctor = doctor();
    }

    private ResultActions saveWeek(String json) throws Exception {
        return mvc.perform(authed(put("/api/v1/doctors/" + doctor.getId() + "/working-hours"), secretary)
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    /** The whole week with the same intervals ({@code "00:00-23:50"}, ...). */
    private static String everyDay(String... intervals) {
        List<String> items = new ArrayList<>();
        for (int day = 1; day <= 7; day++) {
            for (String interval : intervals) {
                String[] t = interval.split("-");
                items.add("{\"dayOfWeek\":" + day + ",\"startTime\":\"" + t[0] + "\",\"endTime\":\"" + t[1] + "\"}");
            }
        }
        return "[" + String.join(",", items) + "]";
    }

    /** Raw column values as PostgreSQL holds them, e.g. "1 00:00:00-23:50:00". */
    private List<String> stored() {
        return jdbc.queryForList("""
                SELECT day_of_week || ' ' || start_time::text || '-' || end_time::text
                  FROM doctor_working_hours WHERE doctor_id = ? ORDER BY day_of_week, start_time
                """, String.class, doctor.getId());
    }

    private List<String> returned() throws Exception {
        MvcResult r = mvc.perform(authed(get("/api/v1/doctors/" + doctor.getId() + "/working-hours"), secretary))
                .andExpect(status().isOk()).andReturn();
        List<Map<String, Object>> rows = read(r, "$");
        return rows.stream().map(w -> w.get("dayOfWeek") + " " + w.get("startTime") + "-" + w.get("endTime")).toList();
    }

    private static List<String> expected(String... intervals) {
        List<String> rows = new ArrayList<>();
        for (int day = 1; day <= 7; day++) {
            for (String interval : intervals) {
                String[] t = interval.split("-");
                rows.add(day + " " + t[0] + ":00-" + t[1] + ":00");
            }
        }
        return rows;
    }

    private List<Map<String, String>> slots(Instant from, Instant to) throws Exception {
        MvcResult r = mvc.perform(authed(get("/api/v1/doctors/" + doctor.getId() + "/slots")
                .param("from", from.toString()).param("to", to.toString()), secretary))
                .andExpect(status().isOk()).andReturn();
        return read(r, "$");
    }

    @Test
    void aDayStartingAtMidnightIsAcceptedAndStoredAsEntered() throws Exception {
        saveWeek(everyDay("00:00-23:50")).andExpect(status().isOk());
        assertThat(stored()).isEqualTo(expected("00:00-23:50"));
        assertThat(returned()).isEqualTo(expected("00:00-23:50"));
    }

    @Test
    void ordinaryHoursAreStoredWithoutShift() throws Exception {
        saveWeek(everyDay("08:00-12:00", "13:00-18:00")).andExpect(status().isOk());
        assertThat(stored()).isEqualTo(expected("08:00-12:00", "13:00-18:00"));
        assertThat(returned()).isEqualTo(expected("08:00-12:00", "13:00-18:00"));
    }

    @Test
    void storedAndReturnedValuesDoNotDependOnTheJvmTimeZone() throws Exception {
        TimeZone original = TimeZone.getDefault();
        List<List<Map<String, String>>> slotsPerZone = new ArrayList<>();
        Instant from = at(2, "00:00");
        Instant to = at(2, "12:00");
        try {
            for (String zone : List.of("Asia/Tokyo", "America/Sao_Paulo", "UTC", "Africa/Tunis")) {
                TimeZone.setDefault(TimeZone.getTimeZone(zone));
                saveWeek(everyDay("00:00-09:00", "10:30-23:50")).andExpect(status().isOk());
                assertThat(stored()).as(zone).isEqualTo(expected("00:00-09:00", "10:30-23:50"));
                assertThat(returned()).as(zone).isEqualTo(expected("00:00-09:00", "10:30-23:50"));
                slotsPerZone.add(slots(from, to));
            }
        } finally {
            TimeZone.setDefault(original);
        }
        assertThat(slotsPerZone).allSatisfy(s -> assertThat(s).isEqualTo(slotsPerZone.getFirst()));
    }

    @Test
    void slotsStartAtMidnightLocalTimeAndCanBeBooked() throws Exception {
        saveWeek(everyDay("00:00-23:50")).andExpect(status().isOk());
        Instant midnight = at(2, "00:00");   // 00:00 Africa/Tunis = 23:00Z the day before
        List<Map<String, String>> free = slots(midnight, at(2, "02:00"));
        assertThat(Instant.parse(free.getFirst().get("start"))).isEqualTo(midnight);
        book(secretary, doctor.getId(), patientProfile().getId(), midnight).andExpect(status().isCreated());
    }

    @Test
    void anIntervalEndingAt2359KeepsEverySlotInsideTheDay() throws Exception {
        saveWeek(everyDay("20:00-23:59")).andExpect(status().isOk());
        assertThat(stored()).isEqualTo(expected("20:00-23:59"));
        List<Map<String, String>> free = slots(at(2, "00:00"), at(3, "00:00"));
        assertThat(free).isNotEmpty();
        Instant endOfDay = LocalDate.now(TUNIS).plusDays(2).atTime(23, 59).atZone(TUNIS).toInstant();
        assertThat(free).allSatisfy(s -> {
            assertThat(Instant.parse(s.get("start"))).isAfterOrEqualTo(at(2, "20:00"));
            assertThat(Instant.parse(s.get("end"))).isBeforeOrEqualTo(endOfDay);
        });
    }

    @Test
    void invalidIntervalsAreStillRefused() throws Exception {
        saveWeek("[{\"dayOfWeek\":1,\"startTime\":\"10:00\",\"endTime\":\"10:00\"}]").andExpect(status().isBadRequest());
        saveWeek("[{\"dayOfWeek\":1,\"startTime\":\"12:00\",\"endTime\":\"08:00\"}]").andExpect(status().isBadRequest());
        saveWeek("[{\"dayOfWeek\":1,\"startTime\":\"08:00\",\"endTime\":\"12:00\"},"
                + "{\"dayOfWeek\":1,\"startTime\":\"11:00\",\"endTime\":\"13:00\"}]").andExpect(status().isBadRequest());
        assertThat(stored()).isEmpty();
    }
}
