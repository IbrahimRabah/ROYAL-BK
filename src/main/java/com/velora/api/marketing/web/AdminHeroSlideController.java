package com.velora.api.marketing.web;

import com.velora.api.identity.security.UserPrincipal;
import com.velora.api.marketing.dto.AdminHeroSlideResponse;
import com.velora.api.marketing.dto.HeroSlideReorderRequest;
import com.velora.api.marketing.dto.HeroSlideSaveRequest;
import com.velora.api.marketing.service.HeroSlideService;
import com.velora.api.marketing.service.HeroSlideService.ImageKind;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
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
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@Tag(name = "Admin — Home slider", description = "The slides at the top of the home page. Requires ROLE_ADMIN.")
@SecurityRequirement(name = "bearerAuth")
@RestController
@RequestMapping("/api/v1/admin/hero-slides")
public class AdminHeroSlideController {

    private final HeroSlideService service;

    public AdminHeroSlideController(HeroSlideService service) {
        this.service = service;
    }

    @Operation(summary = "Every slide, in play order", description = "`showingNow` says whether visitors see it now.")
    @GetMapping
    public List<AdminHeroSlideResponse> list() {
        return service.list();
    }

    @Operation(summary = "Create a slide", description = "Upload its picture afterwards: a slide without one is not shown.")
    @PostMapping
    public ResponseEntity<AdminHeroSlideResponse> create(@Valid @RequestBody HeroSlideSaveRequest request,
                                                         @AuthenticationPrincipal UserPrincipal principal) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.create(request, principal.id()));
    }

    @Operation(summary = "Replace a slide's words, link and dates")
    @PutMapping("/{id}")
    public AdminHeroSlideResponse update(@PathVariable Long id, @Valid @RequestBody HeroSlideSaveRequest request,
                                         @AuthenticationPrincipal UserPrincipal principal) {
        return service.update(id, request, principal.id());
    }

    @Operation(summary = "Switch on")
    @PostMapping("/{id}/on")
    public AdminHeroSlideResponse on(@PathVariable Long id, @AuthenticationPrincipal UserPrincipal principal) {
        return service.setActive(id, true, principal.id());
    }

    @Operation(summary = "Switch off")
    @PostMapping("/{id}/off")
    public AdminHeroSlideResponse off(@PathVariable Long id, @AuthenticationPrincipal UserPrincipal principal) {
        return service.setActive(id, false, principal.id());
    }

    @Operation(summary = "Delete, with its pictures")
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id, @AuthenticationPrincipal UserPrincipal principal) {
        service.delete(id, principal.id());
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Put the slides in the order they play", description = "The ids in the order wanted.")
    @PutMapping("/reorder")
    public Map<String, Integer> reorder(@Valid @RequestBody HeroSlideReorderRequest request,
                                        @AuthenticationPrincipal UserPrincipal principal) {
        return Map.of("reordered", service.reorder(request.ids(), principal.id()));
    }

    @Operation(summary = "Upload a picture",
            description = "JPEG, PNG, WebP or AVIF, up to 5 MB. `kind`: DESKTOP (1600x533, 3:1) or MOBILE (optional, "
                    + "the same 3:1 shape at 1200x400). Replaces the one there.")
    @PostMapping(value = "/{id}/image", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public AdminHeroSlideResponse uploadImage(@PathVariable Long id,
                                              @RequestParam(defaultValue = "DESKTOP") ImageKind kind,
                                              @RequestPart("file") MultipartFile file,
                                              @AuthenticationPrincipal UserPrincipal principal) {
        return service.setImage(id, kind, file, principal.id());
    }

    @Operation(summary = "Remove a picture")
    @DeleteMapping("/{id}/image")
    public AdminHeroSlideResponse removeImage(@PathVariable Long id,
                                              @RequestParam(defaultValue = "DESKTOP") ImageKind kind,
                                              @AuthenticationPrincipal UserPrincipal principal) {
        return service.removeImage(id, kind, principal.id());
    }
}
