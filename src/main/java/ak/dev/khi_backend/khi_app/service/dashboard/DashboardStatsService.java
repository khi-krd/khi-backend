package ak.dev.khi_backend.khi_app.service.dashboard;

import ak.dev.khi_backend.khi_app.dto.dashboard.DashboardStatsDtos.BreakdownItem;
import ak.dev.khi_backend.khi_app.dto.dashboard.DashboardStatsDtos.DashboardStatsResponse;
import ak.dev.khi_backend.khi_app.dto.dashboard.DashboardStatsDtos.Dimension;
import ak.dev.khi_backend.khi_app.dto.dashboard.DashboardStatsDtos.ModuleStats;
import ak.dev.khi_backend.khi_app.dto.dashboard.DashboardStatsDtos.MonthPoint;
import ak.dev.khi_backend.khi_app.dto.dashboard.DashboardStatsDtos.OtherEntityStats;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Read-only aggregation for the admin dashboard statistics page.
 *
 * Everything runs as set-based SQL against Postgres — counts, GROUP BYs and
 * month buckets are computed inside the database, never by loading rows into
 * the JVM. The six content modules share one monthly-bucket helper so the
 * per-module sparkline and the platform trend always line up.
 *
 * The page shows about seventy numbers. They are NOT asked for one by one (that
 * was seventy round trips to the database for one page): every plain count —
 * the total of each table, its active rows, what a module gained this year —
 * comes from ONE statement ({@link #COUNT_EVERYTHING}), the month buckets of the
 * six modules from a second ({@link #MONTHLY_BUCKETS}); only the breakdowns,
 * which each have their own shape, are statements of their own.
 */
@Service
@RequiredArgsConstructor
public class DashboardStatsService {

    private static final int MONTH_WINDOW = 6;

    /** The tables of the six content modules (each has a created_at). */
    private static final List<String> MODULE_TABLES = List.of(
            "news", "projects", "videos", "sound_tracks", "writings", "image_collections");

    /** A table that is only counted: its key in the answer, its name, the column that marks a row active (if any). */
    private record CountedTable(String key, String table, String activeColumn) {}

    private static final List<CountedTable> OTHER_TABLES = List.of(
            // Content modules' supporting taxonomies.
            new CountedTable("topics", "publishment_topics", null),
            new CountedTable("newsCategories", "news_categories", null),
            new CountedTable("newsSubCategories", "news_sub_categories", null),
            new CountedTable("bookGenres", "book_genres", "active"),
            new CountedTable("soundTrackTypes", "sound_track_types", null),
            new CountedTable("projectTypes", "project_types", null),
            new CountedTable("officeTypes", "office_types", null),
            // Site configuration records.
            new CountedTable("aboutPages", "about_pages", "active"),
            new CountedTable("contactPages", "contact_pages", "active"),
            new CountedTable("services", "services", "active"),
            new CountedTable("featuredItems", "featured_items", "active"),
            new CountedTable("partners", "partners", "active"),
            new CountedTable("teamMembers", "team_members", "active"),
            new CountedTable("navMenuItems", "nav_menu_items", "active"),
            new CountedTable("socialLinks", "social_links", "active"),
            new CountedTable("staticTexts", "static_texts", null),
            new CountedTable("siteFonts", "site_fonts", null),
            new CountedTable("locations", "locations", null),
            new CountedTable("siteSettings", "site_settings", null),
            new CountedTable("donationTypeCards", "donation_type_cards", "active"),
            new CountedTable("donationArchiveVideos", "donation_archive_videos", "active"),
            // Submissions and donations.
            new CountedTable("contactMessages", "contact_messages", null),
            new CountedTable("financialDonations", "financial_donations", null),
            new CountedTable("archiveDonations", "archive_donations", null),
            // Advertising clips attached to sounds/films.
            new CountedTable("soundReklamVideos", "sound_reklam_videos", null),
            new CountedTable("filmReklamVideos", "film_reklam_videos", null),
            // Dashboard users.
            new CountedTable("users", "users_tbl", null));

    /**
     * Every plain count of the page in one statement — one row per table:
     * (table, total, active rows or NULL, rows created since :yearStart or NULL).
     */
    private static final String COUNT_EVERYTHING = countEverythingSql();

    /** The rows of each module table per month, in one statement: (table, 'YYYY-MM', count). */
    private static final String MONTHLY_BUCKETS = MODULE_TABLES.stream()
            .map(table -> "SELECT '" + table + "' AS tbl, "
                    + "to_char(date_trunc('month', created_at), 'YYYY-MM') AS m, COUNT(*) AS n "
                    + "FROM " + table + " WHERE created_at IS NOT NULL "
                    + "GROUP BY to_char(date_trunc('month', created_at), 'YYYY-MM')")
            .collect(Collectors.joining(" UNION ALL "));

    private static String countEverythingSql() {
        List<String> selects = new ArrayList<>();
        for (String table : MODULE_TABLES) {
            selects.add("SELECT '" + table + "' AS tbl, COUNT(*) AS total, CAST(NULL AS BIGINT) AS active, "
                    + "COUNT(*) FILTER (WHERE created_at >= :yearStart) AS this_year FROM " + table);
        }
        for (CountedTable other : OTHER_TABLES) {
            String active = other.activeColumn() == null
                    ? "CAST(NULL AS BIGINT)"
                    : "COUNT(*) FILTER (WHERE " + other.activeColumn() + ")";
            selects.add("SELECT '" + other.table() + "', COUNT(*), " + active + ", CAST(NULL AS BIGINT) FROM " + other.table());
        }
        return String.join(" UNION ALL ", selects);
    }

    /** The counts of one table, as {@link #COUNT_EVERYTHING} returns them. */
    private record TableCounts(long total, Long active, long createdThisYear) {}

    private final EntityManager em;

    @Transactional(readOnly = true)
    public DashboardStatsResponse stats() {
        List<String> months = lastMonths(MONTH_WINDOW);
        Map<String, TableCounts> counts = countEverything();
        Map<String, long[]> monthly = monthlyBuckets(months);

        ModuleStats news = module("news", counts.get("news"), monthly.get("news"), List.of(
                dimension("category", categoryBreakdown()),
                dimension("featured", flagBreakdown("news", "featured"))
        ));
        ModuleStats projects = module("projects", counts.get("projects"), monthly.get("projects"), List.of(
                dimension("status", enumBreakdown("projects", "status")),
                dimension("type", projectTypeBreakdown())
        ));
        ModuleStats videos = module("videos", counts.get("videos"), monthly.get("videos"), List.of(
                dimension("type", enumBreakdown("videos", "video_type"))
        ));
        ModuleStats sounds = module("sounds", counts.get("sound_tracks"), monthly.get("sound_tracks"), List.of(
                dimension("state", enumBreakdown("sound_tracks", "track_state")),
                dimension("soundType", stringBreakdown(
                        "SELECT sound_type, COUNT(*) FROM sound_track_sound_types GROUP BY sound_type"))
        ));
        ModuleStats writings = module("writings", counts.get("writings"), monthly.get("writings"), List.of(
                dimension("kind", writingKindBreakdown())
        ));
        ModuleStats collections = module("collections", counts.get("image_collections"), monthly.get("image_collections"), List.of(
                dimension("type", enumBreakdown("image_collections", "collection_type"))
        ));

        List<ModuleStats> modules = List.of(news, projects, videos, sounds, writings, collections);

        List<OtherEntityStats> others = otherEntities(counts);

        long grandTotal = modules.stream().mapToLong(ModuleStats::total).sum()
                + others.stream().mapToLong(OtherEntityStats::total).sum();

        List<MonthPoint> trend = new ArrayList<>();
        for (int i = 0; i < months.size(); i++) {
            long sum = 0;
            for (ModuleStats m : modules) sum += m.monthly().get(i);
            trend.add(new MonthPoint(months.get(i), sum));
        }

        return new DashboardStatsResponse(
                Instant.now(), grandTotal, modules, others, trend);
    }

    // ─── Module assembly ──────────────────────────────────────────────────────

    private ModuleStats module(String key, TableCounts counts, long[] buckets, List<Dimension> dims) {
        List<Long> monthly = new ArrayList<>(MONTH_WINDOW);
        for (long b : buckets) monthly.add(b);
        // The current month is always the last bucket of the window.
        return new ModuleStats(key, counts.total(), buckets[MONTH_WINDOW - 1], counts.createdThisYear(), monthly, dims);
    }

    private List<String> lastMonths(int count) {
        List<String> months = new ArrayList<>(count);
        YearMonth ym = YearMonth.now();
        for (int i = count - 1; i >= 0; i--) months.add(ym.minusMonths(i).toString());
        return months;
    }

    /** Total, active rows and rows created this year of every counted table — one statement. */
    @SuppressWarnings("unchecked")
    private Map<String, TableCounts> countEverything() {
        List<Object[]> rows = em.createNativeQuery(COUNT_EVERYTHING)
                .setParameter("yearStart", Timestamp.valueOf(LocalDate.now().withDayOfYear(1).atStartOfDay()))
                .getResultList();
        Map<String, TableCounts> counts = new HashMap<>();
        for (Object[] row : rows) {
            counts.put(String.valueOf(row[0]), new TableCounts(
                    ((Number) row[1]).longValue(),
                    row[2] == null ? null : ((Number) row[2]).longValue(),
                    row[3] == null ? 0L : ((Number) row[3]).longValue()));
        }
        return counts;
    }

    /** Per-month record counts of each module table, aligned to {@code months} — one statement. */
    private Map<String, long[]> monthlyBuckets(List<String> months) {
        Map<String, long[]> buckets = new HashMap<>();
        for (String table : MODULE_TABLES) buckets.put(table, new long[months.size()]);
        for (Object[] row : rows(MONTHLY_BUCKETS)) {
            int month = months.indexOf(String.valueOf(row[1]));
            if (month >= 0) buckets.get(String.valueOf(row[0]))[month] = ((Number) row[2]).longValue();
        }
        return buckets;
    }

    // ─── Dimension builders ───────────────────────────────────────────────────

    private Dimension dimension(String key, List<BreakdownItem> items) {
        return new Dimension(key, items);
    }

    /** GROUP BY on an enum-typed column; {@code key} is the stored enum name. */
    private List<BreakdownItem> enumBreakdown(String table, String column) {
        return stringBreakdown("SELECT " + column + ", COUNT(*) FROM " + table + " GROUP BY " + column);
    }

    private List<BreakdownItem> stringBreakdown(String sql) {
        List<BreakdownItem> items = new ArrayList<>();
        for (Object[] row : rows(sql)) {
            String key = row[0] == null ? "none" : String.valueOf(row[0]);
            items.add(new BreakdownItem(key, null, null, ((Number) row[1]).longValue()));
        }
        items.sort((a, b) -> Long.compare(b.count(), a.count()));
        return items;
    }

    /** News split by category, keeping uncategorized rows under a "none" key. */
    private List<BreakdownItem> categoryBreakdown() {
        List<BreakdownItem> items = new ArrayList<>();
        for (Object[] row : rows(
                "SELECT nc.id, nc.name_ckb, nc.name_kmr, COUNT(*) "
                        + "FROM news n LEFT JOIN news_categories nc ON nc.id = n.category_id "
                        + "GROUP BY nc.id, nc.name_ckb, nc.name_kmr")) {
            if (row[0] == null) {
                items.add(new BreakdownItem("none", null, null, ((Number) row[3]).longValue()));
            } else {
                items.add(new BreakdownItem(
                        "cat-" + row[0],
                        row[1] == null ? null : String.valueOf(row[1]),
                        row[2] == null ? null : String.valueOf(row[2]),
                        ((Number) row[3]).longValue()));
            }
        }
        items.sort((a, b) -> Long.compare(b.count(), a.count()));
        return items;
    }

    private List<BreakdownItem> flagBreakdown(String table, String column) {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (Object[] row : rows("SELECT " + column + ", COUNT(*) FROM " + table + " GROUP BY " + column)) {
            counts.put(String.valueOf(row[0]), ((Number) row[1]).longValue());
        }
        long trueCount = counts.getOrDefault("true", 0L);
        long falseCount = counts.getOrDefault("false", 0L);
        return List.of(
                new BreakdownItem("true", null, null, trueCount),
                new BreakdownItem("false", null, null, falseCount));
    }

    /**
     * Project types: managed selection rows first, then projects that only
     * carry the legacy primary-type columns (no selection rows) so every
     * project lands in exactly one bucket.
     */
    private List<BreakdownItem> projectTypeBreakdown() {
        Map<String, String[]> names = new LinkedHashMap<>();
        Map<String, Long> counts = new LinkedHashMap<>();

        for (Object[] row : rows(
                "SELECT type_ckb, type_kmr, COUNT(*) FROM project_type_selections "
                        + "GROUP BY type_ckb, type_kmr")) {
            String ckb = row[0] == null ? "" : String.valueOf(row[0]);
            String kmr = row[1] == null ? "" : String.valueOf(row[1]);
            String key = ckb + "" + kmr;
            names.putIfAbsent(key, new String[]{ckb, kmr});
            counts.merge(key, ((Number) row[2]).longValue(), Long::sum);
        }
        for (Object[] row : rows(
                "SELECT project_type_ckb, project_type_kmr, COUNT(*) FROM projects p "
                        + "WHERE p.project_type_ckb IS NOT NULL AND p.project_type_ckb <> '' "
                        + "AND NOT EXISTS (SELECT 1 FROM project_type_selections s WHERE s.project_id = p.id) "
                        + "GROUP BY project_type_ckb, project_type_kmr")) {
            String ckb = String.valueOf(row[0]);
            String kmr = row[1] == null ? "" : String.valueOf(row[1]);
            String key = ckb + "" + kmr;
            names.putIfAbsent(key, new String[]{ckb, kmr});
            counts.merge(key, ((Number) row[2]).longValue(), Long::sum);
        }

        List<BreakdownItem> items = new ArrayList<>();
        for (Map.Entry<String, Long> e : counts.entrySet()) {
            String[] n = names.get(e.getKey());
            items.add(new BreakdownItem(e.getKey(), n[0].isEmpty() ? null : n[0],
                    n[1].isEmpty() ? null : n[1], e.getValue()));
        }
        items.sort((a, b) -> Long.compare(b.count(), a.count()));
        return items;
    }

    /** Writings: standalone books, books inside a series, and distinct series. */
    private List<BreakdownItem> writingKindBreakdown() {
        Object[] row = rows(
                "SELECT COUNT(*) FILTER (WHERE series_id IS NULL), "
                        + "COUNT(*) FILTER (WHERE series_id IS NOT NULL), "
                        + "COUNT(DISTINCT series_id) FROM writings").get(0);
        return List.of(
                new BreakdownItem("single", null, null, ((Number) row[0]).longValue()),
                new BreakdownItem("seriesMember", null, null, ((Number) row[1]).longValue()),
                new BreakdownItem("series", null, null, ((Number) row[2]).longValue()));
    }

    // ─── Other entities ───────────────────────────────────────────────────────

    private List<OtherEntityStats> otherEntities(Map<String, TableCounts> counts) {
        Map<String, List<Dimension>> breakdowns = Map.of(
                "topics", List.of(dimension("entityType", stringBreakdown(
                        "SELECT entity_type, COUNT(*) FROM publishment_topics GROUP BY entity_type"))),
                "contactMessages", List.of(dimension("status", stringBreakdown(
                        "SELECT status, COUNT(*) FROM contact_messages GROUP BY status"))),
                "financialDonations", List.of(dimension("status", stringBreakdown(
                        "SELECT status, COUNT(*) FROM financial_donations GROUP BY status"))),
                "archiveDonations", List.of(dimension("status", stringBreakdown(
                        "SELECT status, COUNT(*) FROM archive_donations GROUP BY status"))));

        List<OtherEntityStats> out = new ArrayList<>();
        for (CountedTable other : OTHER_TABLES) {
            TableCounts count = counts.get(other.table());
            out.add(new OtherEntityStats(other.key(), count.total(), count.active(), breakdowns.get(other.key())));
        }
        return out;
    }

    // ─── Query helpers ────────────────────────────────────────────────────────

    @SuppressWarnings("unchecked")
    private List<Object[]> rows(String sql) {
        return em.createNativeQuery(sql).getResultList();
    }
}
