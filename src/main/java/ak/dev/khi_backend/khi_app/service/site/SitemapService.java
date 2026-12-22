package ak.dev.khi_backend.khi_app.service.site;

import ak.dev.khi_backend.khi_app.dto.site.SiteContentDtos.SitemapResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

@Service
@RequiredArgsConstructor
public class SitemapService {

    /**
     * Every address of the public site, read in ONE statement: the id of each record, and the slugs
     * of the active About and Contact pages. A path is built from nothing else, so nothing else is
     * read. (Loading the records themselves — findAll() on eight repositories — pulled every column,
     * description, tag and keyword of the whole archive to list their numbers.)
     *
     * The first column is the section; SECTIONS below names them in the same order.
     */
    private static final String ALL_ADDRESSES = """
            SELECT 0 AS section, id, slug_ckb, slug_kmr FROM about_pages   WHERE active = TRUE
            UNION ALL SELECT 1, id, slug_ckb, slug_kmr FROM contact_pages WHERE active = TRUE
            UNION ALL SELECT 2, id, NULL, NULL FROM news
            UNION ALL SELECT 3, id, NULL, NULL FROM projects
            UNION ALL SELECT 4, id, NULL, NULL FROM writings
            UNION ALL SELECT 5, id, NULL, NULL FROM sound_tracks
            UNION ALL SELECT 6, id, NULL, NULL FROM videos
            UNION ALL SELECT 7, id, NULL, NULL FROM image_collections
            ORDER BY 1, 2
            """;

    /** The path segment of each section, by its number in {@link #ALL_ADDRESSES}. */
    private static final String[] SECTIONS = {
            "about", "contact", "news", "projects", "writings", "audio", "videos", "gallery"
    };

    /** About and Contact pages are addressed by their slug; every other section by its id. */
    private static final int SLUG_SECTIONS = 2;

    private final JdbcTemplate jdbc;

    @Transactional(readOnly = true)
    public SitemapResponse generate(String requestedLocale) {
        String locale = normalizeLocale(requestedLocale);
        boolean kmr = locale.equals("ku");

        List<String> paths = new ArrayList<>(List.of(
                "/" + locale,
                "/" + locale + "/about",
                "/" + locale + "/contact",
                "/" + locale + "/services",
                "/" + locale + "/donate",
                "/" + locale + "/news",
                "/" + locale + "/projects",
                "/" + locale + "/writings",
                "/" + locale + "/audio",
                "/" + locale + "/videos",
                "/" + locale + "/gallery"
        ));

        jdbc.query(ALL_ADDRESSES, row -> {
            int section = row.getInt(1);
            String address;
            if (section < SLUG_SECTIONS) {
                String slugKmr = row.getString(4);
                address = kmr && slugKmr != null ? slugKmr : row.getString(3);
                if (address == null || address.isBlank()) return;
            } else {
                address = String.valueOf(row.getLong(2));
            }
            paths.add("/" + locale + "/" + SECTIONS[section] + "/" + address);
        });

        return SitemapResponse.builder().locale(locale).paths(paths.stream().distinct().toList()).build();
    }

    private String normalizeLocale(String locale) {
        if (locale == null || locale.isBlank()) return "ckb";
        String value = locale.trim().toLowerCase(Locale.ROOT);
        return value.equals("kmr") || value.equals("ku") ? "ku" : "ckb";
    }
}
