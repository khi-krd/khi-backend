package ak.dev.khi_backend.khi_app.api.about;

import ak.dev.khi_backend.khi_app.dto.ApiResponse;
import ak.dev.khi_backend.khi_app.dto.about.AboutDTOs;
import ak.dev.khi_backend.khi_app.dto.site.SiteContentDtos;
import ak.dev.khi_backend.khi_app.service.about.AboutService;
import ak.dev.khi_backend.khi_app.service.site.SiteContentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/**
 * AboutController — Tiptap-aware About endpoints.
 *
 * About carries no standalone media field — all visual media (image, video,
 * voice, document, or any other file) lives inside {@code ckbContent.body}
 * and {@code kmrContent.body} as Tiptap HTML. The frontend uploads each
 * file once via the shared {@code POST /api/v1/media/upload}, bakes the
 * returned URL into the editor, then submits the JSON body to this
 * controller. {@link ak.dev.khi_backend.khi_app.service.media.TiptapHtmlProcessor}
 * also acts as a safety net that rewrites any inline base64 payloads on save.
 */
@RestController
@RequestMapping("/api/v1/about")
@RequiredArgsConstructor
@Tag(name = "About", description = "Bilingual About pages with Tiptap bodies and structured stats")
public class AboutController {

    private final AboutService aboutService;
    private final SiteContentService siteContentService;

    /**
     * Feature / unfeature an About page.
     *
     * <p>Featuring makes the record LEAD the public About page — it is not a
     * homepage carousel slide and takes no share of the hero slide cap.</p>
     *
     * <p>{@code featureImageUrl} must be present (either already stored or sent
     * in this request) before the page can be featured: it becomes the About page
     * hero image, and About owns no cover to fall back on. Omitting the field
     * leaves the stored value alone; sending {@code ""} clears it.</p>
     *
     * <p>Ordinary page content, so SUPER_ADMIN may write it too — unlike the six
     * carousel toggles, which stay ADMIN-only.</p>
     */
    @Operation(summary = "Feature / unfeature an About page on the About page (ADMIN, SUPER_ADMIN)")
    @PatchMapping("/{id}/featured")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
    public ResponseEntity<Void> setFeatured(
            @PathVariable Long id,
            @RequestBody(required = false) SiteContentDtos.FeaturedRequest request) {
        siteContentService.setAboutFeatured(id, request);
        return ResponseEntity.noContent().build();
    }

    @GetMapping
    public ResponseEntity<ApiResponse<Page<AboutDTOs.AboutResponse>>> getAll(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(ApiResponse.success(
                aboutService.getAllActive(page, size), "About pages fetched"));
    }

    /**
     * Backward-compatible detail lookup. Numeric values resolve by ID; all
     * other values resolve against both localized slugs.
     */
    @GetMapping("/{identifier}")
    public ResponseEntity<ApiResponse<AboutDTOs.AboutResponse>> getByIdentifier(
            @PathVariable String identifier) {
        return ResponseEntity.ok(ApiResponse.success(
                aboutService.getByIdentifier(identifier), "About page fetched"));
    }

    @GetMapping("/slug/{slug}")
    public ResponseEntity<ApiResponse<AboutDTOs.AboutResponse>> getBySlug(
            @PathVariable String slug) {
        return ResponseEntity.ok(ApiResponse.success(
                aboutService.getBySlug(slug), "About page fetched"));
    }

    @PostMapping
    public ResponseEntity<AboutDTOs.AboutResponse> create(
            @RequestBody(required = false) AboutDTOs.AboutRequest request) {

        return ResponseEntity.status(HttpStatus.CREATED)
                .body(aboutService.create(request));
    }

    @PutMapping("/{id}")
    public ResponseEntity<AboutDTOs.AboutResponse> update(
            @PathVariable Long id,
            @RequestBody(required = false) AboutDTOs.AboutRequest request) {

        return ResponseEntity.ok(aboutService.update(id, request));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id) {
        aboutService.delete(id);
        return ResponseEntity.noContent().build();
    }

