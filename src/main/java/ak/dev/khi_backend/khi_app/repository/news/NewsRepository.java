package ak.dev.khi_backend.khi_app.repository.news;

import ak.dev.khi_backend.khi_app.dto.search.SearchRow;
import ak.dev.khi_backend.khi_app.model.news.News;
import ak.dev.khi_backend.khi_app.model.news.NewsCategory;
import ak.dev.khi_backend.khi_app.model.news.NewsSubCategory;
import org.hibernate.Hibernate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

@Repository
public interface NewsRepository extends JpaRepository<News, Long> {

    // ============================================================
    // PHASE-1: ID-ONLY QUERIES
    //
    // Lightweight, paginated, index-friendly.
    // No joins on collection tables = no Cartesian product.
    // Sorted by createdAt DESC (date added), datePublished DESC as tiebreak.
    // ============================================================

    /**
     * GET ALL — Phase 1
     * Manual sortOrder first (nulls last), then the previous default
     * (newest published) as tiebreak.
     */
    @Query("""
        SELECT n.id FROM News n
        ORDER BY COALESCE(n.sortOrder, 2147483647) ASC,
                 n.createdAt DESC, n.datePublished DESC
        """)
    Page<Long> findAllIds(Pageable pageable);

    /**
     * TAG SEARCH — Phase 1 (partial match, both languages)
     *
     * Searches tagsCkb AND tagsKmr in one query.
     * Use language param in service to restrict if needed.
     *
     * Each collection is tested with EXISTS, not joined. The joined form needed
     * SELECT DISTINCT (a news item with three matching tags came back three times),
     * and PostgreSQL refuses DISTINCT together with this ORDER BY ("for SELECT
     * DISTINCT, ORDER BY expressions must appear in select list") — every tag and
     * keyword search of news answered HTTP 500. EXISTS returns each item once,
     * stops at the first matching tag, and keeps the ordering.
     *
     * DB index: CREATE INDEX idx_news_tag_ckb ON news_tags_ckb(lower(tag_ckb));
     *           CREATE INDEX idx_news_tag_kmr ON news_tags_kmr(lower(tag_kmr));
     */
    @Query("""
        SELECT n.id FROM News n
        WHERE EXISTS (SELECT 1 FROM n.tagsCkb t WHERE lower(t) LIKE lower(concat('%', :tag, '%')))
           OR EXISTS (SELECT 1 FROM n.tagsKmr t WHERE lower(t) LIKE lower(concat('%', :tag, '%')))
        ORDER BY COALESCE(n.sortOrder, 2147483647) ASC,
                 n.createdAt DESC, n.datePublished DESC
        """)
    Page<Long> findIdsByTag(@Param("tag") String tag, Pageable pageable);

    /**
     * TAG SEARCH — CKB only — Phase 1
     */
    @Query("""
        SELECT n.id FROM News n
        WHERE EXISTS (SELECT 1 FROM n.tagsCkb t WHERE lower(t) LIKE lower(concat('%', :tag, '%')))
        ORDER BY COALESCE(n.sortOrder, 2147483647) ASC,
                 n.createdAt DESC, n.datePublished DESC
        """)
    Page<Long> findIdsByTagCkb(@Param("tag") String tag, Pageable pageable);

    /**
     * TAG SEARCH — KMR only — Phase 1
     */
    @Query("""
        SELECT n.id FROM News n
        WHERE EXISTS (SELECT 1 FROM n.tagsKmr t WHERE lower(t) LIKE lower(concat('%', :tag, '%')))
        ORDER BY COALESCE(n.sortOrder, 2147483647) ASC,
                 n.createdAt DESC, n.datePublished DESC
        """)
    Page<Long> findIdsByTagKmr(@Param("tag") String tag, Pageable pageable);

    /**
     * KEYWORD SEARCH — Phase 1 (both languages)
     *
     * DB index: CREATE INDEX idx_news_kw_ckb ON news_keywords_ckb(lower(keyword_ckb));
     *           CREATE INDEX idx_news_kw_kmr ON news_keywords_kmr(lower(keyword_kmr));
     */
    @Query("""
        SELECT n.id FROM News n
        WHERE EXISTS (SELECT 1 FROM n.keywordsCkb k WHERE lower(k) LIKE lower(concat('%', :keyword, '%')))
           OR EXISTS (SELECT 1 FROM n.keywordsKmr k WHERE lower(k) LIKE lower(concat('%', :keyword, '%')))
        ORDER BY COALESCE(n.sortOrder, 2147483647) ASC,
                 n.createdAt DESC, n.datePublished DESC
        """)
    Page<Long> findIdsByKeyword(@Param("keyword") String keyword, Pageable pageable);

