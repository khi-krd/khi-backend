package ak.dev.khi_backend.khi_app.service.about;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Text formats of the About rich page (spec §4) — the server-side mirror of
 * the website's {@code src/rich-page/formats.ts}. Every value is checked
 * against the same vocabulary and ranges, and every inline style is rebuilt
 * from the validated data-* attributes (custom properties only), so nothing
 * an editor sends is trusted as is.
 */
final class RichTextFormats {

    private RichTextFormats() {}

    // ── Vocabulary (keep in step with formats.ts / icons.ts) ─────────────────

    static final Set<String> PALETTE = Set.of(
            "fg", "muted", "primary", "brand", "border", "surface", "sunken",
            "info", "success", "warning", "danger");
    static final Set<String> FONTS = Set.of("body", "heading", "vazirmatn", "archivo", "clash", "mono");
    /** icons.ts ICON_NAMES (generated from Heroicons). */
    static final Set<String> ICONS = Set.of(
            "info", "success", "warning", "danger", "note", "idea", "question", "star", "heart",
            "sparkles", "flag", "bell", "bookmark", "megaphone", "chat", "book", "academic",
            "music", "camera", "film", "users", "home", "globe", "map", "phone", "mail", "clock",
            "calendar", "gift", "trophy", "check", "x", "minus", "plus", "arrow", "arrow-back");
    static final Set<String> PARAGRAPH_VARIANTS = Set.of("rc-lead", "rc-small", "rc-caption");
    static final Set<String> ALIGNS = Set.of("start", "center", "end", "justify", "left", "right");
    static final Set<String> LINE_HEIGHTS = Set.of("compact", "relaxed", "loose");
    static final Set<String> BOX_KINDS = Set.of("side", "box");
    static final Set<String> BOX_PADS = Set.of("s", "l");
    static final Set<String> COL_GAPS = Set.of("s", "l");
    static final Set<String> TEXT_CASES = Set.of("upper", "lower", "capitalize", "smallcaps");
    static final Set<String> SHADOWS = Set.of("soft", "lift", "glow");
    static final Set<String> UNDERLINES = Set.of("dotted", "dashed", "double", "wavy");
    static final Set<String> QUOTES = Set.of("mark", "box", "center", "pull");
    static final Set<String> DIVIDERS = Set.of("dashed", "dotted", "double", "short", "icon");
    static final Set<String> TONES = Set.of("info", "success", "warning", "note", "custom");
    static final Map<String, String> TONE_ICON = Map.of(
            "info", "info", "success", "success", "warning", "warning", "note", "note", "custom", "star");
    static final Set<String> BULLETS = Set.of(
            "disc", "circle", "square", "dash", "check", "arrow", "star", "icon", "checklist");
    static final Set<String> NUMBERS = Set.of(
            "decimal", "arabic-indic", "abjad", "lower-alpha", "upper-alpha", "lower-roman", "upper-roman");
    static final Set<String> MARKER_SIZES = Set.of("s", "l");
    static final Set<String> SPACINGS = Set.of("compact", "relaxed");
    static final Set<String> CHECKS = Set.of("yes", "no", "partial");
    static final Pattern CUSTOM_STYLE_ID = Pattern.compile("^[a-z][a-z0-9-]{0,39}$");
    static final Pattern CODE_LANGUAGE = Pattern.compile("^language-[a-z0-9+#-]{1,20}$");

    private static final Pattern HEX = Pattern.compile("^#(?:[0-9a-fA-F]{3}|[0-9a-fA-F]{4}|[0-9a-fA-F]{6}|[0-9a-fA-F]{8})$");
    private static final Pattern RGB = Pattern.compile(
            "^rgba?\\(\\s*\\d{1,3}%?\\s*,\\s*\\d{1,3}%?\\s*,\\s*\\d{1,3}%?\\s*(?:,\\s*(?:0|1|0?\\.\\d+)\\s*)?\\)$");
    private static final Pattern PALETTE_VAR = Pattern.compile("^var\\(--rc-c-([a-z-]+)\\)$");

    // ── Values ───────────────────────────────────────────────────────────────

    /** formats.ts normalizeColor: "#hex" (lower case), "rgb(…)" without spaces, or a palette name. */
    static String color(String value) {
        if (value == null) return null;
        String v = value.trim();
        if (HEX.matcher(v).matches()) return v.toLowerCase();
        if (RGB.matcher(v).matches()) return v.replaceAll("\\s+", "");
        var m = PALETTE_VAR.matcher(v);
        String name = m.matches() ? m.group(1) : v;
        return PALETTE.contains(name) ? name : null;
    }

    /** formats.ts colorCss. */
    static String colorCss(String stored) {
        return PALETTE.contains(stored) ? "var(--rc-c-" + stored + ")" : stored;
    }

    /** A CSS colour value written by the editor (hex, rgb or var(--rc-c-name)). */
    static boolean isCssColor(String value) {
        return value != null && color(value) != null;
    }

