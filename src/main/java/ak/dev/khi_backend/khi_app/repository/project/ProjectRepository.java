package ak.dev.khi_backend.khi_app.repository.project;

import ak.dev.khi_backend.khi_app.dto.search.SearchRow;
import ak.dev.khi_backend.khi_app.model.project.Project;
import org.hibernate.Hibernate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

public interface ProjectRepository extends JpaRepository<Project, Long> {

    // ============================================================
    // PHASE-1: ID-ONLY QUERIES
    // ============================================================

    /**
     * GET ALL — Phase 1
     * Manual sortOrder first (nulls last), then the previous default
     * (newest id) as tiebreak.
     */
    @Query("""
        SELECT p.id FROM Project p
        ORDER BY COALESCE(p.sortOrder, 2147483647) ASC, p.id DESC
        """)
    Page<Long> findAllIds(Pageable pageable);

    /**
     * TAG SEARCH — Phase 1 (partial match, both languages).
     *
     * Each tag set is tested with EXISTS, not joined: the joined form needed SELECT DISTINCT,
     * which PostgreSQL refuses together with this ORDER BY ("for SELECT DISTINCT, ORDER BY
     * expressions must appear in select list") — the search answered HTTP 500. EXISTS returns
     * each project once and stops at its first matching tag.
     */
    @Query("""
        SELECT p.id FROM Project p
        WHERE EXISTS (SELECT 1 FROM p.tagsCkb t WHERE lower(t.name) LIKE lower(concat('%', :tag, '%')))
           OR EXISTS (SELECT 1 FROM p.tagsKmr t WHERE lower(t.name) LIKE lower(concat('%', :tag, '%')))
        ORDER BY COALESCE(p.sortOrder, 2147483647) ASC, p.id DESC
        """)
    Page<Long> findIdsByTag(@Param("tag") String tag, Pageable pageable);

    /** KEYWORD SEARCH — Phase 1 (partial match, both languages). EXISTS for the same reason as the tag search. */
    @Query("""
        SELECT p.id FROM Project p
        WHERE EXISTS (SELECT 1 FROM p.keywordsCkb k WHERE lower(k.name) LIKE lower(concat('%', :keyword, '%')))
           OR EXISTS (SELECT 1 FROM p.keywordsKmr k WHERE lower(k.name) LIKE lower(concat('%', :keyword, '%')))
        ORDER BY COALESCE(p.sortOrder, 2147483647) ASC, p.id DESC
        """)
    Page<Long> findIdsByKeyword(@Param("keyword") String keyword, Pageable pageable);

    @Query("""
        SELECT p.id FROM Project p
        WHERE lower(p.ckbContent.title)       LIKE lower(concat('%', :q, '%'))
           OR lower(p.kmrContent.title)       LIKE lower(concat('%', :q, '%'))
           OR lower(p.ckbContent.description) LIKE lower(concat('%', :q, '%'))
           OR lower(p.kmrContent.description) LIKE lower(concat('%', :q, '%'))
           OR p.id IN (SELECT x.id FROM Project x JOIN x.tagsCkb t WHERE lower(t.name) LIKE lower(concat('%', :q, '%')))
           OR p.id IN (SELECT x.id FROM Project x JOIN x.tagsKmr t WHERE lower(t.name) LIKE lower(concat('%', :q, '%')))
           OR p.id IN (SELECT x.id FROM Project x JOIN x.keywordsCkb k WHERE lower(k.name) LIKE lower(concat('%', :q, '%')))
           OR p.id IN (SELECT x.id FROM Project x JOIN x.keywordsKmr k WHERE lower(k.name) LIKE lower(concat('%', :q, '%')))
        GROUP BY p.id
        ORDER BY min(CASE WHEN lower(p.ckbContent.title) LIKE lower(concat('%', :q, '%'))
                            OR lower(p.kmrContent.title) LIKE lower(concat('%', :q, '%'))
                          THEN 0 ELSE 1 END),
                 COALESCE(max(p.sortOrder), 2147483647) ASC, p.id DESC
        """)
    Page<Long> findIdsByGlobalSearch(@Param("q") String q, Pageable pageable);

    // ============================================================
    // PHASE-2: BATCH HYDRATION
    // ============================================================

    @Query("SELECT p FROM Project p WHERE p.id IN :ids")
    List<Project> findAllByIds(@Param("ids") List<Long> ids);

    /**
     * SEARCH RESULTS — Phase 2: only the columns a result card shows, for these ids, in one plain
     * query. The entity is not loaded (nor the collections it holds).
     */
    @Query("""
        SELECT new ak.dev.khi_backend.khi_app.dto.search.SearchRow(
            p.id, p.ckbContent.title, p.kmrContent.title,
            p.ckbContent.description, p.kmrContent.description,
            p.coverUrl, p.createdAt)
        FROM Project p WHERE p.id IN :ids
        """)
    List<SearchRow> findSearchRowsByIds(@Param("ids") List<Long> ids);

    // ============================================================
    // SINGLE LOOKUP — the record, then each thing it holds by its own small query
    //
    // No @EntityGraph: five joined collections multiply (tags × tags ×
    // keywords × keywords × languages rows for one project). Each is read
    // by its own small indexed query instead.
    // ============================================================

    /** The project's own row. Its collections are still unread — see {@link #findByIdWithGraph}. */
    @Query("SELECT p FROM Project p WHERE p.id = :id")
    Optional<Project> findRecordById(@Param("id") Long id);

    /**
     * The project with its tags, keywords and languages already read — safe to use after the
     * transaction too. One small query per collection, never one joined statement.
     */
    @Transactional(readOnly = true)
    default Optional<Project> findByIdWithGraph(Long id) {
        Optional<Project> found = findRecordById(id);
        found.ifPresent(project -> {
            Hibernate.initialize(project.getTagsCkb());
            Hibernate.initialize(project.getTagsKmr());
            Hibernate.initialize(project.getKeywordsCkb());
            Hibernate.initialize(project.getKeywordsKmr());
            Hibernate.initialize(project.getContentLanguages());
        });
        return found;
    }

    List<Project> findByFeaturedTrueOrderByFeaturedOrderAscIdDesc();

    Page<Project> findByFeaturedTrue(Pageable pageable);

    long countByFeaturedTrue();

    // ── Project-type vocabulary: usage counts + rename propagation ───────
    long countByProjectTypeCkb(String projectTypeCkb);

    /** Projects carrying the type as primary or anywhere in their selection. */
    @Query("select count(distinct p) from Project p "
            + "left join p.projectTypes pt "
            + "where lower(p.projectTypeCkb) = lower(:ckb) "
            + "   or lower(pt.typeCkb) = lower(:ckb)")
    long countProjectsUsingType(@Param("ckb") String ckb);

    @Modifying
    @Query("update Project p set p.projectTypeCkb = :ckb, p.projectTypeKmr = :kmr "
            + "where p.projectTypeCkb = :oldCkb")
    int renameType(@Param("oldCkb") String oldCkb,
                   @Param("ckb") String ckb,
                   @Param("kmr") String kmr);

    /** Renames the type inside the project_type_selections collection. */
    @Modifying
    @Query(value = "update project_type_selections set type_ckb = :ckb, type_kmr = :kmr "
            + "where lower(type_ckb) = lower(:oldCkb)", nativeQuery = true)
    int renameTypeInSelections(@Param("oldCkb") String oldCkb,
                               @Param("ckb") String ckb,
                               @Param("kmr") String kmr);
}
