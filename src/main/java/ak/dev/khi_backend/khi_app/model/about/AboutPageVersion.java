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

    /**
     * SAVE, AUTOSAVE, RESTORE and DISCARD snapshot the draft; PUBLISH,
     * UNPUBLISH and BASELINE snapshot what visitors see (or saw).
     * <ul>
     *   <li>SAVE — "Save draft" (or a save through the plain About update)</li>
     *   <li>AUTOSAVE — an autosave checkpoint, at most one per {@code AboutService.AUTOSAVE_CHECKPOINT}</li>
     *   <li>RESTORE — an old version copied back into the draft</li>
     *   <li>DISCARD — the draft just before "Discard draft" or a restore replaced it</li>
     *   <li>PUBLISH / UNPUBLISH — the page went live / was taken down</li>
     *   <li>BASELINE — written once by the draft migration: the documents as they were</li>
     * </ul>
     * A new value needs the DB check constraint widened (Hibernate's update
     * mode never alters an existing one) — see scripts/about-rich-page.
     */
    public enum Kind { SAVE, AUTOSAVE, PUBLISH, UNPUBLISH, RESTORE, DISCARD, BASELINE }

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

    /** The text styles (JSON) that went with these documents, or null. */
    @Column(name = "settings", columnDefinition = "TEXT")
    private String settings;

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
