package com.cabinet.scheduling.service;

import com.cabinet.scheduling.domain.Appointment;
import com.cabinet.scheduling.domain.AppointmentRepository;
import com.cabinet.scheduling.domain.AppointmentStatus;
import com.cabinet.scheduling.domain.Unavailability;
import com.cabinet.scheduling.domain.UnavailabilityRepository;
import com.cabinet.scheduling.domain.WorkingHours;
import com.cabinet.scheduling.domain.WorkingHoursRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Computes a doctor's slot grid from the weekly working hours (local times in the practice timezone): inside each
 * working interval, slots start at the interval start and step by the doctor's appointment duration; a slot must fit
 * entirely in the interval (breaks are the gaps). Unavailability periods and occupying appointments remove slots.
 * The database constraints remain the final authority on overlaps.
 */
@Service
public class SlotService {

    private final WorkingHoursRepository workingHours;
    private final UnavailabilityRepository unavailability;
    private final AppointmentRepository appointments;
    private final Clock clock;
    private final ZoneId zone;

    public SlotService(WorkingHoursRepository workingHours, UnavailabilityRepository unavailability,
                       AppointmentRepository appointments, Clock clock, ZoneId practiceZone) {
        this.workingHours = workingHours;
        this.unavailability = unavailability;
        this.appointments = appointments;
        this.clock = clock;
        this.zone = practiceZone;
    }

    public record Slot(Instant start, Instant end) {
        boolean overlaps(Instant otherStart, Instant otherEnd) {
            return start.isBefore(otherEnd) && end.isAfter(otherStart);
        }
    }

    /** Free slots of a doctor within [from, to) and within the caller's booking window. */
    @Transactional(readOnly = true)
    public List<Slot> freeSlots(UUID doctorId, int durationMinutes, Instant from, Instant to, BookingWindow window) {
        Instant now = clock.instant();
        Instant start = max(from, window.earliest(now));
        Instant end = min(to, window.latest(now).plusSeconds(durationMinutes * 60L));
        if (!start.isBefore(end)) {
            return List.of();
        }
        List<Unavailability> blocked = unavailability.findOverlapping(doctorId, start, end);
        List<Appointment> busy = appointments.findOverlapping(doctorId, start, end, AppointmentStatus.OCCUPYING);
        return grid(doctorId, durationMinutes, start, end).stream()
                .filter(s -> !s.start().isBefore(start) && !s.end().isAfter(end))
                .filter(s -> window.contains(s.start(), now))
                .filter(s -> blocked.stream().noneMatch(u -> s.overlaps(u.getStartAt(), u.getEndAt())))
                .filter(s -> busy.stream().noneMatch(a -> s.overlaps(a.getStartAt(), a.getEndAt())))
                .toList();
    }

    /**
     * Whether {@code start} is a bookable slot start for this doctor: on the grid, inside the booking window, not in
     * an unavailability. Overlaps with other appointments are left to the database constraints.
     */
    @Transactional(readOnly = true)
    public boolean isBookable(UUID doctorId, int durationMinutes, Instant start, BookingWindow window) {
        if (!window.contains(start, clock.instant())) {
            return false;
        }
        Instant end = start.plusSeconds(durationMinutes * 60L);
        boolean onGrid = grid(doctorId, durationMinutes, start.minusSeconds(86_400), end.plusSeconds(86_400)).stream()
                .anyMatch(s -> s.start().equals(start) && s.end().equals(end));
        return onGrid && unavailability.findOverlapping(doctorId, start, end).isEmpty();
    }

    /** All grid slots of the local days touching [from, to). */
    List<Slot> grid(UUID doctorId, int durationMinutes, Instant from, Instant to) {
        Map<Integer, List<WorkingHours>> byDay = workingHours.findByDoctorIdOrderByDayOfWeekAscStartTimeAsc(doctorId)
                .stream().collect(Collectors.groupingBy(WorkingHours::getDayOfWeek));
        List<Slot> slots = new ArrayList<>();
        LocalDate last = to.atZone(zone).toLocalDate();
        for (LocalDate day = from.atZone(zone).toLocalDate(); !day.isAfter(last); day = day.plusDays(1)) {
            for (WorkingHours interval : byDay.getOrDefault(day.getDayOfWeek().getValue(), List.of())) {
                ZonedDateTime slotStart = ZonedDateTime.of(day, interval.getStartTime(), zone);
                ZonedDateTime intervalEnd = ZonedDateTime.of(day, interval.getEndTime(), zone);
                while (!slotStart.plusMinutes(durationMinutes).isAfter(intervalEnd)) {
                    ZonedDateTime slotEnd = slotStart.plusMinutes(durationMinutes);
                    slots.add(new Slot(slotStart.toInstant(), slotEnd.toInstant()));
                    slotStart = slotEnd;
                }
            }
        }
        return slots;
    }

    private static Instant max(Instant a, Instant b) {
        return a.isAfter(b) ? a : b;
    }

    private static Instant min(Instant a, Instant b) {
        return a.isBefore(b) ? a : b;
    }
}
