package ak.dev.khi_backend.khi_app.repository.publishment.sound;

import ak.dev.khi_backend.khi_app.dto.search.SearchRow;
import ak.dev.khi_backend.khi_app.model.publishment.sound.SoundTrack;
import ak.dev.khi_backend.khi_app.enums.publishment.TrackState;
import org.hibernate.Hibernate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

@Repository
public interface SoundTrackRepository extends JpaRepository<SoundTrack, Long> {

    // =========================================================================
    // PHASE-1 — ID-ONLY QUERIES
    //
    // Each query returns only Long IDs — no collection joins, no Cartesian product.
    // Sorted newest-first (created_at DESC).
    // Hits DB indexes directly → O(log n).
    // =========================================================================

    /**
     * GET ALL — Phase 1
     * Manual sortOrder first (nulls last), newest-first as fallback.
     */
    @Query("""
        SELECT s.id FROM SoundTrack s
        ORDER BY COALESCE(s.sortOrder, 2147483647) ASC, s.createdAt DESC
        """)
    Page<Long> findAllIds(Pageable pageable);

    /**
     * FILTER BY TRACK STATE (SINGLE / MULTI) — Phase 1
     * Hits idx_soundtrack_state.
     */
    @Query("""
        SELECT s.id FROM SoundTrack s
        WHERE s.trackState = :state
        ORDER BY COALESCE(s.sortOrder, 2147483647) ASC, s.createdAt DESC
        """)
    Page<Long> findIdsByState(
            @Param("state") TrackState state,
            Pageable pageable);

    /**
     * FILTER BY SOUND TYPE — Phase 1
     * Matches any type in the soundTypes collection (primary included).
     */
    @Query("""
        SELECT s.id FROM SoundTrack s
        WHERE lower(s.soundType) = lower(:soundType)
           OR EXISTS (SELECT st FROM s.soundTypes st WHERE lower(st) = lower(:soundType))
        ORDER BY COALESCE(s.sortOrder, 2147483647) ASC, s.createdAt DESC
        """)
    Page<Long> findIdsBySoundType(
            @Param("soundType") String soundType,
            Pageable pageable);

    /**
     * FILTER BY TOPIC — Phase 1
     * Matches any topic in the topics set.
     */
    @Query("""
        SELECT s.id FROM SoundTrack s
        WHERE EXISTS (SELECT tp FROM s.topics tp WHERE tp.id = :topicId)
        ORDER BY COALESCE(s.sortOrder, 2147483647) ASC, s.createdAt DESC
        """)
    Page<Long> findIdsByTopic(
            @Param("topicId") Long topicId,
            Pageable pageable);

    /**
     * FILTER — Album of Memories only — Phase 1
     * Hits idx_soundtrack_album.
     */
    @Query("""
        SELECT s.id FROM SoundTrack s
        WHERE s.albumOfMemories = true
        ORDER BY COALESCE(s.sortOrder, 2147483647) ASC, s.createdAt DESC
        """)
    Page<Long> findIdsAlbumOfMemories(Pageable pageable);

    /**
     * TAG SEARCH (partial match, both CKB + KMR) — Phase 1
     *
     * Recommended DB indexes:
     *   CREATE INDEX idx_st_tag_ckb ON sound_track_tags_ckb(lower(tag_ckb));
     *   CREATE INDEX idx_st_tag_kmr ON sound_track_tags_kmr(lower(tag_kmr));
     */
    @Query("""
        SELECT s.id FROM SoundTrack s
        LEFT JOIN s.tagsCkb tckb
        LEFT JOIN s.tagsKmr tkmr
        WHERE lower(tckb) LIKE lower(concat('%', :tag, '%'))
           OR lower(tkmr) LIKE lower(concat('%', :tag, '%'))
        GROUP BY s.id
        ORDER BY max(s.createdAt) DESC
        """)
    Page<Long> findIdsByTag(
            @Param("tag") String tag,
            Pageable pageable);

