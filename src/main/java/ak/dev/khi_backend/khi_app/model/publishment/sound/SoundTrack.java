package ak.dev.khi_backend.khi_app.model.publishment.sound;

import ak.dev.khi_backend.khi_app.enums.Language;
import ak.dev.khi_backend.khi_app.enums.publishment.TrackState;
import ak.dev.khi_backend.khi_app.model.publishment.topic.PublishmentTopic;
import jakarta.persistence.*;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.*;
import org.hibernate.annotations.BatchSize;

import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.Set;

@Entity
@Table(
        name = "sound_tracks",
        indexes = {
                @Index(name = "idx_soundtrack_type",       columnList = "sound_type"),
                @Index(name = "idx_soundtrack_state",      columnList = "track_state"),
                @Index(name = "idx_soundtrack_album",      columnList = "is_album_of_memories"),
                @Index(name = "idx_soundtrack_created_at", columnList = "created_at"),
                @Index(name = "idx_soundtrack_updated_at", columnList = "updated_at")
        }
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SoundTrack {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // ─── Cover Images ─────────────────────────────────────────────────────────

    @Column(name = "ckb_cover_url", length = 1000)
    private String ckbCoverUrl;

    @Column(name = "kmr_cover_url", length = 1000)
    private String kmrCoverUrl;

    @Column(name = "hover_cover_url", length = 1000)
    private String hoverCoverUrl;

    // ─── Sound Type ───────────────────────────────────────────────────────────

    /** Primary (first) sound type — kept for indexing/back-compat. */
    @Column(name = "sound_type", nullable = false, length = 100)
    private String soundType;

    /** All sound types assigned to the track; the primary type is the first entry. */
    @Builder.Default
    @BatchSize(size = 100)
    @ElementCollection(fetch = FetchType.LAZY)
    @CollectionTable(
            name = "sound_track_sound_types",
            joinColumns = @JoinColumn(name = "sound_track_id")
    )
    @Column(name = "sound_type", nullable = false, length = 100)
    private Set<String> soundTypes = new LinkedHashSet<>();

    // ─── Track State ──────────────────────────────────────────────────────────

    @Enumerated(EnumType.STRING)
    @Column(name = "track_state", nullable = false, length = 10)
    private TrackState trackState;

    /**
     * جۆری دەنگ — the editor-managed type (تاک, ئەلبووم, …). Exactly one per
     * record; the structural {@link #trackState} still drives the layout.
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "state_option_id")
    private SoundState stateOption;

    @Builder.Default
    @Column(name = "is_album_of_memories", nullable = false)
    private boolean albumOfMemories = false;

    // ─── Topics ───────────────────────────────────────────────────────────────

    @Builder.Default
    @BatchSize(size = 100)
    @ManyToMany(fetch = FetchType.LAZY)
    @JoinTable(
            name = "sound_track_topics",
            joinColumns = @JoinColumn(name = "sound_track_id"),
            inverseJoinColumns = @JoinColumn(name = "topic_id"),
            // The table's own key starts with sound_track_id; the topic filter reads it by topic_id.
            indexes = @Index(name = "idx_sound_track_topics_topic", columnList = "topic_id")
    )
    // Always in the same order (by topic id): the first one is the record's "primary" topic
    // (topicId / topicName on cards). Without an order Hibernate keeps a Set in a HashSet, whose
    // order for entities is random — the primary topic changed from one request to the next.
    @OrderBy("id ASC")
    private Set<PublishmentTopic> topics = new LinkedHashSet<>();

    // ─── Content Languages ────────────────────────────────────────────────────

    @Builder.Default
    @BatchSize(size = 100)
    @ElementCollection(fetch = FetchType.LAZY)
    @CollectionTable(
            name = "sound_track_content_languages",
            joinColumns = @JoinColumn(name = "sound_track_id")
    )
    @Enumerated(EnumType.STRING)
    @Column(name = "language", nullable = false, length = 10)
    // Always Sorani first, then Kurmanji. Without an order Hibernate keeps a Set in a HashSet, and
    // an enum's place in a HashSet changes from one start of the server to the next.
    @OrderBy
    private Set<Language> contentLanguages = new LinkedHashSet<>();

    // ─── Embedded Bilingual Content ───────────────────────────────────────────

    @Embedded
    @AttributeOverrides({
            @AttributeOverride(
                    name = "title",
                    column = @Column(name = "title_ckb", length = 200)
            ),
            @AttributeOverride(
                    name = "description",
                    column = @Column(name = "description_ckb", columnDefinition = "TEXT")
            )
    })
    private SoundTrackContent ckbContent;

    @Embedded
    @AttributeOverrides({
            @AttributeOverride(
                    name = "title",
                    column = @Column(name = "title_kmr", length = 200)
            ),
            @AttributeOverride(
                    name = "description",
                    column = @Column(name = "description_kmr", columnDefinition = "TEXT")
            )
    })
    private SoundTrackContent kmrContent;

    // ─── Locations (independent per language) ─────────────────────────────────

    @Builder.Default
    @BatchSize(size = 100)
    @ElementCollection(fetch = FetchType.LAZY)
    @CollectionTable(
            name = "sound_track_locations_ckb",
            joinColumns = @JoinColumn(name = "sound_track_id")
    )
    @Column(name = "location_ckb", nullable = false, length = 255)
    private Set<String> locationsCkb = new LinkedHashSet<>();

    @Builder.Default
    @BatchSize(size = 100)
    @ElementCollection(fetch = FetchType.LAZY)
    @CollectionTable(
            name = "sound_track_locations_kmr",
            joinColumns = @JoinColumn(name = "sound_track_id")
    )
    @Column(name = "location_kmr", nullable = false, length = 255)
    private Set<String> locationsKmr = new LinkedHashSet<>();

    // ─── Reader / Performer ───────────────────────────────────────────────────

    @Column(name = "reader_name", length = 255)
    private String reader;

    // ─── Directors ────────────────────────────────────────────────────────────

    @Builder.Default
    @BatchSize(size = 100)
    @ElementCollection(fetch = FetchType.LAZY)
    @CollectionTable(
            name = "sound_track_directors",
            joinColumns = @JoinColumn(name = "sound_track_id")
    )
    @Column(name = "director_name", nullable = false, length = 255)
    private Set<String> directors = new LinkedHashSet<>();

    // ─── Terms / Dialect ──────────────────────────────────────────────────────

    @Column(name = "terms", length = 200)
    private String terms;

    @Column(name = "is_institute_project", nullable = false)
    private boolean thisProjectOfInstitute;

    // ─── CKB Keywords ─────────────────────────────────────────────────────────

    @Builder.Default
    @BatchSize(size = 100)
    @ElementCollection(fetch = FetchType.LAZY)
    @CollectionTable(
            name = "sound_track_keywords_ckb",
            joinColumns = @JoinColumn(name = "sound_track_id")
    )
    @Column(name = "keyword_ckb", nullable = false, length = 100)
    private Set<String> keywordsCkb = new LinkedHashSet<>();

    // ─── KMR Keywords ─────────────────────────────────────────────────────────

    @Builder.Default
    @BatchSize(size = 100)
    @ElementCollection(fetch = FetchType.LAZY)
    @CollectionTable(
            name = "sound_track_keywords_kmr",
            joinColumns = @JoinColumn(name = "sound_track_id")
    )
    @Column(name = "keyword_kmr", nullable = false, length = 100)
    private Set<String> keywordsKmr = new LinkedHashSet<>();

    // ─── CKB Tags ─────────────────────────────────────────────────────────────

    @Builder.Default
    @BatchSize(size = 100)
    @ElementCollection(fetch = FetchType.LAZY)
    @CollectionTable(
            name = "sound_track_tags_ckb",
            joinColumns = @JoinColumn(name = "sound_track_id")
    )
    @Column(name = "tag_ckb", nullable = false, length = 60)
    private Set<String> tagsCkb = new LinkedHashSet<>();

    // ─── KMR Tags ─────────────────────────────────────────────────────────────

    @Builder.Default
    @BatchSize(size = 100)
    @ElementCollection(fetch = FetchType.LAZY)
    @CollectionTable(
            name = "sound_track_tags_kmr",
            joinColumns = @JoinColumn(name = "sound_track_id")
    )
    @Column(name = "tag_kmr", nullable = false, length = 60)
    private Set<String> tagsKmr = new LinkedHashSet<>();

    // ─── Audio Files ──────────────────────────────────────────────────────────
    //
    // IMPORTANT:
    // This is Set, not List.
    // Hibernate cannot fetch two List bags at the same time.
    // Using Set prevents MultipleBagFetchException.

    @Builder.Default
    @BatchSize(size = 100)
    @OneToMany(
            mappedBy = "soundTrack",
            cascade = CascadeType.ALL,
            orphanRemoval = true,
            fetch = FetchType.LAZY
    )
    @OrderBy("sortOrder ASC, id ASC")
    private Set<SoundTrackFile> files = new LinkedHashSet<>();

    // ─── Multi-Album Fields ───────────────────────────────────────────────────

    @Column(name = "album_name", length = 300)
    private String albumName;

    @Column(name = "publishment_year")
    private Integer publishmentYear;

    @Column(name = "cd_number")
    private Integer cdNumber;

    @Column(name = "total_tracks")
    private Integer totalTracks;

    // ─── Attachments ──────────────────────────────────────────────────────────
    //
    // IMPORTANT:
    // This is Set, not List.
    // This fixes the crash when files and attachments are fetched together.

    @Builder.Default
    @BatchSize(size = 100)
    @OneToMany(
            mappedBy = "soundTrack",
            cascade = CascadeType.ALL,
            orphanRemoval = true,
            fetch = FetchType.LAZY
    )
    @OrderBy("attachmentOrder ASC, id ASC")
    private Set<SoundTrackAttachment> attachments = new LinkedHashSet<>();

    // ─── Album Brochures ──────────────────────────────────────────────────────
    //
    // Album-level brochure files (PDF booklets, scanned pages …) — independent
    // of the individual sound files which carry their own image-only
    // brochure lists.

    @Builder.Default
    @BatchSize(size = 100)
    @OneToMany(
            mappedBy = "soundTrack",
            cascade = CascadeType.ALL,
            orphanRemoval = true,
            fetch = FetchType.LAZY
    )
    @OrderBy("brochureOrder ASC, id ASC")
    private Set<SoundAlbumBrochure> brochures = new LinkedHashSet<>();

    // ─── Timestamps ───────────────────────────────────────────────────────────

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @Builder.Default
    @Column(name = "featured", nullable = false)
    private boolean featured = false;

    @Column(name = "featured_order")
    private Integer featuredOrder;
    @Column(name = "is_popular", nullable = false)
    @JsonProperty("isPopular")
    private boolean isPopular = false;

    /** Manual position of this track in list views; lower renders first. */
    @Column(name = "sort_order")
    private Integer sortOrder;

    /** Optional wide picture for the homepage hero; falls back to the cover when null. */
    @Column(name = "feature_image_url", columnDefinition = "TEXT")
    private String featureImageUrl;

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
        updatedAt = LocalDateTime.now();
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }

    // ─── Helpers ──────────────────────────────────────────────────────────────

    public void addFile(SoundTrackFile file) {
        files.add(file);
        file.setSoundTrack(this);
    }

    public void removeFile(SoundTrackFile file) {
        files.remove(file);
        file.setSoundTrack(null);
    }

    public void addAttachment(SoundTrackAttachment attachment) {
        attachments.add(attachment);
        attachment.setSoundTrack(this);
    }

    public void removeAttachment(SoundTrackAttachment attachment) {
        attachments.remove(attachment);
        attachment.setSoundTrack(null);
    }

    public void addBrochure(SoundAlbumBrochure brochure) {
        brochures.add(brochure);
        brochure.setSoundTrack(this);
    }

    public void removeBrochure(SoundAlbumBrochure brochure) {
        brochures.remove(brochure);
        brochure.setSoundTrack(null);
    }

    public boolean isMultiAlbumOfMemories() {
        return trackState == TrackState.MULTI && albumOfMemories;
    }

    public boolean isMulti() {
        return trackState == TrackState.MULTI;
    }
}