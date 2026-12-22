package ak.dev.khi_backend.khi_app.model.publishment.video;

import ak.dev.khi_backend.khi_app.enums.Language;
import ak.dev.khi_backend.khi_app.model.publishment.topic.PublishmentTopic;
import jakarta.persistence.*;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.*;
import org.hibernate.annotations.BatchSize;
import org.hibernate.annotations.Fetch;
import org.hibernate.annotations.FetchMode;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Video — Video publishment entity.
 *
 * ─── Video Types ──────────────────────────────────────────────────────────────
 *
 *  FILM
 *    A traditional film or documentary. Has a single video source
 *    (sourceUrl / sourceExternalUrl / sourceEmbedUrl). No clip list.
 *
 *  VIDEO_CLIP
 *    A collection (set) of short video clips. The clips themselves live in
 *    the `videoClipItems` list, each with its own URL, title, description,
 *    and order number. The top-level sourceUrl fields are unused for this type.
 *
 *    VIDEO_CLIP can optionally be an "Album of Memories":
 *      isAlbumOfMemories = true  → memorial / retrospective clip collection
 *      isAlbumOfMemories = false → regular clip collection
 *
 * ─── Topic ────────────────────────────────────────────────────────────────────
 *  Topic is a @ManyToOne relation to PublishmentTopic (entityType = "VIDEO").
 *  It is NOT a free-text column. This allows:
 *    - Reuse of the same topic across many videos
 *    - Bilingual topic names (CKB + KMR) managed in one place
 *    - Frontend autocomplete from the topic table
 *
 * ─── Performance ──────────────────────────────────────────────────────────────
 *  @BatchSize(size = 25) on every @ElementCollection:
 *    Without it, loading a page of 20 videos fires 20×5 = 100 extra SELECTs.
 *    With it, Hibernate loads all 5 collections for the whole page in 5 queries
 *    using WHERE video_id IN (..., ..., ...) — a 20× reduction.
 */
@Entity
@Table(
        name = "videos",
        indexes = {
                @Index(name = "idx_video_type",        columnList = "video_type"),
                @Index(name = "idx_video_album",       columnList = "is_album_of_memories"),
                @Index(name = "idx_video_pub_date",    columnList = "publishment_date"),
                @Index(name = "idx_video_title_ckb",   columnList = "title_ckb"),
                @Index(name = "idx_video_title_kmr",   columnList = "title_kmr"),
                @Index(name = "idx_video_category",    columnList = "category_id")
        }
)
@Getter @Setter
@NoArgsConstructor @AllArgsConstructor
@Builder
public class Video {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // ─── Cover / Thumbnail ────────────────────────────────────────────────────

    @Column(name = "ckb_cover_url", length = 1000)
    private String ckbCoverUrl;

    @Column(name = "kmr_cover_url", length = 1000)
    private String kmrCoverUrl;

    @Column(name = "hover_cover_url", length = 1000)
    private String hoverCoverUrl;

    // ─── Video Type ───────────────────────────────────────────────────────────

    /**
     * FILM       → single traditional film / documentary
     * VIDEO_CLIP → ordered set of short clips (may be album of memories)
     */
    @Enumerated(EnumType.STRING)
    @Column(name = "video_type", nullable = false, length = 20)
    private VideoType videoType;

    /**
     * Is this a "Album of Memories" video clip collection?
     *
     * Only meaningful when videoType = VIDEO_CLIP.
     * When true → memorial / retrospective clip set.
     * When false → regular clip collection.
     *
     * Always false for FILM type.
     */
    @Builder.Default
    @Column(name = "is_album_of_memories", nullable = false)
    private boolean albumOfMemories = false;

    /**
     * پۆلی ڤیدیۆ — the public-facing classification (film, clip, folklore
     * program, interview, documentary, …). Editor-managed via
     * {@code /api/v1/video-categories}; nullable, and unset rows still list
     * and play normally — it is a label, not a structure like videoType.
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "category_id")
    private VideoCategory category;

    // ─── Topic (ManyToOne → PublishmentTopic) ─────────────────────────────────

    /**
     * The topic / subject of this video.
     * Points to PublishmentTopic where entityType = "VIDEO".
     * Nullable — a video may have no topic assigned yet.
     */
    @Builder.Default
    @ManyToMany(fetch = FetchType.LAZY)
    @JoinTable(
            name = "video_topics",
            joinColumns = @JoinColumn(name = "video_id"),
            inverseJoinColumns = @JoinColumn(name = "topic_id"),
            // The table's own key starts with topic_id; a video's topics are read by video_id.
            indexes = @Index(name = "idx_video_topics_video", columnList = "video_id")
    )
    @BatchSize(size = 100)
    // Always in the same order (by topic id): the first one is the record's "primary" topic
    // (topicId / topicName on cards). Without an order Hibernate keeps a Set in a HashSet, whose
    // order for entities is random — the primary topic changed from one request to the next.
    @OrderBy("id ASC")
    private Set<PublishmentTopic> topics = new LinkedHashSet<>();

