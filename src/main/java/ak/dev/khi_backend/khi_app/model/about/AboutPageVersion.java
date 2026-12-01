package ak.dev.khi_backend.khi_app.model.about;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;

/**
 * AboutPageVersion — one snapshot of the About rich-page documents.
 *
 * A row is written by {@code AboutService} on every update that changes a
 * rich body (plain save, publish, or restore). Rows are never updated or
 * deleted: restoring reads an old snapshot, applies it to {@code about_pages},
 * and records a new {@link Kind#RESTORE} row, so the trail stays append-only.
 */
@Entity
@Table(
        name = "about_page_versions",
        indexes = @Index(name = "idx_about_version_page", columnList = "about_id, id")
)
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AboutPageVersion {

    public enum Kind { SAVE, PUBLISH, RESTORE }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "about_id", nullable = false)
    private Long aboutId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Kind kind;

    @Column(name = "rich_body_ckb", columnDefinition = "TEXT")
    private String richBodyCkb;

    @Column(name = "rich_body_kmr", columnDefinition = "TEXT")
    private String richBodyKmr;

    /** Whether the page was published at the moment this snapshot was taken. */
    @Column(name = "rich_published", nullable = false)
    private boolean richPublished;

    /** Username from the security context ("SYSTEM" when there is none). */
    @Column(name = "created_by", length = 120)
    private String createdBy;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;
}
