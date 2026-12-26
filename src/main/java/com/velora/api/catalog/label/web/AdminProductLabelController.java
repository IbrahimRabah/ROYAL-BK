package com.velora.api.catalog.label.web;

import com.velora.api.catalog.label.dto.AdminProductLabelResponse;
import com.velora.api.catalog.label.dto.LabelledProductResponse;
import com.velora.api.catalog.label.dto.ProductLabelIdsRequest;
import com.velora.api.catalog.label.dto.ProductLabelSaveRequest;
import com.velora.api.catalog.label.service.ProductLabelService;
import com.velora.api.common.dto.PageResponse;
import com.velora.api.identity.security.UserPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Admin — Product labels", description = "Labels for groups of products. Requires ROLE_ADMIN.")
@SecurityRequirement(name = "bearerAuth")
@RestController
@RequestMapping("/api/v1/admin/product-labels")
public class AdminProductLabelController {

    private final ProductLabelService service;

    public AdminProductLabelController(ProductLabelService service) {
        this.service = service;
    }

    @Operation(summary = "Every label, in display order")
    @GetMapping
    public List<AdminProductLabelResponse> list() {
        return service.list();
    }

    @Operation(summary = "Create a label")
    @PostMapping
    public ResponseEntity<AdminProductLabelResponse> create(@Valid @RequestBody ProductLabelSaveRequest request,
                                                            @AuthenticationPrincipal UserPrincipal principal) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.create(request, principal.id()));
    }

    @Operation(summary = "Replace a label. Its products stay")
    @PutMapping("/{id}")
    public AdminProductLabelResponse update(@PathVariable Long id, @Valid @RequestBody ProductLabelSaveRequest request,
                                            @AuthenticationPrincipal UserPrincipal principal) {
        return service.update(id, request, principal.id());
    }

    @Operation(summary = "Switch on")
    @PostMapping("/{id}/on")
    public AdminProductLabelResponse on(@PathVariable Long id, @AuthenticationPrincipal UserPrincipal principal) {
        return service.setActive(id, true, principal.id());
    }

    @Operation(summary = "Switch off")
    @PostMapping("/{id}/off")
    public AdminProductLabelResponse off(@PathVariable Long id, @AuthenticationPrincipal UserPrincipal principal) {
        return service.setActive(id, false, principal.id());
    }

    @Operation(summary = "Delete a label", description = "Its products only lose the label.")
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id, @AuthenticationPrincipal UserPrincipal principal) {
        service.delete(id, principal.id());
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Put the labels in order", description = "The ids in the order wanted.")
    @PutMapping("/reorder")
    public Map<String, Integer> reorder(@Valid @RequestBody ProductLabelIdsRequest request,
                                        @AuthenticationPrincipal UserPrincipal principal) {
        return Map.of("reordered", service.reorder(request.ids(), principal.id()));
    }

    @Operation(summary = "The products under a label, newest first", description = "Drafts included, archived ones not.")
    @GetMapping("/{id}/products")
    public PageResponse<LabelledProductResponse> products(@PathVariable Long id,
                                                          @RequestParam(defaultValue = "0") int page,
                                                          @RequestParam(defaultValue = "20") int size) {
        return service.products(id, page, size);
    }

    @Operation(summary = "Put products under a label", description = "A product that already has it is left as it is.")
    @PostMapping("/{id}/products")
    public AdminProductLabelResponse addProducts(@PathVariable Long id, @Valid @RequestBody ProductLabelIdsRequest request,
                                                 @AuthenticationPrincipal UserPrincipal principal) {
        return service.addProducts(id, request.ids(), principal.id());
    }

    @Operation(summary = "Take a product out of a label")
    @DeleteMapping("/{id}/products/{productId}")
    public AdminProductLabelResponse removeProduct(@PathVariable Long id, @PathVariable Long productId,
                                                   @AuthenticationPrincipal UserPrincipal principal) {
        return service.removeProduct(id, productId, principal.id());
    }
}
