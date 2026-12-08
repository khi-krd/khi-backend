package ak.dev.khi_backend.khi_app.service.about;

import java.util.regex.Pattern;

/**
 * Private admin notes (spec §16.8) live in the document as a {@code data-note}
 * attribute on the block they belong to. They are kept in the stored draft,
 * versions and published copy (so a discard or restore never loses them) and
 * removed from everything visitors can read.
 */
final class RichPageNotes {

    private RichPageNotes() {}

    static final int MAX_LENGTH = 500;

    /** The sanitizer always writes double-quoted attributes, with {@code "} escaped. */
    private static final Pattern NOTE = Pattern.compile("\\sdata-note=\"[^\"]*\"");

    static String strip(String html) {
        return html == null ? null : NOTE.matcher(html).replaceAll("");
    }

    /** Plain text on one line, single spaces, no control characters, capped. */
    static String clean(String raw) {
        if (raw == null) return null;
        String s = raw.replaceAll("\\p{Cntrl}", " ").replaceAll("\\s+", " ").trim();
        if (s.length() > MAX_LENGTH) s = s.substring(0, MAX_LENGTH).trim();
        return s.isEmpty() ? null : s;
    }
}
