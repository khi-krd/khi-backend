package ak.dev.khi_backend.khi_app.repository.publishment.image;

import ak.dev.khi_backend.khi_app.dto.search.SearchRow;
import ak.dev.khi_backend.khi_app.model.publishment.image.ImageCollection;
import org.hibernate.Hibernate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

@Repository
public interface ImageCollectionRepository extends JpaRepository<ImageCollection, Long> {

    // =========================================================================
    // PHASE-1: ID-ONLY QUERIES
    //
    // Each query returns only Long IDs — no collection joins, no Cartesian product.
    // Sorted by newest first (publishment_date DESC, created_at DESC).
    // Hits DB indexes directly → O(log n).
    // =========================================================================

    /**
     * GET ALL — Phase 1
     * Manual sortOrder first (nulls last), then newest publishment/created.
     */
    @Query("""
        SELECT ic.id FROM ImageCollection ic
        ORDER BY COALESCE(ic.sortOrder, 2147483647) ASC,
                 ic.createdAt DESC, ic.publishmentDate DESC
        """)
    Page<Long> findAllIds(Pageable pageable);

    /**
     * FILTER BY TYPE — Phase 1
     * Hits idx_img_collection_type.
     *
     * Example: ?type=GALLERY
     */
    @Query("""
        SELECT ic.id FROM ImageCollection ic
        WHERE ic.collectionType = :type
        ORDER BY COALESCE(ic.sortOrder, 2147483647) ASC,
                 ic.createdAt DESC, ic.publishmentDate DESC
        """)
    Page<Long> findIdsByType(
            @Param("type") ak.dev.khi_backend.khi_app.enums.publishment.ImageCollectionType type,
            Pageable pageable);

    /**
     * TAG SEARCH — Phase 1 (partial match, both CKB + KMR)
     *
     * DB index:
     *   CREATE INDEX idx_img_tag_ckb ON image_tags_ckb(lower(tag_ckb));
     *   CREATE INDEX idx_img_tag_kmr ON image_tags_kmr(lower(tag_kmr));
     */
    @Query("""
        SELECT DISTINCT ic.id FROM ImageCollection ic
        LEFT JOIN ic.tagsCkb tckb
        LEFT JOIN ic.tagsKmr tkmr
        WHERE lower(tckb) LIKE lower(concat('%', :tag, '%'))
           OR lower(tkmr) LIKE lower(concat('%', :tag, '%'))
        ORDER BY ic.createdAt DESC, ic.publishmentDate DESC
        """)
    Page<Long> findIdsByTag(@Param("tag") String tag, Pageable pageable);

    /**
     * KEYWORD SEARCH — Phase 1 (partial match, both CKB + KMR)
     *
     * DB index:
     *   CREATE INDEX idx_img_kw_ckb ON image_keywords_ckb(lower(keyword_ckb));
     *   CREATE INDEX idx_img_kw_kmr ON image_keywords_kmr(lower(keyword_kmr));
     */
    @Query("""
        SELECT DISTINCT ic.id FROM ImageCollection ic
        LEFT JOIN ic.keywordsCkb kckb
        LEFT JOIN ic.keywordsKmr kkmr
        WHERE lower(kckb) LIKE lower(concat('%', :keyword, '%'))
           OR lower(kkmr) LIKE lower(concat('%', :keyword, '%'))
        ORDER BY ic.createdAt DESC, ic.publishmentDate DESC
        """)
    Page<Long> findIdsByKeyword(@Param("keyword") String keyword, Pageable pageable);

    /**
     * GLOBAL SEARCH — Phase 1
     *
     * One search box covering:
     *   title, description, collectedBy, location (CKB + KMR),
     *   tags (CKB + KMR), keywords (CKB + KMR), topic names.
     */
    @Query("""
        SELECT ic.id FROM ImageCollection ic
        WHERE lower(ic.ckbContent.title)       LIKE lower(concat('%', :q, '%'))
           OR lower(ic.kmrContent.title)       LIKE lower(concat('%', :q, '%'))
           OR lower(ic.ckbContent.description) LIKE lower(concat('%', :q, '%'))
           OR lower(ic.kmrContent.description) LIKE lower(concat('%', :q, '%'))
           OR lower(ic.ckbContent.collectedBy) LIKE lower(concat('%', :q, '%'))
           OR lower(ic.kmrContent.collectedBy) LIKE lower(concat('%', :q, '%'))
           OR lower(ic.ckbContent.location)    LIKE lower(concat('%', :q, '%'))
           OR lower(ic.kmrContent.location)    LIKE lower(concat('%', :q, '%'))
           OR ic.id IN (SELECT x.id FROM ImageCollection x JOIN x.tagsCkb t WHERE lower(t) LIKE lower(concat('%', :q, '%')))
           OR ic.id IN (SELECT x.id FROM ImageCollection x JOIN x.tagsKmr t WHERE lower(t) LIKE lower(concat('%', :q, '%')))
           OR ic.id IN (SELECT x.id FROM ImageCollection x JOIN x.keywordsCkb k WHERE lower(k) LIKE lower(concat('%', :q, '%')))
           OR ic.id IN (SELECT x.id FROM ImageCollection x JOIN x.keywordsKmr k WHERE lower(k) LIKE lower(concat('%', :q, '%')))
           OR ic.id IN (SELECT x.id FROM ImageCollection x JOIN x.topics tp
                        WHERE lower(tp.nameCkb) LIKE lower(concat('%', :q, '%'))
                           OR lower(tp.nameKmr) LIKE lower(concat('%', :q, '%')))
        GROUP BY ic.id
        ORDER BY min(CASE WHEN lower(ic.ckbContent.title) LIKE lower(concat('%', :q, '%'))
                            OR lower(ic.kmrContent.title) LIKE lower(concat('%', :q, '%'))
                          THEN 0 ELSE 1 END),
                 max(ic.createdAt) DESC, max(ic.publishmentDate) DESC
        """)
    Page<Long> findIdsByGlobalSearch(@Param("q") String q, Pageable pageable);

