package com.cabinet.reporting.check;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The database side of the identity mapping, as printed by {@code docker/postgres/reporting/list-metabase-users.sh}:
 * {@code --csv} (personal reporting roles and their mapping) and {@code --staff} (ADMIN, DOCTOR and SECRETARY accounts).
 */
public record Provisioning(List<Mapping> mappings, List<Staff> staff) {

    /** One personal reporting role. {@code mappingOk}: role, group, mapping, enabled account and role all agree. */
    public record Mapping(String pgRole, String group, String kind, String email, String appRole, boolean enabled,
                          boolean mappingOk, int sessions) {
        public String schema() {
            return "DOCTOR".equals(kind) ? "reporting_doctor" : "reporting_secretary";
        }
    }

    public record Staff(String email, String role, boolean enabled, String firstName, String lastName) {
    }

    public static Provisioning parse(String mappingsCsv, String staffCsv) {
        List<Mapping> mappings = new ArrayList<>();
        for (String line : lines(mappingsCsv)) {
            String[] f = line.split(";", -1);
            if (f.length != 8) {
                throw new IllegalArgumentException("unexpected provisioning line (8 fields expected)");
            }
            mappings.add(new Mapping(f[0], f[1], f[2], f[3].toLowerCase(Locale.ROOT), f[4], bool(f[5]), bool(f[6]),
                    Integer.parseInt(f[7])));
        }
        List<Staff> staff = new ArrayList<>();
        for (String line : lines(staffCsv)) {
            String[] f = line.split(";", -1);
            if (f.length != 5) {
                throw new IllegalArgumentException("unexpected staff line (5 fields expected)");
            }
            staff.add(new Staff(f[0].toLowerCase(Locale.ROOT), f[1], bool(f[2]), f[3], f[4]));
        }
        return new Provisioning(List.copyOf(mappings), List.copyOf(staff));
    }

    private static List<String> lines(String text) {
        return text == null ? List.of() : text.lines().map(String::strip).filter(l -> !l.isEmpty()).toList();
    }

    private static boolean bool(String s) {
        return "t".equals(s) || "true".equals(s);
    }
}
