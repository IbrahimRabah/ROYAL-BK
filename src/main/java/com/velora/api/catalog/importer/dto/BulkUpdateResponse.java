package com.velora.api.catalog.importer.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * What an update sheet would change (preview) or did change (apply).
 *
 * <p>Row statuses: CHANGE, CHANGE_WARNING (it changes, read the messages first), UNCHANGED (every filled cell
 * already matches the catalogue), ERROR (the whole row is skipped). Rows with nothing but a SKU are left out.
 */
@Schema(description = "Bulk update from the product template: one line per row that has something filled")
public record BulkUpdateResponse(
        boolean applied,
        int changed,
        int unchanged,
        int errors,
        int warnings,
        List<Row> rows
) {

    @Schema(description = "One product of the sheet")
    public record Row(
            @Schema(description = "Row in the main sheet; absent when the SKU is only in the SEO sheet")
            Integer rowNo,
            @Schema(description = "Row in the SEO sheet, if any") Integer seoRowNo,
            String sku,
            Long productId,
            String productName,
            @Schema(allowableValues = {"CHANGE", "CHANGE_WARNING", "UNCHANGED", "ERROR"}) String status,
            List<Change> changes,
            List<ImportMessage> messages
    ) {
    }

    @Schema(description = "One value that moves. Long texts are shortened for display")
    public record Change(
            @Schema(description = "The key of the value, as in ImportMessage.field", example = "price") String field,
            @Schema(description = "The header of its column in the sheet") String column,
            @Schema(description = "The cell it came from", example = "AG5") String cell,
            @Schema(description = "The value on the site now; null when it is empty") String before,
            @Schema(description = "The new value; null when it is removed") String after
    ) {
    }
}