    /**
     * KEYWORD SEARCH — CKB only — Phase 1
     */
    @Query("""
        SELECT n.id FROM News n
        WHERE EXISTS (SELECT 1 FROM n.keywordsCkb k WHERE lower(k) LIKE lower(concat('%', :keyword, '%')))
        ORDER BY COALESCE(n.sortOrder, 2147483647) ASC,
                 n.createdAt DESC, n.datePublished DESC
        """)
    Page<Long> findIdsByKeywordCkb(@Param("keyword") String keyword, Pageable pageable);

    /**
     * KEYWORD SEARCH — KMR only — Phase 1
     */
    @Query("""
        SELECT n.id FROM News n
        WHERE EXISTS (SELECT 1 FROM n.keywordsKmr k WHERE lower(k) LIKE lower(concat('%', :keyword, '%')))
        ORDER BY COALESCE(n.sortOrder, 2147483647) ASC,
                 n.createdAt DESC, n.datePublished DESC
        """)
    Page<Long> findIdsByKeywordKmr(@Param("keyword") String keyword, Pageable pageable);

    /**
     * GLOBAL SEARCH — Phase 1
     *
     * One search box that covers everything:
     * title, description, tags, keywords — both CKB + KMR.
     * Returns DISTINCT IDs: manual sortOrder first, newest as tiebreak.
     */
    /**
     * GLOBAL SEARCH — Phase 1
     *
     * Scalar columns are matched directly; each collection axis is an
     * id IN (subquery) — materialized once against its own (trgm-indexed)
     * table instead of multiplying the parent rows in a four-way join.
     * GROUP BY id + title hits first, then manual sortOrder, newest last.
     */
    @Query("""
        SELECT n.id FROM News n
        WHERE lower(n.ckbContent.title)       LIKE lower(concat('%', :q, '%'))
           OR lower(n.kmrContent.title)       LIKE lower(concat('%', :q, '%'))
           OR lower(n.ckbContent.description) LIKE lower(concat('%', :q, '%'))
           OR lower(n.kmrContent.description) LIKE lower(concat('%', :q, '%'))
           OR n.id IN (SELECT x.id FROM News x JOIN x.tagsCkb t WHERE lower(t) LIKE lower(concat('%', :q, '%')))
           OR n.id IN (SELECT x.id FROM News x JOIN x.tagsKmr t WHERE lower(t) LIKE lower(concat('%', :q, '%')))
           OR n.id IN (SELECT x.id FROM News x JOIN x.keywordsCkb k WHERE lower(k) LIKE lower(concat('%', :q, '%')))
           OR n.id IN (SELECT x.id FROM News x JOIN x.keywordsKmr k WHERE lower(k) LIKE lower(concat('%', :q, '%')))
        GROUP BY n.id
        ORDER BY min(CASE WHEN lower(n.ckbContent.title) LIKE lower(concat('%', :q, '%'))
                            OR lower(n.kmrContent.title) LIKE lower(concat('%', :q, '%'))
                          THEN 0 ELSE 1 END),
                 COALESCE(max(n.sortOrder), 2147483647) ASC,
                 max(n.createdAt) DESC, max(n.datePublished) DESC
        """)
    Page<Long> findIdsByGlobalSearch(@Param("q") String q, Pageable pageable);

    /**
     * CATEGORY SEARCH — Phase 1
     * Manual sortOrder first (nulls last), then newest published.
     */
    @Query("""
        SELECT n.id FROM News n
        WHERE lower(n.category.nameCkb) LIKE lower(concat('%', :name, '%'))
           OR lower(n.category.nameKmr) LIKE lower(concat('%', :name, '%'))
        ORDER BY COALESCE(n.sortOrder, 2147483647) ASC,
                 n.createdAt DESC, n.datePublished DESC
        """)
    Page<Long> findIdsByCategory(@Param("name") String name, Pageable pageable);

