package ak.dev.khi_backend.khi_app.model.publishment.writing;

import ak.dev.khi_backend.khi_app.enums.Language;
import ak.dev.khi_backend.khi_app.model.publishment.topic.PublishmentTopic;
import jakarta.persistence.*;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.*;
import org.hibernate.annotations.BatchSize;
import org.hibernate.annotations.Fetch;
import org.hibernate.annotations.FetchMode;

import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.ArrayList;
import java.util.List;

/**
 * Writing/Book entity — bilingual (CKB & KMR) with Series support.
 *
 * ─── Cover Images (3 slots — entity level, mirrors ImageCollection) ──────────
 *
 *  ckbCoverUrl   → Sorani   cover  (column: ckb_cover_url)
 *  kmrCoverUrl   → Kurmanji cover  (column: kmr_cover_url)
 *  hoverCoverUrl → hover overlay   (column: hover_cover_url)
 *
 * ─── Book Genres (ManyToMany → book_genre_links) ─────────────────────────────
 *
 *  A book can belong to MULTIPLE genres (e.g. a historical novel = HISTORY + NOVEL).
 *  Genres are editor-managed BookGenre rows; the link table is
 *  book_genre_links (book_id, genre_id). The old enum collection table
 *  writing_book_genres is frozen — BookGenreSeeder migrated its rows into
 *  links at first boot, and the table is only kept until the website's switch
 *  to dynamic genres is confirmed.
 *
 * ─── Performance ──────────────────────────────────────────────────────────────
 *  @BatchSize(size = 25) on every @ElementCollection:
 *    Without it, loading a page of 20 writings fires 20×6 = 120 extra SELECTs.
 *    With it, Hibernate loads all 6 collections for the whole page in 6 queries
 *    using WHERE writing_id IN (..., ..., ...) — a 20× reduction.
 */