    // ─── Rich page version history ───────────────────────────────────────────
    //
    // GET /api/v1/about/** is public, so these routes rely on the explicit
    // SecurityConfig rule that precedes the public matcher — admin only.

    @Operation(summary = "List rich-page versions (ADMIN, SUPER_ADMIN)")
    @GetMapping("/{id}/rich-versions")
    public ResponseEntity<ApiResponse<java.util.List<AboutDTOs.RichVersionSummary>>> listRichVersions(
            @PathVariable Long id) {
        return ResponseEntity.ok(ApiResponse.success(
                aboutService.listRichVersions(id), "About versions fetched"));
    }

    @Operation(summary = "Get one rich-page version with its documents (ADMIN, SUPER_ADMIN)")
    @GetMapping("/{id}/rich-versions/{versionId}")
    public ResponseEntity<ApiResponse<AboutDTOs.RichVersionDetail>> getRichVersion(
            @PathVariable Long id,
            @PathVariable Long versionId) {
        return ResponseEntity.ok(ApiResponse.success(
                aboutService.getRichVersion(id, versionId), "About version fetched"));
    }

    @Operation(summary = "Restore a rich-page version into the draft — writes a new RESTORE version (ADMIN, SUPER_ADMIN)")
    @PostMapping("/{id}/rich-versions/{versionId}/restore")
    public ResponseEntity<ApiResponse<AboutDTOs.RichDraftResponse>> restoreRichVersion(
            @PathVariable Long id,
            @PathVariable Long versionId) {
        return ResponseEntity.ok(ApiResponse.success(
                aboutService.restoreRichVersion(id, versionId), "About version restored into the draft"));
    }

    // ─── Rich page draft ─────────────────────────────────────────────────────
    //
    // Admin only (SecurityConfig pins these ahead of the public GET rule): the
    // draft is unpublished work and must never reach the public payload.

    @Operation(summary = "Get the rich-page draft (ADMIN, SUPER_ADMIN)")
    @GetMapping("/{id}/rich-draft")
    public ResponseEntity<ApiResponse<AboutDTOs.RichDraftResponse>> getRichDraft(@PathVariable Long id) {
        return ResponseEntity.ok(ApiResponse.success(aboutService.getRichDraft(id), "About draft fetched"));
    }

    @Operation(summary = "Autosave / save the rich-page draft; 409 when baseRevision is stale (ADMIN, SUPER_ADMIN)")
    @PutMapping("/{id}/rich-draft")
    public ResponseEntity<ApiResponse<AboutDTOs.RichDraftResponse>> saveRichDraft(
            @PathVariable Long id,
            @RequestBody(required = false) AboutDTOs.RichDraftSaveRequest request) {
        return ResponseEntity.ok(ApiResponse.success(aboutService.saveRichDraft(id, request), "About draft saved"));
    }

    @Operation(summary = "Publish the stored rich-page draft (ADMIN, SUPER_ADMIN)")
    @PostMapping("/{id}/rich-draft/publish")
    public ResponseEntity<ApiResponse<AboutDTOs.RichDraftResponse>> publishRichDraft(
            @PathVariable Long id,
            @RequestBody(required = false) AboutDTOs.RichDraftActionRequest request) {
        return ResponseEntity.ok(ApiResponse.success(aboutService.publishRichDraft(id, request), "About page published"));
    }

    @Operation(summary = "Reset the draft to the published page; the old draft is kept as a version (ADMIN, SUPER_ADMIN)")
    @PostMapping("/{id}/rich-draft/discard")
    public ResponseEntity<ApiResponse<AboutDTOs.RichDraftResponse>> discardRichDraft(
            @PathVariable Long id,
            @RequestBody(required = false) AboutDTOs.RichDraftActionRequest request) {
        return ResponseEntity.ok(ApiResponse.success(aboutService.discardRichDraft(id, request), "About draft discarded"));
    }

    // ─── Editing lock, scheduled publishing, secret preview link ────────────

