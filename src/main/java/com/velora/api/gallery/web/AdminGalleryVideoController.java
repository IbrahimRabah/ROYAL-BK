package com.velora.api.gallery.web;

import com.velora.api.gallery.dto.AdminGalleryVideoResponse;
import com.velora.api.gallery.dto.GalleryVideoReorderRequest;
import com.velora.api.gallery.dto.GalleryVideoSaveRequest;
import com.velora.api.gallery.service.GalleryVideoService;
import com.velora.api.gallery.service.GalleryVideoService.FileKind;
import com.velora.api.identity.security.UserPrincipal;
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
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@Tag(name = "Admin — Showroom photos and videos", description = "The «معرضنا» page. Requires ROLE_ADMIN.")
@SecurityRequirement(name = "bearerAuth")
@RestController
@RequestMapping("/api/v1/admin/gallery/videos")
public class AdminGalleryVideoController {

    private final GalleryVideoService service;

    public AdminGalleryVideoController(GalleryVideoService service) {
        this.service = service;
    }

    @Operation(summary = "Every photo and video, in page order", description = "`showing` says whether visitors see it.")
    @GetMapping
    public List<AdminGalleryVideoResponse> list() {
        return service.list();
    }

    @Operation(summary = "Create an entry", description = "Title and category are optional. Upload its video or photo "
            + "afterwards: an entry without one is not shown.")
    @PostMapping
    public ResponseEntity<AdminGalleryVideoResponse> create(@Valid @RequestBody GalleryVideoSaveRequest request,
                                                            @AuthenticationPrincipal UserPrincipal principal) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.create(request, principal.id()));
    }

    @Operation(summary = "Replace an entry's title, text, category and switch")
    @PutMapping("/{id}")
    public AdminGalleryVideoResponse update(@PathVariable Long id, @Valid @RequestBody GalleryVideoSaveRequest request,
                                            @AuthenticationPrincipal UserPrincipal principal) {
        return service.update(id, request, principal.id());
    }

    @Operation(summary = "Switch on")
    @PostMapping("/{id}/on")
    public AdminGalleryVideoResponse on(@PathVariable Long id, @AuthenticationPrincipal UserPrincipal principal) {
        return service.setActive(id, true, principal.id());
    }

    @Operation(summary = "Switch off")
    @PostMapping("/{id}/off")
    public AdminGalleryVideoResponse off(@PathVariable Long id, @AuthenticationPrincipal UserPrincipal principal) {
        return service.setActive(id, false, principal.id());
    }

    @Operation(summary = "Delete, with its files")
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id, @AuthenticationPrincipal UserPrincipal principal) {
        service.delete(id, principal.id());
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Put the entries in page order", description = "The ids in the order wanted.")
    @PutMapping("/reorder")
    public Map<String, Integer> reorder(@Valid @RequestBody GalleryVideoReorderRequest request,
                                        @AuthenticationPrincipal UserPrincipal principal) {
        return Map.of("reordered", service.reorder(request.ids(), principal.id()));
    }

    @Operation(summary = "Upload the video", description = "MP4, MOV or WebM, up to 200 MB, checked by its bytes. "
            + "Replaces the one there.")
    @PostMapping(value = "/{id}/video", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public AdminGalleryVideoResponse uploadVideo(@PathVariable Long id, @RequestPart("file") MultipartFile file,
                                                 @AuthenticationPrincipal UserPrincipal principal) {
        return service.setFile(id, FileKind.VIDEO, file, principal.id());
    }

    @Operation(summary = "Upload a photo", description = "JPEG, PNG, WebP or AVIF, up to 5 MB. The entry becomes a "
            + "photo: a video and its cover picture there before are removed.")
    @PostMapping(value = "/{id}/image", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public AdminGalleryVideoResponse uploadImage(@PathVariable Long id, @RequestPart("file") MultipartFile file,
                                                 @AuthenticationPrincipal UserPrincipal principal) {
        return service.setFile(id, FileKind.IMAGE, file, principal.id());
    }

    @Operation(summary = "Upload the cover picture", description = "JPEG, PNG, WebP or AVIF, up to 5 MB, 16:9 "
            + "(1280x720). Shown before the video plays. Replaces the one there.")
    @PostMapping(value = "/{id}/poster", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public AdminGalleryVideoResponse uploadPoster(@PathVariable Long id, @RequestPart("file") MultipartFile file,
                                                  @AuthenticationPrincipal UserPrincipal principal) {
        return service.setFile(id, FileKind.POSTER, file, principal.id());
    }

    @Operation(summary = "Remove the cover picture")
    @DeleteMapping("/{id}/poster")
    public AdminGalleryVideoResponse removePoster(@PathVariable Long id,
                                                  @AuthenticationPrincipal UserPrincipal principal) {
        return service.removePoster(id, principal.id());
    }
}