    /**
     * TOPIC SEARCH — Phase 1
     */
    @Query("""
        SELECT ic.id FROM ImageCollection ic
        WHERE EXISTS (SELECT tp FROM ic.topics tp WHERE tp.id = :topicId)
        ORDER BY COALESCE(ic.sortOrder, 2147483647) ASC,
                 ic.createdAt DESC, ic.publishmentDate DESC
        """)
    Page<Long> findIdsByTopic(@Param("topicId") Long topicId, Pageable pageable);

    // =========================================================================
    // PHASE-2: BATCH HYDRATION
    //
    // Loads bare ImageCollection rows only.
    // @BatchSize on entity collections fires automatically on first access:
    //
    //   Q1 : SELECT ic  FROM image_collections        WHERE id IN (...)
    //   Q2 : SELECT ... FROM image_collection_languages WHERE image_collection_id IN (...)
    //   Q3 : SELECT ... FROM image_tags_ckb            WHERE image_collection_id IN (...)
    //   Q4 : SELECT ... FROM image_tags_kmr            WHERE image_collection_id IN (...)
    //   Q5 : SELECT ... FROM image_keywords_ckb        WHERE image_collection_id IN (...)
    //   Q6 : SELECT ... FROM image_keywords_kmr        WHERE image_collection_id IN (...)
    //   Q7 : SELECT ... FROM image_album_items         WHERE image_collection_id IN (...)
    //   Q8 : SELECT ... FROM publishment_topics        WHERE id IN (...)  ← @BatchSize on class
    //
    //   8 fast IN-queries for any page size.
    // =========================================================================

    @Query("SELECT ic FROM ImageCollection ic WHERE ic.id IN :ids")
    List<ImageCollection> findAllByIds(@Param("ids") List<Long> ids);

    /**
     * SEARCH RESULTS — Phase 2: only the columns a result card shows, for these ids, in one plain
     * query. The entity is not loaded (nor the collections it holds).
     */
    @Query("""
        SELECT new ak.dev.khi_backend.khi_app.dto.search.SearchRow(
            ic.id, ic.ckbContent.title, ic.kmrContent.title,
            ic.ckbContent.description, ic.kmrContent.description,
            ic.ckbCoverUrl, ic.kmrCoverUrl, ic.createdAt)
        FROM ImageCollection ic WHERE ic.id IN :ids
        """)
    List<SearchRow> findSearchRowsByIds(@Param("ids") List<Long> ids);

    // =========================================================================
    // SINGLE LOOKUP — the record, then each thing it holds by its own small query
    //
    // There is deliberately NO @EntityGraph here. A graph joins every collection
    // into ONE statement, and joined collections multiply. Album 44 of the live
    // site — 29 pictures, 3 + 3 tags, 12 + 11 keywords, 2 languages, 2 topics —
    // came back as 29 × 3 × 3 × 12 × 11 × 2 × 2 = 137,808 rows, each repeating the
    // whole album, and took two seconds per page view. It needs 62 rows: read on
    // their own, the collections are 29 + 3 + 3 + 12 + 11 + 2 + 2. "Only one item"
    // does not bound a join — the item's own collections do the multiplying.
    // =========================================================================

    /** The album's own row. Its collections are still unread — see {@link #findByIdWithGraph}. */
    @Query("SELECT ic FROM ImageCollection ic WHERE ic.id = :id")
    Optional<ImageCollection> findRecordById(@Param("id") Long id);

    /**
     * The album with everything it holds already read — safe to use after the transaction too
     * (getById, update, delete). One small query per collection, never one joined statement.
     */
    @Transactional(readOnly = true)
    default Optional<ImageCollection> findByIdWithGraph(Long id) {
        Optional<ImageCollection> found = findRecordById(id);
        found.ifPresent(album -> {
            Hibernate.initialize(album.getContentLanguages());
            Hibernate.initialize(album.getTagsCkb());
            Hibernate.initialize(album.getTagsKmr());
            Hibernate.initialize(album.getKeywordsCkb());
            Hibernate.initialize(album.getKeywordsKmr());
            Hibernate.initialize(album.getImageAlbum());
            Hibernate.initialize(album.getTopics());
        });
        return found;
    }

    /** By slug: the album's own row; its collections are read as they are used (inside the caller's transaction). */
    Optional<ImageCollection> findBySlugCkbOrSlugKmr(String slugCkb, String slugKmr);


    // NEW — used by SiteContentService.getFeatured()
    List<ImageCollection> findByFeaturedTrueOrderByFeaturedOrderAscIdDesc();

    Page<ImageCollection> findByFeaturedTrue(Pageable pageable);

    long countByFeaturedTrue();




    /** Every id, for batch maintenance jobs. */
    @org.springframework.data.jpa.repository.Query("SELECT e.id FROM ImageCollection e ORDER BY e.id")
    java.util.List<Long> findEveryId();
}