    @Operation(summary = "Who holds the designer's editing lock (ADMIN, SUPER_ADMIN)")
    @GetMapping("/{id}/rich-lock")
    public ResponseEntity<ApiResponse<AboutDTOs.RichLockResponse>> getRichLock(
            @PathVariable Long id, @RequestParam(required = false) String session) {
        return ResponseEntity.ok(ApiResponse.success(aboutService.getRichLock(id, session), "Lock status"));
    }

    @Operation(summary = "Take the editing lock; refused while another admin holds it unless takeover (ADMIN, SUPER_ADMIN)")
    @PostMapping("/{id}/rich-lock")
    public ResponseEntity<ApiResponse<AboutDTOs.RichLockResponse>> acquireRichLock(
            @PathVariable Long id, @RequestBody(required = false) AboutDTOs.RichLockRequest request) {
        return ResponseEntity.ok(ApiResponse.success(aboutService.acquireRichLock(id, request), "Lock status"));
    }

    @Operation(summary = "Renew the editing lock (ADMIN, SUPER_ADMIN)")
    @PutMapping("/{id}/rich-lock")
    public ResponseEntity<ApiResponse<AboutDTOs.RichLockResponse>> heartbeatRichLock(
            @PathVariable Long id, @RequestBody(required = false) AboutDTOs.RichLockRequest request) {
        return ResponseEntity.ok(ApiResponse.success(aboutService.heartbeatRichLock(id, request), "Lock status"));
    }

    @Operation(summary = "Free the editing lock — POST so the browser can send it while the page closes (ADMIN, SUPER_ADMIN)")
    @PostMapping("/{id}/rich-lock/release")
    public ResponseEntity<Void> releaseRichLock(
            @PathVariable Long id, @RequestBody(required = false) AboutDTOs.RichLockRequest request) {
        aboutService.releaseRichLock(id, request);
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Schedule the draft to be published at a time (null cancels) (ADMIN, SUPER_ADMIN)")
    @PutMapping("/{id}/rich-schedule")
    public ResponseEntity<ApiResponse<AboutDTOs.RichDraftResponse>> scheduleRich(
            @PathVariable Long id, @RequestBody(required = false) AboutDTOs.RichScheduleRequest request) {
        return ResponseEntity.ok(ApiResponse.success(aboutService.scheduleRichPublish(id, request), "About publishing scheduled"));
    }

    @Operation(summary = "Create a secret preview link for the draft; the token is shown once (ADMIN, SUPER_ADMIN)")
    @PostMapping("/{id}/rich-preview")
    public ResponseEntity<ApiResponse<AboutDTOs.RichPreviewCreated>> createRichPreview(
            @PathVariable Long id, @RequestBody(required = false) AboutDTOs.RichPreviewRequest request) {
        return ResponseEntity.ok(ApiResponse.success(aboutService.createRichPreview(id, request), "Preview link created"));
    }

    @Operation(summary = "Cancel the secret preview link (ADMIN, SUPER_ADMIN)")
    @DeleteMapping("/{id}/rich-preview")
    public ResponseEntity<ApiResponse<AboutDTOs.RichDraftResponse>> cancelRichPreview(@PathVariable Long id) {
        return ResponseEntity.ok(ApiResponse.success(aboutService.cancelRichPreview(id), "Preview link cancelled"));
    }

    /** Public on purpose: the unguessable token is the credential. Never cached, never indexed. */
    @Operation(summary = "The draft behind a secret preview token (public, token = credential)")
    @GetMapping("/preview/{token}")
    public ResponseEntity<ApiResponse<AboutDTOs.RichPreviewPayload>> getRichPreview(@PathVariable String token) {
        return ResponseEntity.ok()
                .header("Cache-Control", "no-store")
                .header("X-Robots-Tag", "noindex, nofollow")
                .body(ApiResponse.success(aboutService.getRichPreview(token), "About preview"));
    }

    @Operation(summary = "Show the old About sections again (ADMIN, SUPER_ADMIN)")
    @PostMapping("/{id}/rich-unpublish")
    public ResponseEntity<ApiResponse<AboutDTOs.RichDraftResponse>> unpublishRich(@PathVariable Long id) {
        return ResponseEntity.ok(ApiResponse.success(aboutService.unpublishRich(id), "About page unpublished"));
    }
}
