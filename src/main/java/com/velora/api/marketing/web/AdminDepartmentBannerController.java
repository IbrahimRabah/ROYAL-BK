package com.velora.api.marketing.web;

import com.velora.api.identity.security.UserPrincipal;
import com.velora.api.marketing.domain.Department;
import com.velora.api.marketing.dto.AdminDepartmentBannerResponse;
import com.velora.api.marketing.dto.DepartmentBannerSaveRequest;
import com.velora.api.marketing.service.DepartmentBannerService;
import com.velora.api.marketing.service.DepartmentBannerService.ImageKind;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@Tag(name = "Admin — Department banners",
        description = "The furniture and architectural banners of the home page. Requires ROLE_ADMIN.")
@SecurityRequirement(name = "bearerAuth")
@RestController
@RequestMapping("/api/v1/admin/department-banners")
public class AdminDepartmentBannerController {

    private final DepartmentBannerService service;

    public AdminDepartmentBannerController(DepartmentBannerService service) {
        this.service = service;
    }

    @Operation(summary = "Both banners", description = "A null field shows the storefront's built-in picture or words.")
    @GetMapping
    public List<AdminDepartmentBannerResponse> list() {
        return service.list();
    }

    @Operation(summary = "Replace a banner's words", description = "A blank one goes back to the built-in words.")
    @PutMapping("/{department}")
    public AdminDepartmentBannerResponse update(@PathVariable Department department,
                                                @Valid @RequestBody DepartmentBannerSaveRequest request,
                                                @AuthenticationPrincipal UserPrincipal principal) {
        return service.update(department, request, principal.id());
    }

    @Operation(summary = "Upload a picture", description = "JPEG, PNG, WebP or AVIF, up to 5 MB. `kind`: DESKTOP "
            + "(1680x640, 21:8) or MOBILE (optional, 4:3, 1200x900). Replaces the one there.")
    @PostMapping(value = "/{department}/image", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public AdminDepartmentBannerResponse uploadImage(@PathVariable Department department,
                                                     @RequestParam(defaultValue = "DESKTOP") ImageKind kind,
                                                     @RequestPart("file") MultipartFile file,
                                                     @AuthenticationPrincipal UserPrincipal principal) {
        return service.setImage(department, kind, file, principal.id());
    }

    @Operation(summary = "Remove an uploaded picture: the built-in one comes back")
    @DeleteMapping("/{department}/image")
    public AdminDepartmentBannerResponse removeImage(@PathVariable Department department,
                                                     @RequestParam(defaultValue = "DESKTOP") ImageKind kind,
                                                     @AuthenticationPrincipal UserPrincipal principal) {
        return service.removeImage(department, kind, principal.id());
    }
}
