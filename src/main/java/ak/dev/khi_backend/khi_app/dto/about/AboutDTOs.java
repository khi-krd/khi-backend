package ak.dev.khi_backend.khi_app.dto.about;

import lombok.*;

import java.util.List;

/**
 * AboutDTOs — Request / response DTOs for the About module.
 *
 * About no longer carries any standalone hero or gallery field.  All
 * visual media (image, video, voice, document, or any other file) lives
 * inside the bilingual Tiptap {@code body} HTML and is hoisted to S3 by
 * {@link ak.dev.khi_backend.khi_app.service.media.TiptapHtmlProcessor} at
 * save time.
 */
public class AboutDTOs {

    // =========================================================================
    // ABOUT PAGE — REQUEST
    // =========================================================================

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class AboutRequest {

        /** Sorani (CKB) URL slug — required, unique. */
        private String slugCkb;

        /** Kurmanji (KMR) URL slug — optional, unique. */
        private String slugKmr;

        /** Sorani (CKB) page-level content (title / subtitle / meta / Tiptap body). */
        private AboutContentRequest ckbContent;

        /** Kurmanji (KMR) page-level content (title / subtitle / meta / Tiptap body). */
        private AboutContentRequest kmrContent;

        /** Structured stats array. */
        private List<StatItemDto> stats;

        private String founderNameCkb;
        private String founderNameKmr;
        private String founderBioCkb;
        private String founderBioKmr;
        private String founderImageUrl;
        private String heroVideoUrl;
        private String heroPosterUrl;
        private Boolean active;
        private Integer displayOrder;

        /**
         * Show the rich documents on the public page. {@code null} keeps the
         * stored value, so the older section cards (which never send it)
         * cannot unpublish the page by accident.
         */
        private Boolean richPublished;
    }

    // ─── Bilingual page-level text ────────────────────────────────────────────

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class AboutContentRequest {
        private String title;
        private String subtitle;
        private String metaDescription;
        /**
         * Tiptap HTML body — all media (image / video / voice / file) is
         * embedded inline here and rewritten to S3 URLs on save.
         */
        private String body;
        /**
         * Rich page document (About page designer). {@code null} keeps the
         * stored document — every older client omits it — and {@code ""}
         * clears it. Sanitized against an allow-list on save.
         */
        private String richBody;
    }

    // =========================================================================
    // STATS — shared by request and response
    // =========================================================================

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class StatItemDto {
        private String labelCkb;
        private String labelKmr;
        private String value;
    }

    // =========================================================================
    // ABOUT PAGE — RESPONSE
    // =========================================================================

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class AboutResponse {
        private Long id;

        private String slugCkb;
        private String slugKmr;

        private AboutContentResponse ckbContent;
        private AboutContentResponse kmrContent;

        private boolean active;
        private List<StatItemDto> stats;
        private String founderNameCkb;
        private String founderNameKmr;
        private String founderBioCkb;
        private String founderBioKmr;
        private String founderImageUrl;
        private String heroVideoUrl;
        private String heroPosterUrl;
        private Integer displayOrder;

        /** Public page shows the rich documents instead of the old sections. */
        private boolean richPublished;
        /** Published text styles (spec §4.5), or null. */
        private java.util.Map<String, Object> richSettings;

        /**
         * Featured state — read-only here. Write it through
         * {@code PATCH /api/v1/about/{id}/featured}, never through the About form,
         * so the global slide cap stays enforced in one place.
         */
        private boolean featured;
        private Integer featuredOrder;
        private String featureImageUrl;

        private String createdAt;
        private String updatedAt;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class AboutContentResponse {
        private String title;
        private String subtitle;
        private String metaDescription;
        /** Tiptap HTML body. */
        private String body;
        /** Rich page document (sanitized HTML), or null when none. */
        private String richBody;
    }

    // =========================================================================
    // RICH PAGE VERSION HISTORY
    // =========================================================================

    /** List row — metadata only, bodies stay in the detail payload. */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class RichVersionSummary {
        private Long id;
        private String kind;
        private boolean richPublished;
        private String createdBy;
        private String createdAt;
    }

    /** One snapshot — the full documents for preview / compare / restore. */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class RichVersionDetail {
        private Long id;
        private String kind;
        private boolean richPublished;
        private String createdBy;
        private String createdAt;
        private String richBodyCkb;
        private String richBodyKmr;
        private java.util.Map<String, Object> settings;
    }

    /** Designer draft write — autosave or "Save draft". */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class RichDraftSaveRequest {
        /** {@code null} keeps that language's stored draft; {@code ""} empties it. */
        private String richBodyCkb;
        private String richBodyKmr;
        /** Text styles; {@code null} keeps the stored ones. */
        private java.util.Map<String, Object> settings;
        /** The draft revision the editor started from; an older one is refused (409). */
        private Long baseRevision;
        /** {@code true} = "Save draft" (always a version); otherwise an autosave. */
        private Boolean checkpoint;
        /**
         * After a 409 the admin chose to keep their own document: the newer
         * stored draft it replaces is kept as a DISCARD version first.
         */
        private Boolean overwrite;
        /** The designer window's lock session — refused (409) while another admin holds the lock. */
        private String lockSession;
    }

    /** Publish / discard: acts on the stored draft at {@code baseRevision}. */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class RichDraftActionRequest {
        private Long baseRevision;
        private String lockSession;
    }

    /** The draft (admin only — the public About payload never carries it). */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class RichDraftResponse {
        private String richBodyCkb;
        private String richBodyKmr;
        private java.util.Map<String, Object> settings;
        private long revision;
        private String updatedAt;
        private String updatedBy;
        /** The public page shows the published documents. */
        private boolean richPublished;
        private String publishedAt;
        private String publishedBy;
        /** The draft differs from what visitors see. */
        private boolean unpublishedChanges;
        /** The version this request wrote, or {@code null}. */
        private Long versionId;
        /** Scheduled publishing: the instant (ISO-8601, UTC) the draft goes live, or {@code null}. */
        private String scheduledAt;
        private String scheduledBy;
        /** Secret preview link: active, when it expires (ISO-8601 UTC) and who made it. */
        private boolean previewActive;
        private String previewExpiresAt;
        private String previewBy;
    }

    /** Schedule the draft; {@code at = null} cancels. */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class RichScheduleRequest {
        /** ISO-8601 instant, e.g. {@code 2026-12-05T06:00:00Z}. */
        private String at;
    }

    /** New secret preview link, valid for {@code hours} (1–168). */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class RichPreviewRequest {
        private Integer hours;
    }

    /** The link's token is shown once — only its hash is stored. */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class RichPreviewCreated {
        private String token;
        private String expiresAt;
        private String createdBy;
    }

    /** What a secret preview link shows: the draft, notes removed, no admin-only settings. */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class RichPreviewPayload {
        private String richBodyCkb;
        private String richBodyKmr;
        private java.util.Map<String, Object> settings;
        private String expiresAt;
    }

    /** Ask for / renew / take the editing lock of one designer window. */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class RichLockRequest {
        private String session;
        private Boolean takeover;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class RichLockResponse {
        /** Somebody holds a fresh lock. */
        private boolean held;
        /** It is this window's. */
        private boolean mine;
        private String holder;
        private String since;
    }
}