    // ─── CKB (Sorani) Content ─────────────────────────────────────────────────

    @Embedded
    @AttributeOverrides({
            @AttributeOverride(name = "title",       column = @Column(name = "title_ckb",       length = 300)),
            @AttributeOverride(name = "description", column = @Column(name = "description_ckb", columnDefinition = "TEXT")),
            @AttributeOverride(name = "location",    column = @Column(name = "location_ckb",    length = 250)),
            @AttributeOverride(name = "director",    column = @Column(name = "director_ckb",    length = 250)),
            @AttributeOverride(name = "producer",    column = @Column(name = "producer_ckb",    length = 250))
    })
    private VideoContent ckbContent;

    // ─── KMR (Kurmanji) Content ───────────────────────────────────────────────

    @Embedded
    @AttributeOverrides({
            @AttributeOverride(name = "title",       column = @Column(name = "title_kmr",       length = 300)),
            @AttributeOverride(name = "description", column = @Column(name = "description_kmr", columnDefinition = "TEXT")),
            @AttributeOverride(name = "location",    column = @Column(name = "location_kmr",    length = 250)),
            @AttributeOverride(name = "director",    column = @Column(name = "director_kmr",    length = 250)),
            @AttributeOverride(name = "producer",    column = @Column(name = "producer_kmr",    length = 250))
    })
    private VideoContent kmrContent;

    // ─── Single Video Source (FILM type only) ─────────────────────────────────
    // For VIDEO_CLIP type, the source lives on each VideoClipItem instead.

    /**
     * All video sources for a FILM, in display order. Every uploaded file is
     * kept here; exactly one entry is flagged {@code main}. The main source is
     * mirrored onto {@link #sourceUrl} / {@link #sourceExternalUrl} /
     * {@link #sourceEmbedUrl} below for backward compatibility.
     * Empty / unused for VIDEO_CLIP type.
     */
    @Builder.Default
    @BatchSize(size = 100)
    @ElementCollection
    @CollectionTable(name = "video_source_files", joinColumns = @JoinColumn(name = "video_id"),
            indexes = @Index(name = "idx_video_source_files_video", columnList = "video_id"))
    @OrderColumn(name = "display_order")
    private List<VideoSourceFile> videoSources = new ArrayList<>();

    /** Direct hosted file URL (S3 / CDN) — the MAIN source, mirrored for FILM type. */
    @Column(name = "source_url", columnDefinition = "TEXT")
    private String sourceUrl;

    /** External page link (YouTube watch, Vimeo …) — MAIN source mirror, FILM type. */
    @Column(name = "source_external_url", columnDefinition = "TEXT")
    private String sourceExternalUrl;

    /** Embeddable iframe URL — MAIN source mirror, FILM type. */
    @Column(name = "source_embed_url", columnDefinition = "TEXT")
    private String sourceEmbedUrl;

    // ─── Clip Items (VIDEO_CLIP type only) ────────────────────────────────────

    /**
     * Individual clips for VIDEO_CLIP type videos.
     * Empty / unused for FILM type.
     * Ordered by clipNumber ASC.
     */
    @Builder.Default
    @OneToMany(mappedBy = "video", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    @OrderBy("clipNumber ASC")
    private List<VideoClipItem> videoClipItems = new ArrayList<>();

    @Builder.Default
    @ElementCollection
    @CollectionTable(name = "video_cast_members", joinColumns = @JoinColumn(name = "video_id"),
            indexes = @Index(name = "idx_video_cast_members_video", columnList = "video_id"))
    @OrderColumn(name = "display_order")
    private List<VideoCastMember> castMembers = new ArrayList<>();

    @Builder.Default
    @ElementCollection
    @CollectionTable(name = "video_highlight_clips", joinColumns = @JoinColumn(name = "video_id"),
            indexes = @Index(name = "idx_video_highlight_clips_video", columnList = "video_id"))
    @OrderColumn(name = "display_order")
    private List<VideoHighlightClip> highlightClips = new ArrayList<>();

    // ─── Common Video Metadata ────────────────────────────────────────────────

    @Column(name = "file_format", length = 20)
    private String fileFormat;

    @Column(name = "duration_seconds")
    private Integer durationSeconds;

    @Column(name = "publishment_date")
    private LocalDate publishmentDate;

    @Column(name = "resolution", length = 20)
    private String resolution;

    @Column(name = "file_size_mb")
    private Double fileSizeMb;

    // ─── Languages ────────────────────────────────────────────────────────────

    @BatchSize(size = 100)
    @Builder.Default
    // EAGER, but read by its OWN query (FetchMode.SELECT) — never joined into the statement that
    // loads the video. Left to the default, EntityManager.find() JOINs every EAGER collection at once
    // and the rows multiply (languages × tags × tags × keywords × keywords for ONE video).
    @Fetch(FetchMode.SELECT)
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "video_content_languages", joinColumns = @JoinColumn(name = "video_id"))
    @Enumerated(EnumType.STRING)
    @Column(name = "language", nullable = false, length = 10)
    // Always Sorani first, then Kurmanji. Without an order Hibernate keeps a Set in a HashSet, and
    // an enum's place in a HashSet changes from one start of the server to the next.
    @OrderBy
    private Set<Language> contentLanguages = new LinkedHashSet<>();

