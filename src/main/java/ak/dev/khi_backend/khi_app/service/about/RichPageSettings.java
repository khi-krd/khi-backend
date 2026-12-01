package ak.dev.khi_backend.khi_app.service.about;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Page-level text styles of the About rich page (spec §4.5) — the server's
 * mirror of formats.ts {@code normalizeTextStyles}. Anything unknown is
 * dropped and every number clamped, so the stored JSON only ever holds
 * values the website can turn into CSS custom properties safely.
 *
 * <pre>{ "v": 1,
 *   "styles": { "p": { "all": {…}, "ckb": {…}, "ku": {…} }, … },
 *   "custom": [ { "id": "note", "name": "Highlighted note", "props": {…} } ] }</pre>
 */
final class RichPageSettings {

    private RichPageSettings() {}

    private static final ObjectMapper JSON = new ObjectMapper();

    static final List<String> STYLE_IDS = List.of(
            "p", "lead", "small", "caption", "h1", "h2", "h3", "h4", "h5", "h6",
            "quote", "pull", "callout", "code", "link", "list");
    private static final List<String> SCOPES = List.of("all", "ckb", "ku");
    private static final Set<String> CASES = Set.of("none", "upper", "lower", "capitalize", "smallcaps");
    private static final Set<String> DECORATIONS = Set.of("none", "underline");
    static final int MAX_CUSTOM = 40;

    /**
     * Anything (a JSON string, a parsed map, null) → canonical JSON, or
     * {@code null} when nothing is set (the page keeps its own design).
     */
    static String normalize(Object raw) {
        Map<String, Object> clean = normalizeMap(raw);
        @SuppressWarnings("unchecked")
        boolean empty = ((Map<String, Object>) clean.get("styles")).isEmpty()
                && ((List<Object>) clean.get("custom")).isEmpty();
        if (empty) return null;
        try {
            return JSON.writeValueAsString(clean);
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    /** Stored JSON → a map for API responses ({@code null} stays null). */
    static Map<String, Object> parse(String stored) {
        if (stored == null || stored.isBlank()) return null;
        try {
            return JSON.readValue(stored, new TypeReference<LinkedHashMap<String, Object>>() {});
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> normalizeMap(Object raw) {
        Object value = raw;
        if (value instanceof String s) {
            try {
                value = JSON.readValue(s, Object.class);
            } catch (JsonProcessingException e) {
                value = null;
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("v", 1);
        Map<String, Object> styles = new LinkedHashMap<>();
        List<Object> custom = new ArrayList<>();
        out.put("styles", styles);
        out.put("custom", custom);
        if (!(value instanceof Map<?, ?> v)) return out;

        if (v.get("styles") instanceof Map<?, ?> in) {
            for (String id : STYLE_IDS) {
                if (!(in.get(id) instanceof Map<?, ?> entry)) continue;
                Map<String, Object> e = new LinkedHashMap<>();
                for (String scope : SCOPES) {
                    Map<String, Object> p = props(entry.get(scope));
                    if (p != null) e.put(scope, p);
                }
                if (!e.isEmpty()) styles.put(id, e);
            }
        }
        if (v.get("custom") instanceof List<?> list) {
            Set<String> seen = new HashSet<>();
            for (Object o : list) {
                if (custom.size() >= MAX_CUSTOM) break;
                if (!(o instanceof Map<?, ?> c)) continue;
                String id = c.get("id") instanceof String s ? s : "";
                if (!RichTextFormats.CUSTOM_STYLE_ID.matcher(id).matches() || seen.contains(id)) continue;
                String name = c.get("name") instanceof String s ? s.trim() : "";
                if (name.length() > 60) name = name.substring(0, 60);
                if (name.isEmpty()) continue;
                seen.add(id);
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", id);
                item.put("name", name);
                Map<String, Object> p = props(c.get("props"));
                item.put("props", p == null ? new LinkedHashMap<>() : p);
                custom.add(item);
            }
        }
        return out;
    }

    private static Map<String, Object> props(Object raw) {
        if (!(raw instanceof Map<?, ?> r)) return null;
        Map<String, Object> out = new LinkedHashMap<>();
        String font = RichTextFormats.oneOf(str(r.get("font")), RichTextFormats.FONTS);
        if (font != null) out.put("font", font);
        Double weight = RichTextFormats.clamp(str(r.get("weight")), 100, 900, 0);
        if (weight != null) out.put("weight", num(Math.round(weight / 100) * 100.0));
        if (r.get("size") instanceof Map<?, ?> s) {
            Map<String, Object> size = new LinkedHashMap<>();
            for (String k : List.of("d", "t", "m")) {
                Double v = RichTextFormats.clamp(str(s.get(k)), 0.625, 6, 3);
                if (v != null) size.put(k, num(v));
            }
            if (!size.isEmpty()) out.put("size", size);
        }
        Double lh = RichTextFormats.clamp(str(r.get("lh")), 1, 3, 2);
        if (lh != null) out.put("lh", num(lh));
        Double ls = RichTextFormats.clamp(str(r.get("ls")), -0.05, 0.5, 3);
        if (ls != null) out.put("ls", num(ls));
        for (String k : List.of("color", "hover", "bg")) {
            String c = RichTextFormats.color(str(r.get(k)));
            if (c != null) out.put(k, c);
        }
        for (String k : List.of("sa", "sb")) {
            Double v = RichTextFormats.clamp(str(r.get(k)), 0, 4, 2);
            if (v != null) out.put(k, num(v));
        }
        String c = RichTextFormats.oneOf(str(r.get("case")), CASES);
        if (c != null) out.put("case", c);
        String d = RichTextFormats.oneOf(str(r.get("deco")), DECORATIONS);
        if (d != null) out.put("deco", d);
        if (r.get("italic") instanceof Boolean b) out.put("italic", b);
        return out.isEmpty() ? null : out;
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    /** Whole numbers as integers (1, not 1.0) — the same JSON the website writes. */
    private static Object num(double v) {
        return v == Math.rint(v) ? (Object) (long) v : (Object) v;
    }
}
