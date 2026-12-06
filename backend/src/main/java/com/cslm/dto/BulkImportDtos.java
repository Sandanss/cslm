package com.cslm.dto;

import java.util.List;

public class BulkImportDtos {

    // One problem found while validating a row, before anything is persisted - the whole
    // file is validated up front so either everything in it is imported, or nothing is
    // (see CertificateBulkImportService), and the user gets every mistake at once instead
    // of fixing one and re-uploading repeatedly.
    public record BulkImportError(String sheet, int rowNumber, String message) {}

    public record BulkImportResult(
            boolean success,
            int certificatesCreated,
            int applicationLinksCreated,
            List<BulkImportError> errors
    ) {}
}
