package com.cslm.export;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CsvExporterTest {

    @Test
    void cellIsNullSafe() {
        assertThat(CsvExporter.cell(null)).isEmpty();
        assertThat(CsvExporter.cell(42)).isEqualTo("42");
        assertThat(CsvExporter.cell(LocalDate.of(2027, 4, 20))).isEqualTo("2027-04-20");
    }

    @Test
    void toCsvStartsWithAUtf8BomSoExcelDetectsTheEncoding() {
        byte[] csv = CsvExporter.toCsv(List.of("A"), List.of(List.of("ñandú")));

        assertThat(csv[0] & 0xFF).isEqualTo(0xEF);
        assertThat(csv[1] & 0xFF).isEqualTo(0xBB);
        assertThat(csv[2] & 0xFF).isEqualTo(0xBF);
    }

    @Test
    void toCsvJoinsHeadersAndRowsWithCrlf() {
        byte[] csv = CsvExporter.toCsv(List.of("Nombre", "Ambiente"), List.of(
                List.of("api-prod", "PRODUCTION"),
                List.of("api-qa", "QA")
        ));

        String text = new String(csv, StandardCharsets.UTF_8).replace("﻿", "");
        assertThat(text).isEqualTo("Nombre,Ambiente\r\napi-prod,PRODUCTION\r\napi-qa,QA\r\n");
    }

    @Test
    void valuesContainingACommaAreQuoted() {
        byte[] csv = CsvExporter.toCsv(List.of("Notas"), List.of(List.of("renovar, antes de marzo")));

        String text = new String(csv, StandardCharsets.UTF_8).replace("﻿", "");
        assertThat(text).isEqualTo("Notas\r\n\"renovar, antes de marzo\"\r\n");
    }

    @Test
    void embeddedQuotesAreDoubledAndTheWholeValueIsQuoted() {
        byte[] csv = CsvExporter.toCsv(List.of("Notas"), List.of(List.of("dijo \"renovar ya\"")));

        String text = new String(csv, StandardCharsets.UTF_8).replace("﻿", "");
        assertThat(text).isEqualTo("Notas\r\n\"dijo \"\"renovar ya\"\"\"\r\n");
    }

    @Test
    void valuesContainingNewlinesAreQuoted() {
        byte[] csv = CsvExporter.toCsv(List.of("Notas"), List.of(List.of("linea 1\nlinea 2")));

        String text = new String(csv, StandardCharsets.UTF_8).replace("﻿", "");
        assertThat(text).isEqualTo("Notas\r\n\"linea 1\nlinea 2\"\r\n");
    }

    @Test
    void plainValuesAreNotQuoted() {
        byte[] csv = CsvExporter.toCsv(List.of("Nombre"), List.of(List.of("api-prod")));

        String text = new String(csv, StandardCharsets.UTF_8).replace("﻿", "");
        assertThat(text).isEqualTo("Nombre\r\napi-prod\r\n");
    }

    @Test
    void asAttachmentSetsCsvContentTypeAndADatedFileName() {
        byte[] csv = CsvExporter.toCsv(List.of("A"), List.of());

        ResponseEntity<byte[]> response = CsvExporter.asAttachment(csv, "certificates");

        assertThat(response.getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(response.getHeaders().getContentType().toString()).contains("text/csv");
        String expectedDate = LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMMdd"));
        assertThat(response.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION))
                .isEqualTo("attachment; filename=\"certificates_" + expectedDate + ".csv\"");
        assertThat(response.getBody()).isEqualTo(csv);
    }
}
