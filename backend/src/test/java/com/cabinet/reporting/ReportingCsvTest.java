package com.cabinet.reporting;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class ReportingCsvTest {

    @Test
    void formulasAreNeutralisedAndCellsQuoted() {
        assertThat(ReportingCsv.cell("=1+1")).isEqualTo("'=1+1");
        assertThat(ReportingCsv.cell("+33")).isEqualTo("'+33");
        assertThat(ReportingCsv.cell("-2")).isEqualTo("'-2");
        assertThat(ReportingCsv.cell("@SUM(A1)")).isEqualTo("'@SUM(A1)");
        assertThat(ReportingCsv.cell("\tx")).isEqualTo("'\tx");
        assertThat(ReportingCsv.cell("a;b")).isEqualTo("\"a;b\"");
        assertThat(ReportingCsv.cell("say \"hi\"")).isEqualTo("\"say \"\"hi\"\"\"");
        assertThat(ReportingCsv.cell("line\nbreak")).isEqualTo("\"line\nbreak\"");
        assertThat(ReportingCsv.cell(null)).isEmpty();
        assertThat(ReportingCsv.cell("")).isEmpty();
    }

    @Test
    void numbersDatesAndBooleansAreWrittenAsValues() {
        assertThat(ReportingCsv.cell(new BigDecimal("120.500"))).isEqualTo("120.500");
        assertThat(ReportingCsv.cell(new BigDecimal("1E+3"))).isEqualTo("1000");
        assertThat(ReportingCsv.cell(-5L)).isEqualTo("-5");
        assertThat(ReportingCsv.cell(true)).isEqualTo("true");
        assertThat(ReportingCsv.cell(LocalDate.of(2025, 3, 1))).isEqualTo("2025-03-01");
    }

    @Test
    void theFileHasABomSemicolonsAndCrlf() {
        ReportingCsv csv = new ReportingCsv();
        csv.header("a", "b");
        csv.row(1L, "x;y");
        assertThat(new String(csv.bytes(), StandardCharsets.UTF_8)).isEqualTo("﻿a;b\r\n1;\"x;y\"\r\n");
        assertThat(csv.rows()).isEqualTo(1);
    }
}
