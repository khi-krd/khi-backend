package ak.dev.khi_backend.khi_app.model.project;

import ak.dev.khi_backend.khi_app.enums.Language;
import ak.dev.khi_backend.khi_app.enums.MediaKind;
import ak.dev.khi_backend.khi_app.enums.project.ProjectStatus;
import ak.dev.khi_backend.khi_app.model.audit.AuditableEntity;
import ak.dev.khi_backend.khi_app.model.media.MediaItem;
import jakarta.persistence.*;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.*;
import org.hibernate.annotations.BatchSize;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Project — Tiptap migration.
 *
 * The {@code description} field on {@link ProjectContentBlock} now holds the
 * full Tiptap HTML output. The old {@code project_media} table and the
 * {@code contentsCkb} / {@code contentsKmr} free-text content tags have been
 * removed — inline media lives inside the HTML, and any named "section" can
 * be expressed as a heading inside the editor.
 */
@Entity
@Table(
        name = "projects",
        indexes = {
                @Index(name = "idx_projects_type_ckb", columnList = "project_type_ckb"),
                @Index(name = "idx_projects_type_kmr", columnList = "project_type_kmr"),
                @Index(name = "idx_projects_status",   columnList = "status"),
                @Index(name = "idx_projects_date",     columnList = "project_date"),
                @Index(name = "idx_projects_sort_order", columnList = "sort_order")
        }
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Project extends AuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /**
     * Card cover asset URL (image, video, or audio).  Originally only an image;
     * kept under the same column for backwards compatibility.  Pair with
     * {@link #coverMediaType} to know how to render it.
     */
    @Column(name = "cover_url", length = 1024)
    private String coverUrl;

    /**
     * Discriminator for {@link #coverUrl}.  Defaults to {@link MediaKind#IMAGE}.
     */
    @Enumerated(EnumType.STRING)
    @Column(name = "cover_media_type", length = 16)
    @Builder.Default
    private MediaKind coverMediaType = MediaKind.IMAGE;

    /**
     * Optional poster (VIDEO) or cover art (AUDIO) URL for the card cover.
     */
    @Column(name = "cover_thumbnail_url", length = 1024)
    private String coverThumbnailUrl;

    /**
     * Mixed-type gallery (images / videos / audios) rendered beside the cover.
     * Stored as JSONB; admins reorder and re-type without schema changes.
     */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "media_gallery", columnDefinition = "jsonb")
    @Builder.Default
    private List<MediaItem> mediaGallery = new ArrayList<>();

    @Embedded
    @AttributeOverrides({
            @AttributeOverride(name = "title",       column = @Column(name = "title_ckb",       length = 255)),
            @AttributeOverride(name = "description", column = @Column(name = "description_ckb", columnDefinition = "TEXT")),
            @AttributeOverride(name = "location",    column = @Column(name = "location_ckb",    length = 255))
    })
    private ProjectContentBlock ckbContent;

    @Embedded
    @AttributeOverrides({
            @AttributeOverride(name = "title",       column = @Column(name = "title_kmr",       length = 255)),
            @AttributeOverride(name = "description", column = @Column(name = "description_kmr", columnDefinition = "TEXT")),
            @AttributeOverride(name = "location",    column = @Column(name = "location_kmr",    length = 255))
    })
    private ProjectContentBlock kmrContent;

    @Column(name = "project_type_ckb", length = 128)
    private String projectTypeCkb;

    @Column(name = "project_type_kmr", length = 128)
    private String projectTypeKmr;

    /** Every selected project type — the full multi-select set. The legacy
     *  columns above keep the primary (first) entry. */
    @Builder.Default
    @BatchSize(size = 100)
    @ElementCollection(fetch = FetchType.LAZY)
    @CollectionTable(
            name = "project_type_selections",
            joinColumns = @JoinColumn(name = "project_id"),
            indexes = @Index(name = "idx_project_type_selections_project", columnList = "project_id")
    )
    private Set<ProjectTypeSelection> projectTypes = new LinkedHashSet<>();

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    @Builder.Default
    private ProjectStatus status = ProjectStatus.ONGOING;

    @Builder.Default
    @BatchSize(size = 100)
    @ElementCollection(fetch = FetchType.LAZY)
    @CollectionTable(
            name = "project_content_languages",
            joinColumns = @JoinColumn(name = "project_id")
    )
    @Enumerated(EnumType.STRING)
    @Column(name = "language", nullable = false, length = 10)
    // Always Sorani first, then Kurmanji. Without an order Hibernate keeps a Set in a HashSet, and
    // an enum's place in a HashSet changes from one start of the server to the next.
    @OrderBy
    private Set<Language> contentLanguages = new LinkedHashSet<>();

    @BatchSize(size = 100)
    @ManyToMany
    @JoinTable(
            name = "project_tag_map_ckb",
            joinColumns = @JoinColumn(name = "project_id"),
            inverseJoinColumns = @JoinColumn(name = "tag_id")
    )
    @Builder.Default
    private Set<ProjectTag> tagsCkb = new LinkedHashSet<>();

    @BatchSize(size = 100)
    @ManyToMany
    @JoinTable(
            name = "project_tag_map_kmr",
            joinColumns = @JoinColumn(name = "project_id"),
            inverseJoinColumns = @JoinColumn(name = "tag_id")
    )
    @Builder.Default
    private Set<ProjectTag> tagsKmr = new LinkedHashSet<>();

    @BatchSize(size = 100)
    @ManyToMany
    @JoinTable(
            name = "project_keyword_map_ckb",
            joinColumns = @JoinColumn(name = "project_id"),
            inverseJoinColumns = @JoinColumn(name = "keyword_id"),
            // The table's own key starts with keyword_id; a project's keywords are read by project_id.
            indexes = @Index(name = "idx_project_keyword_map_ckb_project", columnList = "project_id")
    )
    @Builder.Default
    private Set<ProjectKeyword> keywordsCkb = new LinkedHashSet<>();

    @BatchSize(size = 100)
    @ManyToMany
    @JoinTable(
            name = "project_keyword_map_kmr",
            joinColumns = @JoinColumn(name = "project_id"),
            inverseJoinColumns = @JoinColumn(name = "keyword_id"),
            indexes = @Index(name = "idx_project_keyword_map_kmr_project", columnList = "project_id")
    )
    @Builder.Default
    private Set<ProjectKeyword> keywordsKmr = new LinkedHashSet<>();

    @Column(name = "project_date")
    private LocalDate projectDate;

    /**
     * Manual list position set via {@code PUT /api/v1/projects/order}.
     * Null sorts last — the repository falls back to {@code id DESC} for
     * unranked records, so existing data keeps its current order until an
     * admin reorders it.
     */
    @Column(name = "sort_order")
    private Integer sortOrder;

    private boolean featured = false;
    private Integer featuredOrder;
    @Column(name = "is_popular", nullable = false)
    @JsonProperty("isPopular")
    private boolean isPopular = false;

    /** Optional wide picture for the homepage hero; falls back to the cover when null. */
    @Column(name = "feature_image_url", columnDefinition = "TEXT")
    private String featureImageUrl;

    /**
     * Optional link to the finished project's result (publication, archive
     * page, external deliverable). Language-agnostic — one URL shared by all
     * content languages.
     */
    @Column(name = "result_url", length = 1024)
    private String resultUrl;

    // project_media table dropped — inline images / audio / video now live
    // inside the Tiptap HTML stored in ckbContent.description and
    // kmrContent.description. Uploads go through POST /api/v1/media/upload.
}
