package com.velora.api.catalog.importer.web;

import com.velora.api.catalog.importer.dto.BulkUpdateResponse;
import com.velora.api.catalog.importer.service.BulkUpdateService;
import com.velora.api.common.exception.BusinessException;
import com.velora.api.common.exception.ErrorCode;
import com.velora.api.identity.security.UserPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.io.IOException;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@Tag(name = "Admin — Bulk update", description = "Update existing products from the product import template: "
        + "only the filled cells change. Requires ROLE_ADMIN.")
@SecurityRequirement(name = "bearerAuth")
@RestController
@RequestMapping("/api/v1/admin/bulk-update")
public class AdminBulkUpdateController {

    private final BulkUpdateService service;

    public AdminBulkUpdateController(BulkUpdateService service) {
        this.service = service;
    }

    @Operation(summary = "Preview an update sheet", description = "Step 1 of 2. Saves nothing.")
    @PostMapping(value = "/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public BulkUpdateResponse preview(@RequestPart("file") MultipartFile file) {
        return service.preview(bytes(file));
    }

    @Operation(summary = "Apply an update sheet",
            description = "Step 2 of 2. Send the same file again. Every row without an error is updated, in one "
                    + "transaction; rows with an error are skipped.")
    @PostMapping(value = "/apply", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public BulkUpdateResponse apply(@RequestPart("file") MultipartFile file,
                                    @AuthenticationPrincipal UserPrincipal principal) {
        return service.apply(bytes(file), principal == null ? null : principal.id());
    }

    private static byte[] bytes(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException(ErrorCode.FILE_REQUIRED);
        }
        String name = file.getOriginalFilename();
        if (name == null || !name.toLowerCase().endsWith(".xlsx")) {
            throw new BusinessException(ErrorCode.UNSUPPORTED_FILE_TYPE, "Only .xlsx files are accepted");
        }
        try {
            return file.getBytes();
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.FILE_REQUIRED, "The uploaded file could not be read");
        }
    }
}
