package ak.dev.khi_backend.khi_app.dto.site;

import ak.dev.khi_backend.khi_app.enums.Language;
import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Public-site DTOs for content that is not part of the publication modules.
 */
public final class SiteContentDtos {

    private SiteContentDtos() {}

    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class ImageDto {
        private String url;
        private String alt;
    }

    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class FeaturedRequest {
        private String type;
        private String slug;
        private String title;
        private String description;
        private String imageUrl;
        private String imageAlt;
        private String locale;
        private Integer displayOrder;
        private Boolean active;

        // NEW — used by SiteContentService.setNewsFeatured() / setProjectFeatured() / etc.
        private Boolean featured;      // null/omitted -> treated as true
        private Integer featuredOrder; // lower shows first; null sorts last

        // Hero picture for the homepage carousel, set from the dashboard's featured screen.
        // null/omitted -> leave whatever is stored alone (so plain feature/unfeature calls
        // keep working); "" -> clear it and fall back to the cover.
        private String featureImageUrl;
    }

    // NEW — used by the six setXFeatured() methods in SiteContentService and the matching
    // admin PATCH endpoints in FeaturedController. Named FeatureToggleRequest (not
    // FeaturedRequest) since that name was already taken by the class above.
    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class FeatureToggleRequest {
        private Boolean featured;      // null/omitted -> treated as true
        private Integer featuredOrder; // lower shows first; null sorts last
    }

    @Data @Builder(toBuilder = true) @NoArgsConstructor @AllArgsConstructor
    public static class FeaturedResponse {
        private String id;
        private String source;         // NEW: news | project | writing | video | sound-track | image-collection
        private Long entityId;         // NEW: raw id of the record in its source table
        private String type;
        private String slug;
        private String title;
        private String description;
        private ImageDto image;
        private String locale;
        private Boolean featured;      // NEW
        private Integer featuredOrder; // NEW
        private Integer displayOrder;
        private Boolean active;
    }

    /**
     * Branding and global site configuration.
     *
     * <p>Every field is optional — nothing here may block a save. Each one is
     * tri-state, the same convention as {@code featureImageUrl}: omitted leaves the
     * stored value alone, {@code ""} clears it, a value is trimmed and stored.
     * {@code maxFeaturedSlides} has no clear form; omit it to leave it alone.</p>
     */
    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class SiteSettingsRequest {
        private Integer maxFeaturedSlides;

        /** Header and footer logo. Transparent PNG — it sits on cream and on near-black. */
        private String logoUrl;

        /** Logo beside the about-page text. Empty string clears (falls back to logoUrl). */
        private String aboutLogoUrl;

        /** Photograph for the donate band above the footer. */
        private String donateImageUrl;

        /** Full-bleed background photograph on the dashboard login page. */
        private String loginImageUrl;

        /**
         * Uploaded typeface for the Sorani pages — a woff2/ttf/otf URL in the
         * media bucket, plus a display label for the dashboard. Empty string
         * clears the pair; the website then falls back to Vazirmatn.
         */
        private String ckbFontUrl;
        private String ckbFontName;

        /** Same pair for the Kurmanji (Latin-script) pages. */
        private String kmrFontUrl;
        private String kmrFontName;

        /**
         * Admin-picked surface colors, hex like {@code #F7F4EC}. Empty string
         * clears — the website then falls back to its bundled token for that
         * surface, which is also the reset path.
         */
        private String bodyColor;
        private String navbarColor;
        private String footerColor;
        private String collectionColor;

        /**
         * Type scales as percent strings ({@code "115"} = 115% of the bundled
         * size). Empty string clears — the website then renders its bundled
         * scale, which is also the reset path.
         */
        private String titleFontScale;
        private String bodyFontScale;
        private String captionFontScale;
        private String navFontScale;
    }

