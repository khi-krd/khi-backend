package ak.dev.khi_backend.khi_app.service.about;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Image hotspots (About page builder, spec 16.3): points on a picture that open a popup with a
 * title, a text and a link. Stored as one attribute on the picture ({@code data-hs}):
 *
 * <pre>x,y,title,text,href;x,y,title,text,href</pre>
 *
 * x / y are percentages (one decimal); the three texts are percent-encoded UTF-8 (everything but
 * A-Z a-z 0-9 . _ - becomes %XX, so "," and ";" never occur inside one). This is the Java twin of
 * {@code khi-webiste/src/rich-page/hotspots.ts}: the two must produce the same bytes.
 */
final class RichPageHotspots {

    static final int MAX = 12;
    static final int TITLE_MAX = 50;
    static final int TEXT_MAX = 200;
    static final int HREF_MAX = 300;

    private static final Pattern COORD = Pattern.compile("^\\d{1,3}(?:\\.\\d{1,2})?$");
    private static final Pattern ENCODED = Pattern.compile("^(?:[A-Za-z0-9._-]|%[0-9A-Fa-f]{2})*$");

    private RichPageHotspots() {}

    private record Spot(double x, double y, String title, String text, String href) {}

    /** The canonical stored form of whatever was sent ("" when there is no valid hotspot). */
    static String normalize(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        List<Spot> spots = new ArrayList<>();
        for (String part : raw.split(";", -1)) {
            if (spots.size() >= MAX) break;
            String[] f = part.split(",", -1);
            if (f.length != 5 || !COORD.matcher(f[0]).matches() || !COORD.matcher(f[1]).matches()) continue;
            String title = decode(f[2]);
            String text = decode(f[3]);
            String href = decode(f[4]);
            if (title == null || text == null || href == null) continue;
            Spot spot = tidy(Double.parseDouble(f[0]), Double.parseDouble(f[1]), title, text, href);
            if (spot != null) spots.add(spot);
        }
        StringBuilder out = new StringBuilder();
        for (Spot s : spots) {
            if (out.length() > 0) out.append(';');
            out.append(RichPageSanitizer.fmt(s.x())).append(',').append(RichPageSanitizer.fmt(s.y())).append(',')
                    .append(encode(s.title())).append(',').append(encode(s.text())).append(',')
                    .append(encode(s.href()));
        }
        return out.toString();
    }

    private static Spot tidy(double x, double y, String rawTitle, String rawText, String rawHref) {
        String title = clean(rawTitle, TITLE_MAX);
        String text = clean(rawText, TEXT_MAX);
        if (title.isEmpty() && text.isEmpty()) return null;
        String link = rawHref.replaceAll("^ +| +$", "");
        String href = !link.isEmpty() && link.length() <= HREF_MAX && RichPageSanitizer.isSafeHref(link) ? link : "";
        return new Spot(round1(x), round1(y), title, text, href);
    }

    private static double round1(double n) {
        return Math.round(Math.min(100, Math.max(0, n)) * 10) / 10.0;
    }

    /** One line of plain text: control characters become spaces, runs of spaces collapse, ends trimmed. */
    private static String clean(String value, int max) {
        String s = value.replaceAll("[\\u0000-\\u001f\\u007f]", " ").replaceAll(" {2,}", " ").replaceAll("^ +", "");
        if (s.length() > max) s = s.substring(0, max);
        return s.replaceAll(" +$", "");
    }

    private static String encode(String value) {
        StringBuilder out = new StringBuilder();
        for (byte b : value.getBytes(StandardCharsets.UTF_8)) {
            int c = b & 0xff;
            boolean safe = (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                    || c == '.' || c == '_' || c == '-';
            if (safe) out.append((char) c);
            else out.append('%').append(Character.toUpperCase(Character.forDigit(c >> 4, 16)))
                    .append(Character.toUpperCase(Character.forDigit(c & 0xf, 16)));
        }
        return out.toString();
    }

    /** Strict: only the safe set and %XX are accepted, and the bytes must be valid UTF-8 (else null). */
    private static String decode(String value) {
        if (!ENCODED.matcher(value).matches()) return null;
        byte[] bytes = new byte[value.length()];
        int n = 0;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '%') {
                bytes[n++] = (byte) Integer.parseInt(value.substring(i + 1, i + 3), 16);
                i += 2;
            } else {
                bytes[n++] = (byte) c;
            }
        }
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes, 0, n))
                    .toString();
        } catch (CharacterCodingException e) {
            return null;
        }
    }
}