    // ─── CKB Tags ─────────────────────────────────────────────────────────────

    @BatchSize(size = 100)
    @Builder.Default
    @Fetch(FetchMode.SELECT)
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "video_tags_ckb", joinColumns = @JoinColumn(name = "video_id"))
    @Column(name = "tag_ckb", nullable = false, length = 100)
    private Set<String> tagsCkb = new LinkedHashSet<>();

    // ─── KMR Tags ─────────────────────────────────────────────────────────────

    @BatchSize(size = 100)
    @Builder.Default
    @Fetch(FetchMode.SELECT)
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "video_tags_kmr", joinColumns = @JoinColumn(name = "video_id"))
    @Column(name = "tag_kmr", nullable = false, length = 100)
    private Set<String> tagsKmr = new LinkedHashSet<>();

    // ─── CKB Keywords ─────────────────────────────────────────────────────────

    @BatchSize(size = 100)
    @Builder.Default
    @Fetch(FetchMode.SELECT)
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "video_keywords_ckb", joinColumns = @JoinColumn(name = "video_id"))
    @Column(name = "keyword_ckb", nullable = false, length = 150)
    private Set<String> keywordsCkb = new LinkedHashSet<>();

    // ─── KMR Keywords ─────────────────────────────────────────────────────────

    @BatchSize(size = 100)
    @Builder.Default
    @Fetch(FetchMode.SELECT)
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "video_keywords_kmr", joinColumns = @JoinColumn(name = "video_id"))
    @Column(name = "keyword_kmr", nullable = false, length = 150)
    private Set<String> keywordsKmr = new LinkedHashSet<>();

    // ─── Timestamps ───────────────────────────────────────────────────────────

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    private boolean featured = false;
    private Integer featuredOrder;
    @Column(name = "is_popular", nullable = false)
    @JsonProperty("isPopular")
    private boolean isPopular = false;

    /** Manual position of this video in list views; lower renders first. */
    @Column(name = "sort_order")
    private Integer sortOrder;

    /** Optional wide picture for the homepage hero; falls back to the cover when null. */
    @Column(name = "feature_image_url", columnDefinition = "TEXT")
    private String featureImageUrl;

    @PrePersist
    public void prePersist() {
        LocalDateTime now = LocalDateTime.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    public void preUpdate() {
        this.updatedAt = LocalDateTime.now();
    }

    // ─── Helper Methods ───────────────────────────────────────────────────────

    public void addClipItem(VideoClipItem item) {
        videoClipItems.add(item);
        item.setVideo(this);
    }

    public void removeClipItem(VideoClipItem item) {
        videoClipItems.remove(item);
        item.setVideo(null);
    }

    /** Convenience check: true only when VIDEO_CLIP and flagged as album of memories. */
    public boolean isVideoClipAlbumOfMemories() {
        return videoType == VideoType.VIDEO_CLIP && albumOfMemories;
    }

    /**
     * The duration of the WHOLE record: the total of every part it holds — all the
     * sources of a film and all the clips of a series — in seconds. A part with no
     * (or a zero) duration adds nothing. A record whose parts carry no duration at
     * all (a link nobody could probe) keeps the value stored on the record itself.
     *
     * <p>This is the number every screen shows as the video's «ماوە»; it replaces the
     * old behaviour of showing only the main source's duration.
     */
    public Integer totalDurationSeconds() {
        long total = 0;
        if (videoSources != null) {
            for (VideoSourceFile source : videoSources) {
                Integer d = source == null ? null : source.getDurationSeconds();
                if (d != null && d > 0) total += d;
            }
        }
        if (videoClipItems != null) {
            for (VideoClipItem clip : videoClipItems) {
                Integer d = clip == null ? null : clip.getDurationSeconds();
                if (d != null && d > 0) total += d;
            }
        }
        if (total <= 0) return durationSeconds;
        return (int) Math.min(total, Integer.MAX_VALUE);
    }

    /**
     * The main FILM source: the entry flagged {@code main}, or the first source
     * when none is flagged, or {@code null} when there are no sources.
     */
    public VideoSourceFile getMainSource() {
        if (videoSources == null || videoSources.isEmpty()) return null;
        return videoSources.stream()
                .filter(VideoSourceFile::isMain)
                .findFirst()
                .orElse(videoSources.get(0));
    }
}
