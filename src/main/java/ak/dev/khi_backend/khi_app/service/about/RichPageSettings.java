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
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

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
            "quote", "pull", "callout", "code", "link", "list", "cardtitle", "cardtext");
    private static final List<String> SCOPES = List.of("all", "ckb", "ku");
    private static final Set<String> CASES = Set.of("none", "upper", "lower", "capitalize", "smallcaps");
    private static final Set<String> DECORATIONS = Set.of("none", "underline");
    static final int MAX_CUSTOM = 40;
    static final int MAX_TEMPLATES = 40;
    static final int MAX_TEMPLATE_HTML = 60000;
    private static final Set<String> TEMPLATE_KINDS = Set.of("section", "block", "table");
    /** Keys only the dashboard needs — never sent with the public About page. */
    private static final Set<String> ADMIN_ONLY = Set.of("templates", "saved");
    private static final Set<String> SHADOWS = Set.of("none", "soft", "medium", "strong");
    private static final Set<String> BUTTONS = Set.of("square", "rounded", "pill");
    private static final Pattern HTTPS_URL = Pattern.compile("^https://[^\\s\"'<>]+$", Pattern.CASE_INSENSITIVE);
    private static final Pattern SITE_PATH = Pattern.compile("^/(?!/)[^\\s\"'<>]*$");
    private static final Pattern PHONE = Pattern.compile("^[+\\d][\\d\\s().-]{2,30}$");
    private static final Pattern EMAIL = Pattern.compile("^[^\\s@<>\"']{1,64}@[^\\s@<>\"']{1,200}\\.[A-Za-z]{2,24}$");
    static final int MAX_SAVED = 24;
    static final int MAX_SNIPPETS = 30;
    static final int SNIPPET_MAX = 300;
    static final Pattern SNIPPET_ID = Pattern.compile("^[a-z][a-z0-9-]{0,23}$");

    /**
     * Anything (a JSON string, a parsed map, null) → canonical JSON, or
     * {@code null} when nothing is set (the page keeps its own design).
     */
    static String normalize(Object raw) {
        return normalize(raw, null);
    }

    /**
     * Same, and keeps saved templates: their HTML goes through {@code sanitizeHtml}
     * (the rich-page allow-list); without one, templates are dropped.
     */
    static String normalize(Object raw, UnaryOperator<String> sanitizeHtml) {
        Map<String, Object> clean = normalizeMap(raw, sanitizeHtml);
        @SuppressWarnings("unchecked")
        boolean empty = ((Map<String, Object>) clean.get("styles")).isEmpty()
                && ((List<Object>) clean.get("custom")).isEmpty()
                && clean.size() == 3;
        if (empty) return null;
        try {
            return JSON.writeValueAsString(clean);
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    /** Stored JSON → the map the public page gets: admin-only keys removed. */
    static Map<String, Object> parsePublic(String stored) {
        Map<String, Object> all = parse(stored);
        if (all == null) return null;
        for (String key : ADMIN_ONLY) all.remove(key);
        return all;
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

    static Map<String, Object> normalizeMap(Object raw) {
        return normalizeMap(raw, null);
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> normalizeMap(Object raw, UnaryOperator<String> sanitizeHtml) {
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
        List<Object> templates = templates(v.get("templates"), sanitizeHtml);
        if (!templates.isEmpty()) out.put("templates", templates);
        Map<String, Object> theme = theme(v.get("theme"));
        if (theme != null) out.put("theme", theme);
        Map<String, Object> visitor = visitor(v.get("visitor"));
        if (visitor != null) out.put("visitor", visitor);
        if (v.get("seo") instanceof Map<?, ?> seoIn) {
            Map<String, Object> seo = new LinkedHashMap<>();
            Map<String, Object> ckb = seoLang(seoIn.get("ckb"));
            Map<String, Object> ku = seoLang(seoIn.get("ku"));
            if (ckb != null) seo.put("ckb", ckb);
            if (ku != null) seo.put("ku", ku);
            if (!seo.isEmpty()) out.put("seo", seo);
        }
        Map<String, Object> org = org(v.get("org"));
        if (org != null) out.put("org", org);
        Map<String, Object> saved = saved(v.get("saved"));
        if (saved != null) out.put("saved", saved);
        List<Object> snippets = snippets(v.get("snippets"));
        if (!snippets.isEmpty()) out.put("snippets", snippets);
        return out;
    }

    /** Reusable texts (spec §16.2): a valid, unique id and one value per language. */
    private static List<Object> snippets(Object raw) {
        List<Object> out = new ArrayList<>();
        if (!(raw instanceof List<?> list)) return out;
        Set<String> seen = new HashSet<>();
        for (Object o : list) {
            if (out.size() >= MAX_SNIPPETS) break;
            if (!(o instanceof Map<?, ?> r)) continue;
            String id = r.get("id") instanceof String s ? s.trim() : "";
            if (!SNIPPET_ID.matcher(id).matches() || !seen.add(id)) continue;
            String ckb = clip(r.get("ckb"), SNIPPET_MAX);
            String ku = clip(r.get("ku"), SNIPPET_MAX);
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", id);
            item.put("ckb", ckb == null ? "" : ckb);
            item.put("ku", ku == null ? "" : ku);
            out.add(item);
        }
        return out;
    }

    /** A hex / rgb colour; palette names are refused (they would point at themselves). */
    private static String literalColor(Object raw) {
        String c = RichTextFormats.color(str(raw));
        return c == null || RichTextFormats.PALETTE.contains(c) ? null : c;
    }

    /** Absolute https URL or a site path; nothing else. */
    static String safeUrl(Object raw, int max) {
        if (!(raw instanceof String s)) return null;
        String v = s.trim();
        if (v.isEmpty() || v.length() > max) return null;
        return HTTPS_URL.matcher(v).matches() || SITE_PATH.matcher(v).matches() ? v : null;
    }

    private static String clip(Object raw, int max) {
        if (!(raw instanceof String s)) return null;
        String v = s.replaceAll("\\s+", " ").trim();
        if (v.length() > max) v = v.substring(0, max);
        return v.isEmpty() ? null : v;
    }

    private static Map<String, Object> theme(Object raw) {
        if (!(raw instanceof Map<?, ?> r)) return null;
        Map<String, Object> out = new LinkedHashMap<>();
        String primary = literalColor(r.get("primary"));
        if (primary != null) out.put("primary", primary);
        String accent = literalColor(r.get("accent"));
        if (accent != null) out.put("accent", accent);
        Double radius = RichTextFormats.clamp(str(r.get("radius")), 0, 32, 0);
        if (radius != null) out.put("radius", num(radius));
        String shadow = RichTextFormats.oneOf(str(r.get("shadow")), SHADOWS);
        if (shadow != null) out.put("shadow", shadow);
        String button = RichTextFormats.oneOf(str(r.get("button")), BUTTONS);
        if (button != null) out.put("button", button);
        Double spacing = RichTextFormats.clamp(str(r.get("spacing")), 0.75, 1.5, 2);
        if (spacing != null && spacing != 1.0) out.put("spacing", num(spacing));
        return out.isEmpty() ? null : out;
    }

    private static Map<String, Object> visitor(Object raw) {
        if (!(raw instanceof Map<?, ?> r)) return null;
        Map<String, Object> out = new LinkedHashMap<>();
        for (String k : List.of("progress", "backTop", "share")) {
            if (Boolean.TRUE.equals(r.get(k))) out.put(k, true);
        }
        return out.isEmpty() ? null : out;
    }

    private static Map<String, Object> seoLang(Object raw) {
        if (!(raw instanceof Map<?, ?> r)) return null;
        Map<String, Object> out = new LinkedHashMap<>();
        String title = clip(r.get("title"), 120);
        if (title != null) out.put("title", title);
        String description = clip(r.get("description"), 300);
        if (description != null) out.put("description", description);
        String image = safeUrl(r.get("image"), 500);
        if (image != null) out.put("image", image);
        return out.isEmpty() ? null : out;
    }

    private static Map<String, Object> org(Object raw) {
        if (!(raw instanceof Map<?, ?> r)) return null;
        Map<String, Object> out = new LinkedHashMap<>();
        String name = clip(r.get("name"), 200);
        if (name != null) out.put("name", name);
        String logo = safeUrl(r.get("logo"), 500);
        if (logo != null) out.put("logo", logo);
        String address = clip(r.get("address"), 200);
        if (address != null) out.put("address", address);
        String phone = clip(r.get("phone"), 32);
        if (phone != null && PHONE.matcher(phone).matches()) out.put("phone", phone);
        String email = clip(r.get("email"), 254);
        if (email != null && EMAIL.matcher(email).matches()) out.put("email", email);
        if (r.get("social") instanceof List<?> list) {
            List<Object> social = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            for (Object o : list) {
                String u = safeUrl(o, 500);
                if (u != null && u.startsWith("https://") && seen.add(u) && social.size() < 8) social.add(u);
            }
            if (!social.isEmpty()) out.put("social", social);
        }
        return out.isEmpty() ? null : out;
    }

    private static Map<String, Object> saved(Object raw) {
        if (!(raw instanceof Map<?, ?> r)) return null;
        List<Object> colors = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        if (r.get("colors") instanceof List<?> list) {
            for (Object o : list) {
                String c = literalColor(o);
                if (c != null && seen.add(c) && colors.size() < MAX_SAVED) colors.add(c);
            }
        }
        List<Object> gradients = new ArrayList<>();
        Set<String> seenG = new HashSet<>();
        if (r.get("gradients") instanceof List<?> list) {
            for (Object o : list) {
                String[] parts = String.valueOf(o).trim().split("\\s+");
                if (parts.length != 2) continue;
                String a = literalColor(parts[0]);
                String b = literalColor(parts[1]);
                if (a == null || b == null) continue;
                String g = a + " " + b;
                if (seenG.add(g) && gradients.size() < MAX_SAVED) gradients.add(g);
            }
        }
        if (colors.isEmpty() && gradients.isEmpty()) return null;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("colors", colors);
        out.put("gradients", gradients);
        return out;
    }

    /** Saved section / block / table designs: id, name, kind and sanitized HTML. */
    private static List<Object> templates(Object raw, UnaryOperator<String> sanitizeHtml) {
        List<Object> out = new ArrayList<>();
        if (sanitizeHtml == null || !(raw instanceof List<?> list)) return out;
        Set<String> seen = new HashSet<>();
        for (Object o : list) {
            if (out.size() >= MAX_TEMPLATES) break;
            if (!(o instanceof Map<?, ?> t)) continue;
            String id = t.get("id") instanceof String s ? s : "";
            String name = t.get("name") instanceof String s ? s.trim() : "";
            String kind = t.get("kind") instanceof String s ? s : "";
            String html = t.get("html") instanceof String s ? s : "";
            if (!RichTextFormats.CUSTOM_STYLE_ID.matcher(id).matches() || seen.contains(id)) continue;
            if (name.isEmpty() || !TEMPLATE_KINDS.contains(kind) || html.isEmpty() || html.length() > MAX_TEMPLATE_HTML) continue;
            if (name.length() > 60) name = name.substring(0, 60);
            String clean = sanitizeHtml.apply(html);
            if (clean == null || clean.isBlank()) continue;
            seen.add(id);
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", id);
            item.put("name", name);
            item.put("kind", kind);
            item.put("html", clean);
            out.add(item);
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