    /**
     * KEYWORD SEARCH (partial match, both CKB + KMR) — Phase 1
     *
     * Recommended DB indexes:
     *   CREATE INDEX idx_st_kw_ckb ON sound_track_keywords_ckb(lower(keyword_ckb));
     *   CREATE INDEX idx_st_kw_kmr ON sound_track_keywords_kmr(lower(keyword_kmr));
     */
    @Query("""
        SELECT s.id FROM SoundTrack s
        LEFT JOIN s.keywordsCkb kckb
        LEFT JOIN s.keywordsKmr kkmr
        WHERE lower(kckb) LIKE lower(concat('%', :keyword, '%'))
           OR lower(kkmr) LIKE lower(concat('%', :keyword, '%'))
        GROUP BY s.id
        ORDER BY max(s.createdAt) DESC
        """)
    Page<Long> findIdsByKeyword(
            @Param("keyword") String keyword,
            Pageable pageable);

    /**
     * GLOBAL SEARCH — Phase 1
     *
     * One search box covering:
     *   title (CKB + KMR), description (CKB + KMR),
     *   tags (CKB + KMR), keywords (CKB + KMR),
     *   album name, terms, topic names.
     */
    @Query("""
        SELECT s.id FROM SoundTrack s
        WHERE lower(s.ckbContent.title)       LIKE lower(concat('%', :q, '%'))
           OR lower(s.kmrContent.title)       LIKE lower(concat('%', :q, '%'))
           OR lower(s.ckbContent.description) LIKE lower(concat('%', :q, '%'))
           OR lower(s.kmrContent.description) LIKE lower(concat('%', :q, '%'))
           OR lower(s.albumName)              LIKE lower(concat('%', :q, '%'))
           OR lower(s.terms)                  LIKE lower(concat('%', :q, '%'))
           OR s.id IN (SELECT x.id FROM SoundTrack x JOIN x.tagsCkb t WHERE lower(t) LIKE lower(concat('%', :q, '%')))
           OR s.id IN (SELECT x.id FROM SoundTrack x JOIN x.tagsKmr t WHERE lower(t) LIKE lower(concat('%', :q, '%')))
           OR s.id IN (SELECT x.id FROM SoundTrack x JOIN x.keywordsCkb k WHERE lower(k) LIKE lower(concat('%', :q, '%')))
           OR s.id IN (SELECT x.id FROM SoundTrack x JOIN x.keywordsKmr k WHERE lower(k) LIKE lower(concat('%', :q, '%')))
           OR s.id IN (SELECT x.id FROM SoundTrack x JOIN x.topics tp
                       WHERE lower(tp.nameCkb) LIKE lower(concat('%', :q, '%'))
                          OR lower(tp.nameKmr) LIKE lower(concat('%', :q, '%')))
        GROUP BY s.id
        ORDER BY min(CASE WHEN lower(s.ckbContent.title) LIKE lower(concat('%', :q, '%'))
                            OR lower(s.kmrContent.title) LIKE lower(concat('%', :q, '%'))
                          THEN 0 ELSE 1 END),
                 max(s.createdAt) DESC
        """)
    Page<Long> findIdsByGlobalSearch(
            @Param("q") String q,
            Pageable pageable);

    // =========================================================================
    // PHASE-2 — BATCH HYDRATION
    //
    // Loads bare SoundTrack rows only.
    // @BatchSize on entity collections fires automatically on first access:
    //
    //   Q1  : SELECT s   FROM sound_tracks                   WHERE id IN (...)
    //   Q2  : SELECT ... FROM sound_track_content_languages   WHERE sound_track_id IN (...)
    //   Q3  : SELECT ... FROM sound_track_locations_ckb/_kmr WHERE sound_track_id IN (...)
    //   Q4  : SELECT ... FROM sound_track_readers             WHERE sound_track_id IN (...)
    //   Q5  : SELECT ... FROM sound_track_directors           WHERE sound_track_id IN (...)
    //   Q6  : SELECT ... FROM sound_track_keywords_ckb        WHERE sound_track_id IN (...)
    //   Q7  : SELECT ... FROM sound_track_keywords_kmr        WHERE sound_track_id IN (...)
    //   Q8  : SELECT ... FROM sound_track_tags_ckb            WHERE sound_track_id IN (...)
    //   Q9  : SELECT ... FROM sound_track_tags_kmr            WHERE sound_track_id IN (...)
    //   Q10 : SELECT ... FROM sound_track_files               WHERE sound_track_id IN (...)
    //   Q11 : SELECT ... FROM sound_track_attachments         WHERE sound_track_id IN (...)
    //   Q12 : SELECT ... FROM publishment_topics              WHERE id IN (...)  ← @BatchSize on class
    //
    //   12 fast IN-queries for any page size.
    // =========================================================================