    /**
     * One entry of the site typeface library. The file itself is uploaded through
     * {@code POST /api/v1/media/upload} first — this record only stores the
     * resulting URL plus a display label and the language it is meant for.
     */
    @Data
    public static class SiteFontRequest {
        private Language language;
        private String name;
        private String url;
    }

    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class SiteFontResponse {
        private Long id;
        private Language language;
        private String name;
        private String url;
        private LocalDateTime createdAt;
    }

    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class SiteSettingsResponse {
        private Long id;
        private String logoUrl;
        private String aboutLogoUrl;
        private String donateImageUrl;
        private String loginImageUrl;
        private String ckbFontUrl;
        private String ckbFontName;
        private String kmrFontUrl;
        private String kmrFontName;
        private String bodyColor;
        private String navbarColor;
        private String footerColor;
        private String collectionColor;
        private String titleFontScale;
        private String bodyFontScale;
        private String captionFontScale;
        private String navFontScale;
        private Integer maxFeaturedSlides;
        private LocalDateTime updatedAt;
    }

    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class TeamMemberRequest {
        private String nameCkb;
        private String nameKmr;
        private String roleCkb;
        private String roleKmr;
        private String bioCkb;
        private String bioKmr;
        private String office;
        private String memberType;
        private String imageUrl;
        private Integer displayOrder;
        private Boolean active;
    }

    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class TeamMemberResponse {
        private Long id;
        private String nameCkb;
        private String nameKmr;
        private String roleCkb;
        private String roleKmr;
        private String bioCkb;
        private String bioKmr;
        private String office;
        private String memberType;
        private String imageUrl;
        private Integer displayOrder;
        private Boolean active;
    }

    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class PartnerRequest {
        private String nameCkb;
        private String nameKmr;
        private String descriptionCkb;
        private String descriptionKmr;
        private String logoUrl;
        private String websiteUrl;
        private Integer displayOrder;
        private Boolean active;
    }

    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class PartnerResponse {
        private Long id;
        private String nameCkb;
        private String nameKmr;
        private String descriptionCkb;
        private String descriptionKmr;
        private String logoUrl;
        private String websiteUrl;
        private Integer displayOrder;
        private Boolean active;
    }

    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class ContactMessageRequest {
        private String name;
        private String email;
        private String phone;
        private String subject;
        private String message;
        private String locale;
    }

    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class ContactMessageResponse {
        private Long id;
        private String name;
        private String email;
        private String phone;
        private String subject;
        private String message;
        private String locale;
        private String status;
        private LocalDateTime createdAt;
    }

    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class SocialLinkRequest {
        private String platform;
        private String url;
        private String labelCkb;
        private String labelKmr;
        private Integer displayOrder;
        private Boolean active;
    }

    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class SocialLinkResponse {
        private Long id;
        private String platform;
        private String url;
        private String labelCkb;
        private String labelKmr;
        private Integer displayOrder;
        private Boolean active;
    }

    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class DonationSettingsRequest {
        private String titleCkb;
        private String titleKmr;
        private String descriptionCkb;
        private String descriptionKmr;
        private String heroImageUrl;
        private String bankName;
        private String accountName;
        private String accountNumber;
        private String iban;
        private String swiftCode;
        private String paymentInstructionsCkb;
        private String paymentInstructionsKmr;
        private Boolean financialDonationsEnabled;
        private Boolean archiveDonationsEnabled;

        // Featured slide fields. All three are null-tolerant: omitting them leaves
        // the stored value untouched, so a dashboard that saves the donation form
        // without knowing about featuring cannot silently unfeature the page.
        // Turning featured ON is still capped by SiteSettings.maxFeaturedSlides.
        private Boolean featured;
        private Integer featuredOrder;
        private String featureImageUrl;
    }

    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class DonationSettingsResponse {
        private Long id;
        private String titleCkb;
        private String titleKmr;
        private String descriptionCkb;
        private String descriptionKmr;
        private String heroImageUrl;
        private String bankName;
        private String accountName;
        private String accountNumber;
        private String iban;
        private String swiftCode;
        private String paymentInstructionsCkb;
        private String paymentInstructionsKmr;
        private Boolean financialDonationsEnabled;
        private Boolean archiveDonationsEnabled;
        private Boolean featured;
        private Integer featuredOrder;
        private String featureImageUrl;
    }

    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class DonationTypeResponse {
        private String code;
        private String titleCkb;
        private String titleKmr;
        private Boolean enabled;
    }

    /**
     * One card of the donate page's "What can I donate?" mosaic.
     *
     * <p>At least one of {@code titleCkb} / {@code titleKmr} must be non-blank —
     * enforced in the service, since bean validation cannot express either-or.
     * Blank strings are trimmed to {@code null} on save.</p>
     */
    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class DonationTypeCardRequest {
        private String titleCkb;
        private String titleKmr;
        private String descriptionCkb;
        private String descriptionKmr;
        private String imageUrl;
        private Integer displayOrder;
        private Boolean active;
    }

    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class DonationTypeCardResponse {
        private Long id;
        private String titleCkb;
        private String titleKmr;
        private String descriptionCkb;
        private String descriptionKmr;
        private String imageUrl;
        private Integer displayOrder;
        private Boolean active;
    }

    /**
     * One archive-donor clip on the donate page. `videoUrl` may hold an uploaded
     * file URL or a YouTube link — the site resolves both with the same player.
     */
    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class DonationArchiveVideoRequest {
        private String titleCkb;
        private String titleKmr;
        private String descriptionCkb;
        private String descriptionKmr;
        private String videoUrl;
        private String posterUrl;
        private Integer displayOrder;
        private Boolean active;
    }

    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class DonationArchiveVideoResponse {
        private Long id;
        private String titleCkb;
        private String titleKmr;
        private String descriptionCkb;
        private String descriptionKmr;
        private String videoUrl;
        private String posterUrl;
        private Integer displayOrder;
        private Boolean active;
    }

    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class FinancialDonationRequest {
        private String donorName;
        /** Optional — the site submits an empty string today. {@code } allows null/blank. */
        private String email;
        private String phone;
        private BigDecimal amount;
        private String currency;
        private String paymentMethod;
        private String transactionReference;
        private String message;
    }

    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class FinancialDonationResponse {
        private Long id;
        private String donorName;
        private String email;
        private String phone;
        private BigDecimal amount;
        private String currency;
        private String paymentMethod;
        private String transactionReference;
        private String message;
        private String status;
        private LocalDateTime createdAt;
    }

    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class ArchiveDonationRequest {
        private String donorName;
        /** Optional — the site submits an empty string today. {@code } allows null/blank. */
        private String email;
        private String phone;
        private String materialType;
        /** Optional display/credit name ("Register name" on the form). */
        private String title;
        /** Optional free-text note / brief history. */
        private String description;
        private String estimatedDate;
        private String attachmentUrl;
    }

    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class ArchiveDonationResponse {
        private Long id;
        private String donorName;
        private String email;
        private String phone;
        private String materialType;
        private String title;
        private String description;
        private String estimatedDate;
        private String attachmentUrl;
        private String status;
        private LocalDateTime createdAt;
    }

    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class StatusRequest {
        private String status;
    }

    @Data @Builder @NoArgsConstructor @AllArgsConstructor
    public static class SitemapResponse {
        private String locale;
        private List<String> paths;
    }
}
