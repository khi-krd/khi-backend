package ak.dev.khi_backend.khi_app.dto.search;

import java.time.LocalDateTime;

/**
 * The few columns a search-result card shows, read straight from the record's own table
 * ({@code findSearchRowsByIds} of each repository) — not through the entity, which would bring
 * every collection it holds eagerly along for a card that shows a title, a snippet and a cover.
 */
public record SearchRow(
        Long id,
        String titleCkb,
        String titleKmr,
        String descriptionCkb,
        String descriptionKmr,
        String coverUrl,
        LocalDateTime createdAt
) {

    /** For the types that keep one cover per language: the Sorani cover, else the Kurmanji one. */
    public SearchRow(Long id, String titleCkb, String titleKmr, String descriptionCkb, String descriptionKmr,
                     String ckbCoverUrl, String kmrCoverUrl, LocalDateTime createdAt) {
        this(id, titleCkb, titleKmr, descriptionCkb, descriptionKmr, firstNonBlank(ckbCoverUrl, kmrCoverUrl), createdAt);
    }

    private static String firstNonBlank(String first, String second) {
        if (first != null && !first.isBlank()) return first;
        if (second != null && !second.isBlank()) return second;
        return null;
    }
}