    static Double clamp(String value, double min, double max, int digits) {
        if (value == null) return null;
        double n;
        try {
            n = Double.parseDouble(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
        if (!Double.isFinite(n)) return null;
        double f = Math.pow(10, digits);
        double r = Math.round(Math.min(max, Math.max(min, n)) * f) / f;
        return r == 0 ? 0.0 : r;
    }

    static String oneOf(String value, Set<String> allowed) {
        return value != null && allowed.contains(value) ? value : null;
    }

    static String fmt(double n) {
        BigDecimal stripped = BigDecimal.valueOf(n).stripTrailingZeros();
        return stripped.signum() == 0 ? "0" : stripped.toPlainString();
    }

    private static String styleOf(List<String> parts) {
        return parts.isEmpty() ? null : String.join(" ", parts);
    }

    private static void putStyle(Map<String, String> out, List<String> parts) {
        String s = styleOf(parts);
        if (s != null) out.put("style", s);
    }

    // ── Paragraph / heading ──────────────────────────────────────────────────

    /**
     * formats.ts blockSettingsAttrs(normalizeBlockSettings(…)) plus text-align,
     * written into {@code out}. {@code in} holds the element's attributes.
     */
    static void blockAttributes(Map<String, String> in, String textAlign, Map<String, String> out) {
        List<String> style = new ArrayList<>();
        if (textAlign != null && ALIGNS.contains(textAlign)) style.add("text-align: " + textAlign + ";");

        Double indent = clamp(in.get("data-indent"), 0, 8, 0);
        if (indent != null && indent > 0) out.put("data-indent", fmt(indent));
        if (in.containsKey("data-first-line")) out.put("data-first-line", "");

        String lh = in.get("data-lh");
        if (lh != null && LINE_HEIGHTS.contains(lh)) {
            out.put("data-lh", lh);
        } else {
            Double n = clamp(lh, 1, 3, 2);
            if (n != null) {
                out.put("data-lh", fmt(n));
                style.add("--lh: " + fmt(n) + ";");
            }
        }
        for (String[] k : new String[][]{{"data-sb", "--sb"}, {"data-sa", "--sa"}}) {
            Double v = clamp(in.get(k[0]), 0, 4, 2);
            if (v != null) {
                out.put(k[0], fmt(v));
                style.add(k[1] + ": " + fmt(v) + "em;");
            }
        }
        String box = oneOf(in.get("data-box"), BOX_KINDS);
        if (box != null) {
            out.put("data-box", box);
            String bg = color(in.get("data-box-bg"));
            if (bg != null) {
                out.put("data-box-bg", bg);
                style.add("--bxb: " + colorCss(bg) + ";");
            }
            String border = color(in.get("data-box-border"));
            if (border != null) {
                out.put("data-box-border", border);
                style.add("--bxc: " + colorCss(border) + ";");
            }
            String pad = oneOf(in.get("data-box-pad"), BOX_PADS);
            if (pad != null) out.put("data-box-pad", pad);
            if (in.containsKey("data-box-round")) out.put("data-box-round", "");
        }
        Double drop = clamp(in.get("data-drop"), 2, 4, 0);
        if (drop != null) {
            out.put("data-drop", fmt(drop));
            String dc = color(in.get("data-drop-color"));
            if (dc != null) {
                out.put("data-drop-color", dc);
                style.add("--dcc: " + colorCss(dc) + ";");
            }
            String df = oneOf(in.get("data-drop-font"), FONTS);
            if (df != null) out.put("data-drop-font", df);
        }
        Double cols = clamp(in.get("data-cols"), 2, 3, 0);
        if (cols != null) {
            out.put("data-cols", fmt(cols));
            String gap = oneOf(in.get("data-col-gap"), COL_GAPS);
            if (gap != null) out.put("data-col-gap", gap);
            if (in.containsKey("data-col-rule")) out.put("data-col-rule", "");
        }
        if (in.containsKey("data-wrap")) out.put("data-wrap", "");
        if (in.containsKey("data-no-hyphens")) out.put("data-no-hyphens", "");
        putStyle(out, style);
    }

    static void headingLook(Map<String, String> in, String tag, Map<String, String> out) {
        Double look = clamp(in.get("data-look"), 1, 6, 0);
        if (look != null && !tag.equals("h" + fmt(look))) out.put("data-look", fmt(look));
    }

    // ── Inline ───────────────────────────────────────────────────────────────

    /**
     * textStyle span: formats.ts inlineStyleAttrs + the old editor's colour /
     * size / family declarations (validated by the caller), rebuilt together.
     */
    static void inlineAttributes(Map<String, String> in, List<String> legacyStyle, Map<String, String> out) {
        List<String> style = new ArrayList<>(legacyStyle);
        Double fs = clamp(in.get("data-fs"), 0.625, 6, 3);
        if (fs != null) {
            out.put("data-fs", fmt(fs));
            style.add("--fs: " + fmt(fs) + "rem;");
        }
        Double fw = clamp(in.get("data-fw"), 100, 900, 0);
        if (fw != null) out.put("data-fw", fmt(Math.round(fw / 100) * 100.0));
        Double ls = clamp(in.get("data-ls"), -0.05, 0.5, 3);
        if (ls != null) {
            out.put("data-ls", fmt(ls));
            style.add("--ls: " + fmt(ls) + "em;");
        }
        String c = oneOf(in.get("data-case"), TEXT_CASES);
        if (c != null) out.put("data-case", c);
        String shadow = oneOf(in.get("data-shadow"), SHADOWS);
        if (shadow != null) out.put("data-shadow", shadow);
        String grad = in.get("data-grad");
        if (grad != null) {
            String[] parts = grad.trim().split("\\s+");
            String g1 = parts.length == 2 ? color(parts[0]) : null;
            String g2 = parts.length == 2 ? color(parts[1]) : null;
            if (g1 != null && g2 != null) {
                out.put("data-grad", g1 + " " + g2);
                style.add("--g1: " + colorCss(g1) + "; --g2: " + colorCss(g2) + ";");
            }
        }
        String font = oneOf(in.get("data-font"), FONTS);
        if (font != null) out.put("data-font", font);
        String cs = in.get("data-cs");
        if (cs != null && CUSTOM_STYLE_ID.matcher(cs).matches()) out.put("data-cs", cs);
        putStyle(out, style);
    }

    /** Tooltip span: text kept (cut to 300), shown via CSS; empty → dropped. */
    static boolean tooltip(Map<String, String> in, Map<String, String> out) {
        String tip = in.get("data-tip");
        if (tip == null || tip.isBlank()) return false;
        String t = tip.trim();
        if (t.length() > 300) t = t.substring(0, 300);
        out.put("class", "rc-tip");
        out.put("tabindex", "0");
        out.put("data-tip", t);
        out.put("aria-description", t);
        return true;
    }

    static void underline(Map<String, String> in, Map<String, String> out) {
        List<String> style = new ArrayList<>();
        String u = oneOf(in.get("data-u"), UNDERLINES);
        if (u != null) out.put("data-u", u);
        String c = color(in.get("data-uc"));
        if (c != null) {
            out.put("data-uc", c);
            style.add("--uc: " + colorCss(c) + ";");
        }
        Double t = clamp(in.get("data-ut"), 1, 6, 0);
        if (t != null) {
            out.put("data-ut", fmt(t));
            style.add("--ut: " + fmt(t) + "px;");
        }
        putStyle(out, style);
    }

    static void highlight(Map<String, String> in, Map<String, String> out) {
        String c = color(in.get("data-color"));
        if (c != null) {
            out.put("data-color", c);
            out.put("style", "--hl: " + colorCss(c) + ";");
        }
    }

    // ── Blocks ───────────────────────────────────────────────────────────────

    static void list(Map<String, String> in, boolean ordered, Map<String, String> out) {
        String style = oneOf(in.get("data-style"), ordered ? NUMBERS : BULLETS);
        if (style != null) out.put("data-style", style);
        if ("icon".equals(style)) {
            String icon = oneOf(in.get("data-icon"), ICONS);
            out.put("data-icon", icon != null ? icon : "star");
        }
        String mc = color(in.get("data-marker-color"));
        if (mc != null) {
            out.put("data-marker-color", mc);
            out.put("style", "--mc: " + colorCss(mc) + ";");
        }
        String size = oneOf(in.get("data-marker-size"), MARKER_SIZES);
        if (size != null) out.put("data-marker-size", size);
        String spacing = oneOf(in.get("data-spacing"), SPACINGS);
        if (spacing != null) out.put("data-spacing", spacing);
        if (ordered) {
            Double start = clamp(in.get("start"), 1, 9999, 0);
            if (start != null && start != 1) out.put("start", fmt(start));
            if (in.containsKey("reversed")) out.put("reversed", "");
        }
    }

    static void callout(Map<String, String> in, Map<String, String> out) {
        String tone = oneOf(in.get("data-tone"), TONES);
        if (tone == null) tone = "info";
        String iconIn = in.get("data-icon");
        String icon = "none".equals(iconIn) ? "none" : oneOf(iconIn, ICONS);
        out.put("data-tone", tone);
        out.put("data-icon", icon != null ? icon : TONE_ICON.get(tone));
        if ("custom".equals(tone)) {
            List<String> style = new ArrayList<>();
            String bg = color(in.get("data-bg"));
            if (bg != null) {
                out.put("data-bg", bg);
                style.add("--cb: " + colorCss(bg) + ";");
            }
            String border = color(in.get("data-border"));
            if (border != null) {
                out.put("data-border", border);
                style.add("--cbd: " + colorCss(border) + ";");
            }
            putStyle(out, style);
        }
    }

    static void divider(Map<String, String> in, Map<String, String> out) {
        String v = oneOf(in.get("data-variant"), DIVIDERS);
        if (v == null) return;
        out.put("data-variant", v);
        if ("icon".equals(v)) {
            String icon = oneOf(in.get("data-icon"), ICONS);
            out.put("data-icon", icon != null ? icon : "star");
        }
    }

    static Map<String, String> ordered(Map<String, String> m) {
        return new LinkedHashMap<>(m);
    }
}
