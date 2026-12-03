package com.cslm.export;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * Turns a list of rows into a downloadable CSV response - used by the /export endpoints
 * (certificates, secrets, upcoming expirations) so auditors/risk committees can get the
 * inventory as a file without going through the UI.
 */
public final class CsvExporter {

    private static final DateTimeFormatter FILE_DATE = DateTimeFormatter.ofPattern("yyyyMMdd");

    private CsvExporter() {
    }

    /** Null-safe stringification for a CSV cell - every DTO field funnels through this. */
    public static String cell(Object value) {
        return value == null ? "" : value.toString();
    }

    public static byte[] toCsv(List<String> headers, List<List<String>> rows) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            // UTF-8 BOM: without it, Excel on Windows opens the file as if it were
            // Windows-1252 and mangles any accented character (ambiente, vencimiento, ...).
            out.write(0xEF);
            out.write(0xBB);
            out.write(0xBF);
            out.write(toLine(headers).getBytes(StandardCharsets.UTF_8));
            for (List<String> row : rows) {
                out.write(toLine(row).getBytes(StandardCharsets.UTF_8));
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }

    /** Wraps CSV bytes as an attachment response, named "<baseName>_<yyyyMMdd>.csv". */
    public static ResponseEntity<byte[]> asAttachment(byte[] csv, String baseName) {
        String fileName = baseName + "_" + LocalDate.now().format(FILE_DATE) + ".csv";
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("text/csv; charset=UTF-8"))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(fileName).build().toString())
                .body(csv);
    }

    private static String toLine(List<String> values) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(escape(values.get(i)));
        }
        sb.append("\r\n");
        return sb.toString();
    }

    private static String escape(String value) {
        if (value == null) {
            return "";
        }
        boolean needsQuoting = value.contains(",") || value.contains("\"") || value.contains("\n") || value.contains("\r");
        if (!needsQuoting) {
            return value;
        }
        return "\"" + value.replace("\"", "\"\"") + "\"";
    }
}