@Entity
@Table(
        name = "writings",
        indexes = {
                @Index(name = "idx_writing_institute",  columnList = "published_by_institute"),
                @Index(name = "idx_writing_created_at", columnList = "created_at"),
                @Index(name = "idx_writing_updated_at", columnList = "updated_at"),
                @Index(name = "idx_series_id",          columnList = "series_id"),
                @Index(name = "idx_series_composite",   columnList = "series_id, series_order"),
                @Index(name = "idx_parent_book",        columnList = "parent_book_id"),
                @Index(name = "idx_writing_sort_order", columnList = "sort_order"),
                @Index(name = "idx_writing_original",   columnList = "original_book_id")
        }
)
@Getter @Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Writing {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // ─── Cover Images (3 slots) ───────────────────────────────────────────────

    @Column(name = "ckb_cover_url", columnDefinition = "TEXT")
    private String ckbCoverUrl;

    @Column(name = "kmr_cover_url", columnDefinition = "TEXT")
    private String kmrCoverUrl;

    @Column(name = "hover_cover_url", columnDefinition = "TEXT")
    private String hoverCoverUrl;

    // ─── Book Genres (multiple) ───────────────────────────────────────────────

    /**
     * A book can belong to multiple genres (e.g. HISTORY + NOVEL for a historical novel).
     * Genres are editor-managed {@link BookGenre} rows, linked through
     * book_genre_links (book_id, genre_id). At least one genre is required —
     * enforced by the service layer.
     *
     * The old enum {@code @ElementCollection} table writing_book_genres is kept
     * in the database untouched as a frozen pre-migration snapshot (see
     * BookGenreSeeder); nothing reads or writes it anymore, and it can be
     * dropped once the website's switch to dynamic genres is confirmed.
     */
    @BatchSize(size = 100)
    @Builder.Default
    // EAGER, but read by its OWN query (FetchMode.SELECT) — never joined into the statement that
    // loads the book. Left to the default, EntityManager.find() JOINs every EAGER collection at once
    // and the rows multiply (genres × languages × tags × tags × keywords × keywords for ONE book).
    @Fetch(FetchMode.SELECT)
    @ManyToMany(fetch = FetchType.EAGER)
    @JoinTable(
            name = "book_genre_links",
            joinColumns = @JoinColumn(name = "book_id"),
            inverseJoinColumns = @JoinColumn(name = "genre_id")
    )
    @OrderBy("displayOrder ASC, id ASC")
    private Set<BookGenre> genres = new LinkedHashSet<>();

    // ─── Topics ───────────────────────────────────────────────────────────────

    @Builder.Default
    @ManyToMany(fetch = FetchType.LAZY)
    @JoinTable(
            name = "writing_topics",
            joinColumns = @JoinColumn(name = "writing_id"),
            inverseJoinColumns = @JoinColumn(name = "topic_id"),
            // The table's own key starts with topic_id; a book's topics are read by writing_id.
            indexes = @Index(name = "idx_writing_topics_writing", columnList = "writing_id")
    )
    @BatchSize(size = 100)
    // Always in the same order (by topic id): the first one is the record's "primary" topic
    // (topicId / topicName on cards). Without an order Hibernate keeps a Set in a HashSet, whose
    // order for entities is random — the primary topic changed from one request to the next.
    @OrderBy("id ASC")
    private Set<PublishmentTopic> topics = new LinkedHashSet<>();

    // ─── Series / Edition Support ─────────────────────────────────────────────

    @Column(name = "series_id", length = 100)
    private String seriesId;

    @Column(name = "series_name", length = 300)
    private String seriesName;

    @Column(name = "series_order")
    private Double seriesOrder;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "parent_book_id")
    private Writing parentBook;

    @OneToMany(mappedBy = "parentBook", fetch = FetchType.LAZY)
    @OrderBy("seriesOrder ASC")
    @Builder.Default
    private List<Writing> seriesBooks = new ArrayList<>();

    @Column(name = "series_total_books")
    private Integer seriesTotalBooks;

    /** Editor-declared total on the ROOT book ("1 of 5" → 5); null = count as you go. */
    @Column(name = "series_planned_total")
    private Integer seriesPlannedTotal;

    /** Actual member rows in this series — denormalized by the service refresh. */
    @Column(name = "series_member_count")
    private Integer seriesMemberCount;

    // ─── Edition Chain (چاپ) ──────────────────────────────────────────────────

    /**
     * The ORIGINAL (first-edition) book this record is a later edition of.
     * Independent of the series chain — a reprint may belong to no series at
     * all. NULL means this book IS an original (or simply has no edition
     * link). Children never point at other children: the service resolves
     * every pick to the root original, so the chain stays one level deep.
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "original_book_id")
    private Writing originalBook;

    /** Later editions that point back at this original. */
    @OneToMany(mappedBy = "originalBook", fetch = FetchType.LAZY)
    @OrderBy("createdAt ASC")
    @Builder.Default
    private List<Writing> editionBooks = new ArrayList<>();

    /** چاپ — which printing this record is (چاپی یەکەم, …); managed row. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "edition_id")
    private Edition edition;

    /** جۆری نووسین — کتێب / بەڵگەنامە / توێژینەوە / …; managed row. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "writing_type_id")
    private WritingType writingType;

    /**
     * زمانی کتێب — managed Kurdish-variety row. The legacy
     * {@code bookLanguageCkb}/{@code bookLanguageKmr} text fields below are
     * kept in sync from this row's names so older clients keep reading them.
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "book_language_id")
    private BookLanguage bookLanguage;

    // ─── Audio + CD Cover (دەنگی کتێب / وێنەی سی دی) ──────────────────────────

    /** Attached audio recording — uploaded file or external URL. Optional. */
    @Column(name = "audio_url", columnDefinition = "TEXT")
    private String audioUrl;

    /** CD cover art for the audio recording — uploaded file or external URL. */
    @Column(name = "cd_cover_url", columnDefinition = "TEXT")
    private String cdCoverUrl;

    // ─── Bilingual Support ────────────────────────────────────────────────────

    @BatchSize(size = 100)
    @Builder.Default
    @Fetch(FetchMode.SELECT)
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(
            name = "writing_content_languages",
            joinColumns = @JoinColumn(name = "writing_id")
    )
    @Enumerated(EnumType.STRING)
    @Column(name = "language", nullable = false, length = 10)
    // Always Sorani first, then Kurmanji. Without an order Hibernate keeps a Set in a HashSet, and
    // an enum's place in a HashSet changes from one start of the server to the next.
    @OrderBy
    private Set<Language> contentLanguages = new LinkedHashSet<>();

    @Embedded
    @AttributeOverrides({
            @AttributeOverride(name = "title",         column = @Column(name = "title_ckb",           length = 300)),
            @AttributeOverride(name = "description",   column = @Column(name = "description_ckb",     columnDefinition = "TEXT")),

            @AttributeOverride(name = "fileUrl",       column = @Column(name = "file_url_ckb",         length = 1000)),
            @AttributeOverride(name = "fileFormat",    column = @Column(name = "file_format_ckb",      length = 20)),
            @AttributeOverride(name = "fileSizeBytes", column = @Column(name = "file_size_bytes_ckb")),
            @AttributeOverride(name = "pageCount",     column = @Column(name = "page_count_ckb")),
            @AttributeOverride(name = "genre",         column = @Column(name = "genre_ckb",            length = 150)),
            @AttributeOverride(name = "location",      column = @Column(name = "location_ckb",         length = 255))
    })
    private WritingContent ckbContent;

    @Embedded
    @AttributeOverrides({
            @AttributeOverride(name = "title",         column = @Column(name = "title_kmr",           length = 300)),
            @AttributeOverride(name = "description",   column = @Column(name = "description_kmr",     columnDefinition = "TEXT")),

            @AttributeOverride(name = "fileUrl",       column = @Column(name = "file_url_kmr",         length = 1000)),
            @AttributeOverride(name = "fileFormat",    column = @Column(name = "file_format_kmr",      length = 20)),
            @AttributeOverride(name = "fileSizeBytes", column = @Column(name = "file_size_bytes_kmr")),
            @AttributeOverride(name = "pageCount",     column = @Column(name = "page_count_kmr")),
            @AttributeOverride(name = "genre",         column = @Column(name = "genre_kmr",            length = 150)),
            @AttributeOverride(name = "location",      column = @Column(name = "location_kmr",         length = 255))
    })
    private WritingContent kmrContent;

    // ─── Shared Fields ────────────────────────────────────────────────────────

    /** The book's own language (کوردی / عەرەبی / English…) — its name per dialect. */
    @Column(name = "book_language_ckb", length = 120)
    private String bookLanguageCkb;

    @Column(name = "book_language_kmr", length = 120)
    private String bookLanguageKmr;

    @Column(name = "published_by_institute", nullable = false)
    private boolean publishedByInstitute;

    // ─── Bilingual Keywords ───────────────────────────────────────────────────

    @BatchSize(size = 100)
    @Builder.Default
    @Fetch(FetchMode.SELECT)
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "writing_keywords_ckb", joinColumns = @JoinColumn(name = "writing_id"))
    @Column(name = "keyword_ckb", nullable = false, length = 120)
    private Set<String> keywordsCkb = new LinkedHashSet<>();

    @BatchSize(size = 100)
    @Builder.Default
    @Fetch(FetchMode.SELECT)
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "writing_keywords_kmr", joinColumns = @JoinColumn(name = "writing_id"))
    @Column(name = "keyword_kmr", nullable = false, length = 120)
    private Set<String> keywordsKmr = new LinkedHashSet<>();

    // ─── Bilingual Tags ───────────────────────────────────────────────────────

    @BatchSize(size = 100)
    @Builder.Default
    @Fetch(FetchMode.SELECT)
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "writing_tags_ckb", joinColumns = @JoinColumn(name = "writing_id"))
    @Column(name = "tag_ckb", nullable = false, length = 80)
    private Set<String> tagsCkb = new LinkedHashSet<>();

    @BatchSize(size = 100)
    @Builder.Default
    @Fetch(FetchMode.SELECT)
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "writing_tags_kmr", joinColumns = @JoinColumn(name = "writing_id"))
    @Column(name = "tag_kmr", nullable = false, length = 80)
    private Set<String> tagsKmr = new LinkedHashSet<>();

    // ─── People (writer, collector, translator, ...) ──────────────────────────

    @Builder.Default
    @OneToMany(mappedBy = "writing", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("sortOrder ASC, id ASC")
    @BatchSize(size = 100)
    private List<WritingPerson> persons = new ArrayList<>();

    // ─── Timestamps ───────────────────────────────────────────────────────────

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    /**
     * Manual list position set via {@code PUT /api/v1/writings/order}.
     * Null sorts last (Postgres ASC puts NULLs last) — the list pageable
     * falls back to {@code createdAt DESC} for unranked records, so existing
     * data keeps its current order until an admin reorders it.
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

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
        updatedAt = LocalDateTime.now();
        // Series fields are assigned by WritingService — a standalone book
        // carries no series key at all.
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }

    // ─── Helpers ──────────────────────────────────────────────────────────────

    public boolean isPartOfSeries() {
        return seriesId != null && seriesTotalBooks != null && seriesTotalBooks > 1;
    }

    public boolean isSeriesParent() {
        return parentBook == null && isPartOfSeries();
    }

    public String getEffectiveSeriesName() {
        if (seriesName != null && !seriesName.isBlank())         return seriesName;
        if (ckbContent != null && ckbContent.getTitle() != null) return ckbContent.getTitle();
        if (kmrContent != null && kmrContent.getTitle() != null) return kmrContent.getTitle();
        return "Unknown Series";
    }

    public String getAnyCoverUrl() {
        if (ckbCoverUrl   != null && !ckbCoverUrl.isBlank())   return ckbCoverUrl;
        if (kmrCoverUrl   != null && !kmrCoverUrl.isBlank())   return kmrCoverUrl;
        if (hoverCoverUrl != null && !hoverCoverUrl.isBlank()) return hoverCoverUrl;
        return null;
    }

}