    /**
     * SUBCATEGORY SEARCH — Phase 1
     * Manual sortOrder first (nulls last), then newest published.
     */
    @Query("""
        SELECT n.id FROM News n
        WHERE lower(n.subCategory.nameCkb) LIKE lower(concat('%', :name, '%'))
           OR lower(n.subCategory.nameKmr) LIKE lower(concat('%', :name, '%'))
        ORDER BY COALESCE(n.sortOrder, 2147483647) ASC,
                 n.createdAt DESC, n.datePublished DESC
        """)
    Page<Long> findIdsBySubCategory(@Param("name") String name, Pageable pageable);

    // ============================================================
    // PHASE-2: BATCH HYDRATION — NO @EntityGraph here.
    //
    // @BatchSize on entity collections fires automatically:
    //
    //   Query 1 : SELECT n   FROM news                WHERE id IN (...)
    //   Query 2 : SELECT ... FROM news_content_languages WHERE news_id IN (...)
    //   Query 3 : SELECT ... FROM news_tags_ckb          WHERE news_id IN (...)
    //   Query 4 : SELECT ... FROM news_tags_kmr          WHERE news_id IN (...)
    //   Query 5 : SELECT ... FROM news_keywords_ckb      WHERE news_id IN (...)
    //   Query 6 : SELECT ... FROM news_keywords_kmr      WHERE news_id IN (...)
    //   Query 7 : SELECT ... FROM news_media             WHERE news_id IN (...)
    //   Query 8 : SELECT ... FROM news_categories        WHERE id IN (...)  ← @BatchSize on NewsCategory class
    //   Query 9 : SELECT ... FROM news_sub_categories    WHERE id IN (...)  ← @BatchSize on NewsSubCategory class
    //
    //   9 fast IN-queries for any page size.
    // ============================================================

    @Query("""
        SELECT n FROM News n WHERE n.id IN :ids
        ORDER BY COALESCE(n.sortOrder, 2147483647) ASC,
                 n.createdAt DESC, n.datePublished DESC
        """)
    List<News> findAllByIds(@Param("ids") List<Long> ids);

    /**
     * SEARCH RESULTS — Phase 2: only the columns a result card shows, for these ids, in one plain
     * query. The entity is not loaded (nor the collections it holds).
     */
    @Query("""
        SELECT new ak.dev.khi_backend.khi_app.dto.search.SearchRow(
            n.id, n.ckbContent.title, n.kmrContent.title,
            n.ckbContent.description, n.kmrContent.description,
            n.coverUrl, n.createdAt)
        FROM News n WHERE n.id IN :ids
        """)
    List<SearchRow> findSearchRowsByIds(@Param("ids") List<Long> ids);

    // ============================================================
    // SINGLE LOOKUP — the record with its category and sub-category,
    // then each collection by its own small query
    //
    // Only the two single-valued links are joined (one row either way). The
    // collections are NOT joined: together they multiply (tags × tags ×
    // keywords × keywords × languages rows for one news item).
    // ============================================================

    /** The news item's own row with its category and sub-category. Its collections are still unread. */
    @EntityGraph(attributePaths = {"category", "subCategory"})
    @Query("SELECT n FROM News n WHERE n.id = :id")
    Optional<News> findRecordById(@Param("id") Long id);

    /**
     * The news item with its tags, keywords and languages already read — safe to use after the
     * transaction too (updateNews builds its answer after committing). One small query per
     * collection, never one joined statement.
     */
    @Transactional(readOnly = true)
    default Optional<News> findByIdWithGraph(Long id) {
        Optional<News> found = findRecordById(id);
        found.ifPresent(news -> {
            Hibernate.initialize(news.getContentLanguages());
            Hibernate.initialize(news.getTagsCkb());
            Hibernate.initialize(news.getTagsKmr());
            Hibernate.initialize(news.getKeywordsCkb());
            Hibernate.initialize(news.getKeywordsKmr());
        });
        return found;
    }




    List<News> findByFeaturedTrueOrderByFeaturedOrderAscIdDesc();

    Page<News> findByFeaturedTrue(Pageable pageable);

    long countByFeaturedTrue();

    // ── Taxonomy management: usage counts + safe reassign on delete ──────
    long countByCategory_Id(Long categoryId);

    long countBySubCategory_Id(Long subCategoryId);

    @Modifying
    @Query("update News n set n.category = :to where n.category.id = :fromId")
    int reassignCategory(@Param("fromId") Long fromId, @Param("to") NewsCategory to);

    @Modifying
    @Query("update News n set n.subCategory = :to where n.subCategory.id = :fromId")
    int reassignSubCategory(@Param("fromId") Long fromId, @Param("to") NewsSubCategory to);

}
