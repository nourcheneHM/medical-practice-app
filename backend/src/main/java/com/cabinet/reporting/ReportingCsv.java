package com.cabinet.reporting;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;

/**
 * CSV writer of the reporting export: UTF-8 with a byte order mark, {@code ;} separator, CRLF, RFC 4180 quoting, and
 * protection against spreadsheet formula injection (a cell starting with {@code = + - @}, a tab or a carriage return
 * is prefixed with an apostrophe). Numbers are written in plain notation with a dot.
 */
final class ReportingCsv {

    private final StringBuilder out = new StringBuilder("﻿");
    private int rows;

    void header(String... names) {
        line((Object[]) names);
    }

    void row(Object... values) {
        line(values);
        rows++;
    }

    int rows() {
        return rows;
    }

    byte[] bytes() {
        return out.toString().getBytes(StandardCharsets.UTF_8);
    }

    private void line(Object... values) {
        for (int i = 0; i < values.length; i++) {
            if (i > 0) {
                out.append(';');
            }
            out.append(cell(values[i]));
        }
        out.append("\r\n");
    }

    static String cell(Object value) {
        if (value == null) {
            return "";
        }
        if (value instanceof BigDecimal d) {
            return d.toPlainString(); // numbers are never formula-prefixed: a negative number stays a number
        }
        if (value instanceof Number || value instanceof Boolean) {
            return value.toString();
        }
        String text = value.toString();
        if (text.isEmpty()) {
            return "";
        }
        char first = text.charAt(0);
        if (first == '=' || first == '+' || first == '-' || first == '@' || first == '\t' || first == '\r') {
            text = "'" + text;
        }
        if (text.indexOf(';') >= 0 || text.indexOf('"') >= 0 || text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0) {
            return "\"" + text.replace("\"", "\"\"") + "\"";
        }
        return text;
    }
}
