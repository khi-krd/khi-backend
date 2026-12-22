package ak.dev.khi_backend.khi_app.service.search;


import ak.dev.khi_backend.khi_app.dto.search.GlobalSearchResponse;
import ak.dev.khi_backend.khi_app.dto.search.GlobalSearchResponse.SearchSection;
import ak.dev.khi_backend.khi_app.dto.search.SearchItem;
import ak.dev.khi_backend.khi_app.dto.search.SearchRow;
import ak.dev.khi_backend.khi_app.repository.news.NewsRepository;
import ak.dev.khi_backend.khi_app.repository.project.ProjectRepository;
import ak.dev.khi_backend.khi_app.repository.publishment.image.ImageCollectionRepository;
import ak.dev.khi_backend.khi_app.repository.publishment.sound.SoundTrackRepository;
import ak.dev.khi_backend.khi_app.repository.publishment.video.VideoRepository;
import ak.dev.khi_backend.khi_app.repository.publishment.writing.WritingRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * GlobalSearchService
 *
 * Single service that searches across all 6 content models.
 *
 * ─── Strategy ─────────────────────────────────────────────────────────────────
 *
 *  Every model uses the same two-phase approach:
 *
 *  Phase 1 — ID query (lightweight, paginated, index-friendly)
 *    repo.findIdsByGlobalSearch(q, pageable) → Page<Long>
 *    Hits only the primary columns (titles, descriptions) + collection
 *    tables (tags, keywords) with DISTINCT. No entity hydration.
 *
 *  Phase 2 — Batch hydration (bare entities, no collection joins)
 *    repo.findAllByIds(idPage.getContent()) → List<Entity>
 *    Loads only the scalar columns. Hibernate's @BatchSize annotations
 *    on each entity's collections are NOT triggered here because we
 *    never touch those collections — SearchItem only needs id, titles,
 *    description, and cover URL.
 *
 *  Result: for a page of 10 items per type × 6 types = 12 fast queries
 *  (2 per type), regardless of how many tags/keywords each item has.
 *
 *  The six sections run in PARALLEL on a small dedicated pool — each
 *  repository call takes its own short read transaction on its own
 *  connection, so type=ALL waits for the slowest section instead of the
 *  sum of all six. The service itself holds no surrounding transaction:
 *  a shared one would pin every query to a single connection and force
 *  the sections back to sequential.
 *
 * ─── type filter ──────────────────────────────────────────────────────────────
 *
 *  type = ALL       → all 6 sections populated (default)
 *  type = PROJECT   → only projects section
 *  type = NEWS      → only news section
 *  type = VIDEO     → only videos section
 *  type = WRITING   → only writings section
 *  type = SOUNDTRACK→ only soundTracks section
 *  type = IMAGE     → only imageCollections section
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class GlobalSearchService {

    /** Six concurrent sections at most; daemon threads, shared app-wide. */
    private static final ExecutorService SEARCH_POOL = Executors.newFixedThreadPool(
            6,
            runnable -> {
                Thread thread = new Thread(runnable, "global-search");
                thread.setDaemon(true);
                return thread;
            });

    private final ProjectRepository         projectRepo;
    private final NewsRepository            newsRepo;
    private final VideoRepository           videoRepo;
    private final WritingRepository         writingRepo;
    private final SoundTrackRepository      soundTrackRepo;
    private final ImageCollectionRepository imageCollectionRepo;

    // ─────────────────────────────────────────────────────────────────────────
    // PUBLIC API
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Run global search across all (or one) content type(s).
     *
     * @param q    search term — empty string returns all items
     * @param type content scope: ALL | PROJECT | NEWS | VIDEO | WRITING | SOUNDTRACK | IMAGE
     * @param page 0-based page index
     * @param size items per page per section
     */
    public GlobalSearchResponse search(String q, String type, int page, int size) {
        String query     = q    == null ? "" : q.trim();
        String typeUpper = type == null ? "ALL" : type.trim().toUpperCase();

        Pageable pageable = PageRequest.of(page, size);

        log.debug("GlobalSearch | q='{}' type={} page={} size={}", query, typeUpper, page, size);

        GlobalSearchResponse.GlobalSearchResponseBuilder builder = GlobalSearchResponse.builder()
                .query(query)
                .page(page)
                .size(size)
                .type(typeUpper);

        Map<String, CompletableFuture<SearchSection>> sections = new LinkedHashMap<>();
        if (searchesType(typeUpper, "PROJECT"))    sections.put("projects",        run(() -> searchProjects(query, pageable)));
        if (searchesType(typeUpper, "NEWS"))       sections.put("news",            run(() -> searchNews(query, pageable)));
        if (searchesType(typeUpper, "VIDEO"))      sections.put("videos",          run(() -> searchVideos(query, pageable)));
        if (searchesType(typeUpper, "WRITING"))    sections.put("writings",        run(() -> searchWritings(query, pageable)));
        if (searchesType(typeUpper, "SOUNDTRACK")) sections.put("soundTracks",     run(() -> searchSoundTracks(query, pageable)));
        if (searchesType(typeUpper, "IMAGE"))      sections.put("imageCollections", run(() -> searchImageCollections(query, pageable)));

        if (sections.containsKey("projects"))        builder.projects(await(sections.get("projects")));
        if (sections.containsKey("news"))            builder.news(await(sections.get("news")));
        if (sections.containsKey("videos"))          builder.videos(await(sections.get("videos")));
        if (sections.containsKey("writings"))        builder.writings(await(sections.get("writings")));
        if (sections.containsKey("soundTracks"))     builder.soundTracks(await(sections.get("soundTracks")));
        if (sections.containsKey("imageCollections")) builder.imageCollections(await(sections.get("imageCollections")));

        return builder.build();
    }

    /** Off-loads one section onto the search pool. */
    private CompletableFuture<SearchSection> run(Supplier<SearchSection> section) {
        return CompletableFuture.supplyAsync(section, SEARCH_POOL);
    }

    private SearchSection await(CompletableFuture<SearchSection> future) {
        try {
            return future.get();
        } catch (Exception e) {
            // One broken section must not blank the others — mirror the
            // caller-side fanout resilience at the service level too.
            log.warn("GlobalSearch | section failed: {}", e.getMessage());
            return null;
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // PRIVATE — per-model search methods
    //
    // Phase 1 finds the ids of the page (ranked and counted by the database).
    // Phase 2 reads only the columns a result card shows — SearchRow — for those
    // ids, in one plain query per type. The entities are not loaded: a Video or a
    // Writing would bring its eagerly held collections along (languages, tags,
    // keywords — five or six more queries per type) for a card that shows a title,
    // a snippet and a cover.
    // ─────────────────────────────────────────────────────────────────────────

    private SearchSection searchProjects(String q, Pageable pageable) {
        return section("PROJECT", projectRepo.findIdsByGlobalSearch(q, pageable), projectRepo::findSearchRowsByIds, pageable);
    }

    private SearchSection searchNews(String q, Pageable pageable) {
        return section("NEWS", newsRepo.findIdsByGlobalSearch(q, pageable), newsRepo::findSearchRowsByIds, pageable);
    }

    private SearchSection searchVideos(String q, Pageable pageable) {
        return section("VIDEO", videoRepo.findIdsByGlobalSearch(q, pageable), videoRepo::findSearchRowsByIds, pageable);
    }

    private SearchSection searchWritings(String q, Pageable pageable) {
        return section("WRITING", writingRepo.findIdsByGlobalSearch(q, pageable), writingRepo::findSearchRowsByIds, pageable);
    }

    private SearchSection searchSoundTracks(String q, Pageable pageable) {
        return section("SOUNDTRACK", soundTrackRepo.findIdsByGlobalSearch(q, pageable), soundTrackRepo::findSearchRowsByIds, pageable);
    }

    private SearchSection searchImageCollections(String q, Pageable pageable) {
        return section("IMAGE", imageCollectionRepo.findIdsByGlobalSearch(q, pageable), imageCollectionRepo::findSearchRowsByIds, pageable);
    }

    /** One section of the answer: the result cards of this page, in the order the ids were ranked. */
    private SearchSection section(String type, Page<Long> idPage,
                                  Function<List<Long>, List<SearchRow>> readRows, Pageable pageable) {
        if (idPage.isEmpty()) return SearchSection.empty(pageable.getPageNumber(), pageable.getPageSize());

        Map<Long, SearchRow> byId = readRows.apply(idPage.getContent()).stream()
                .collect(Collectors.toMap(SearchRow::id, Function.identity()));

        List<SearchItem> items = idPage.getContent().stream()
                .map(byId::get)
                .filter(Objects::nonNull)
                .map(row -> SearchItem.builder()
                        .id(row.id())
                        .type(type)
                        .titleCkb(title(row.titleCkb()))
                        .titleKmr(title(row.titleKmr()))
                        .descriptionCkb(snippet(row.descriptionCkb()))
                        .descriptionKmr(snippet(row.descriptionKmr()))
                        .coverUrl(row.coverUrl())
                        .createdAt(row.createdAt())
                        .build())
                .collect(Collectors.toList());

        return toSection(items, idPage, pageable);
    }

    // ─────────────────────────────────────────────────────────────────────────
    // PRIVATE — helpers
    // ─────────────────────────────────────────────────────────────────────────

    /** Returns true when searching ALL types, or when the type matches the requested filter. */
    private boolean searchesType(String requested, String target) {
        return "ALL".equals(requested) || target.equals(requested);
    }

    /** Builds a SearchSection from a list of items + the original ID page for metadata. */
    private SearchSection toSection(List<SearchItem> items, Page<Long> idPage, Pageable pageable) {
        return SearchSection.builder()
                .items(items)
                .totalElements(idPage.getTotalElements())
                .totalPages(idPage.getTotalPages())
                .currentPage(pageable.getPageNumber())
                .size(pageable.getPageSize())
                .build();
    }

    /** Returns a title, or empty string if null. */
    private String title(String raw) {
        return raw != null ? raw : "";
    }

    /**
     * Returns a description snippet (max 200 chars).
     * Strips Tiptap HTML tags so search result cards stay clean.
     */
    private String snippet(String raw) {
        if (raw == null || raw.isBlank()) return "";
        // Strip tags + collapse whitespace; descriptions now contain Tiptap HTML.
        String plain = raw.replaceAll("<[^>]+>", " ")
                          .replaceAll("\\s+", " ")
                          .trim();
        if (plain.isEmpty()) return "";
        return plain.length() <= 200 ? plain : plain.substring(0, 200) + "…";
    }
}