    @Query("SELECT s FROM SoundTrack s WHERE s.id IN :ids")
    List<SoundTrack> findAllByIds(@Param("ids") List<Long> ids);

    /**
     * SEARCH RESULTS — Phase 2: only the columns a result card shows, for these ids, in one plain
     * query. The entity is not loaded (nor the collections it holds).
     */
    @Query("""
        SELECT new ak.dev.khi_backend.khi_app.dto.search.SearchRow(
            s.id, s.ckbContent.title, s.kmrContent.title,
            s.ckbContent.description, s.kmrContent.description,
            s.ckbCoverUrl, s.kmrCoverUrl, s.createdAt)
        FROM SoundTrack s WHERE s.id IN :ids
        """)
    List<SearchRow> findSearchRowsByIds(@Param("ids") List<Long> ids);

    // =========================================================================
    // SINGLE LOOKUP — the record, then each thing it holds by its own small query
    //
    // Used by getById(), update(), delete().
    //
    // No @EntityGraph: joining thirteen collections into one statement returns
    // files × attachments × brochures × tags × tags × keywords × keywords × … rows
    // for ONE record (thousands for an ordinary album, a quarter of a second per
    // page view). Each collection is read by its own small indexed query instead.
    // =========================================================================

    /** The track's own row. Its collections are still unread — see {@link #findByIdWithGraph}. */
    @Query("SELECT s FROM SoundTrack s WHERE s.id = :id")
    Optional<SoundTrack> findRecordById(@Param("id") Long id);

    /**
     * The track with everything it holds already read — safe to use after the transaction too.
     * One small query per collection, never one joined statement.
     */
    @Transactional(readOnly = true)
    default Optional<SoundTrack> findByIdWithGraph(Long id) {
        Optional<SoundTrack> found = findRecordById(id);
        found.ifPresent(track -> {
            Hibernate.initialize(track.getContentLanguages());
            Hibernate.initialize(track.getSoundTypes());
            Hibernate.initialize(track.getDirectors());
            Hibernate.initialize(track.getLocationsCkb());
            Hibernate.initialize(track.getLocationsKmr());
            Hibernate.initialize(track.getTagsCkb());
            Hibernate.initialize(track.getTagsKmr());
            Hibernate.initialize(track.getKeywordsCkb());
            Hibernate.initialize(track.getKeywordsKmr());
            Hibernate.initialize(track.getFiles());
            Hibernate.initialize(track.getAttachments());
            Hibernate.initialize(track.getBrochures());
            Hibernate.initialize(track.getTopics());
        });
        return found;
    }


    // NEW — used by SiteContentService.getFeatured()
    List<SoundTrack> findByFeaturedTrueOrderByFeaturedOrderAscIdDesc();

    Page<SoundTrack> findByFeaturedTrue(Pageable pageable);

    long countByFeaturedTrue();

    // ── Sound-type vocabulary: usage counts + rename propagation ─────────
    long countBySoundType(String soundType);

    /** Tracks carrying the type anywhere in their type set (or as primary). */
    @Query("select count(distinct s) from SoundTrack s "
            + "left join s.soundTypes st "
            + "where lower(s.soundType) = lower(:soundType) "
            + "   or lower(st) = lower(:soundType)")
    long countTracksUsingType(@Param("soundType") String soundType);

    @Modifying
    @Query("update SoundTrack s set s.soundType = :newType "
            + "where lower(s.soundType) = lower(:oldType)")
    int renameSoundType(@Param("oldType") String oldType,
                        @Param("newType") String newType);

    /** Renames the type inside the soundTypes element collection. */
    @Modifying
    @Query(value = "update sound_track_sound_types set sound_type = :newType "
            + "where lower(sound_type) = lower(:oldType)", nativeQuery = true)
    int renameSoundTypeInCollection(@Param("oldType") String oldType,
                                    @Param("newType") String newType);


    /** Every id, for batch maintenance jobs. */
    @org.springframework.data.jpa.repository.Query("SELECT e.id FROM SoundTrack e ORDER BY e.id")
    java.util.List<Long> findEveryId();
}
