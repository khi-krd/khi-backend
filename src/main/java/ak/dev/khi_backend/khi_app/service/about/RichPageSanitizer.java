package ak.dev.khi_backend.khi_app.service.about;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Attribute;
import org.jsoup.nodes.Comment;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Entities;
import org.jsoup.nodes.Node;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * RichPageSanitizer — server-side allow-list for the About page rich document.
 *
 * <p>Keeps exactly the HTML the dashboard's rich-page editor produces (the
 * shared schema in {@code khi-webiste/src/rich-page/schema.ts}) and nothing
 * else:</p>
 * <ul>
 *   <li>tags: text blocks, lists, quotes, {@code <hr>}, basic inline marks,
 *       links, and the {@code rc-*} image / video / card structures;</li>
 *   <li>classes: only the {@code rc-*} names the schema emits;</li>
 *   <li>data attributes: only the schema's, with every number parsed and
 *       clamped into its range and every enum checked;</li>
 *   <li>no free inline style: {@code .rc-img} style is rebuilt from the
 *       validated numbers; elsewhere only {@code text-align} and the existing
 *       editor's font size / colour / family survive, each value checked;</li>
 *   <li>no scripts, no event handlers, no {@code javascript:} or {@code data:}
 *       URLs, and iframes only as YouTube / Vimeo players rebuilt from a
 *       validated id.</li>
 * </ul>
 *
 * <p>Text is never altered — only markup is removed. Output of the editor is a
 * fixed point: sanitizing it again returns the same HTML.</p>
 */
@Component
public class RichPageSanitizer {

    /** Removed together with everything inside them. */
    private static final Set<String> DROP_WITH_CONTENT = Set.of(
            "script", "style", "noscript", "template", "object", "embed", "applet",
            "form", "input", "button", "select", "option", "textarea", "math",
            "link", "meta", "base", "head", "title", "frame", "frameset", "canvas",
            "audio", "source", "track");

    private static final Set<String> ALLOWED_TAGS = Set.of(
            "p", "h1", "h2", "h3", "h4", "h5", "h6", "br", "strong", "b", "em", "i", "u",
            "a", "ul", "ol", "li", "blockquote", "hr", "span", "img", "div", "article",
            "iframe", "figure", "figcaption", "section",
            "table", "thead", "tbody", "tfoot", "tr", "th", "td",
            "colgroup", "col", "caption", "svg", "path",
            // Text formats (spec §4) — attributes checked by RichTextFormats.
            "pre", "code", "s", "sup", "sub", "mark", "kbd", "abbr", "bdi", "dl", "dt", "dd",
            // About blocks (spec §9).
            "details", "summary", "nav", "video");

    private static final Map<String, Set<String>> CLASSES = Map.ofEntries(
            Map.entry("span", Set.of("rc-img", "rc-img-cap", "rc-tip", "rc-card-badge",
                    "rc-tl-when", "rc-stat-num", "rc-stat-label", "rc-quote-name", "rc-quote-role",
                    "rc-icon", "rc-icon-glyph", "rc-icon-sm", "rc-icon-md", "rc-icon-lg", "rc-icon-xl",
                    "rc-logo", "rc-logo-empty", "rc-soc", "rc-soc-empty", "rc-soc-svg",
                    "rc-marquee-item", "rc-snip")),
            Map.entry("section", Set.of("rc-sec")),
            Map.entry("div", Set.of("rc-video", "rc-video-file", "rc-cards", "rc-card-media",
                    "rc-card-body", "rc-sec-body", "rc-cols", "rc-col", "rc-spacer", "rc-btns",
                    "rc-callout", "rc-callout-body", "rc-tbox", "rc-free-item",
                    "rc-tl", "rc-tl-item", "rc-tl-head", "rc-stats", "rc-stat", "rc-faq", "rc-faq-a",
                    "rc-logos", "rc-gallery", "rc-gal-empty", "rc-map", "rc-map-empty", "rc-social",
                    "rc-shape", "rc-shape-rect", "rc-shape-circle", "rc-shape-line",
                    // Extra blocks (spec §16.3–16.5).
                    "rc-more-body", "rc-steps", "rc-step", "rc-bars", "rc-bar", "rc-flips", "rc-flip",
                    "rc-flip-front", "rc-flip-back", "rc-marquee", "rc-bento", "rc-bento-cell",
                    "rc-tabs", "rc-tab", "rc-tab-body", "rc-contact", "rc-qr",
                    "rc-ba", "rc-audio", "rc-pdf", "rc-cform")),
            Map.entry("article", Set.of("rc-card")),
            Map.entry("h3", Set.of("rc-card-title")),
            Map.entry("h4", Set.of("rc-step-title")),
            Map.entry("p", Set.of("rc-card-text", "rc-lead", "rc-small", "rc-caption", "rc-tbox-title",
                    "rc-tl-title", "rc-toc-title", "rc-toc-empty", "rc-step-text", "rc-tab-title")),
            Map.entry("a", Set.of("rc-card-link", "rc-btn", "rc-card-btn", "rc-logo", "rc-gal-link",
                    "rc-soc", "rc-icon", "rc-icon-sm", "rc-icon-md", "rc-icon-lg", "rc-icon-xl")),
            Map.entry("svg", Set.of("rc-card-icon", "rc-soc-svg")),
            Map.entry("figure", Set.of("rt-figure", "rc-table", "rc-quote", "rc-gal-item", "rc-gal-empty")),
            Map.entry("figcaption", Set.of("rc-quote-who", "rc-gal-cap")),
            Map.entry("blockquote", Set.of("rc-quote-text")),
            Map.entry("details", Set.of("rc-faq-item", "rc-more")),
            Map.entry("summary", Set.of("rc-faq-q", "rc-more-sum")),
            Map.entry("nav", Set.of("rc-toc")),
            Map.entry("sup", Set.of("rc-fn")),
            Map.entry("video", Set.of("rc-video-player")),
            Map.entry("img", Set.of("rc-logo-img", "rc-gal-img", "rc-quote-photo")));

    // ── Vocabulary — mirrors schema.ts ────────────────────────────────────────
    private static final Set<String> LAYOUTS =
            Set.of("inline", "wrap-left", "wrap-right", "block", "behind", "front");
    private static final Set<String> FREE_LAYOUTS = Set.of("behind", "front");
    private static final Set<String> ALIGNS = Set.of("left", "center", "right");
    private static final Set<String> CARD_IMAGE = Set.of("top", "side");
    private static final Set<String> CARD_VARIANTS = Set.of("border", "shadow", "plain");
    private static final Set<String> CARD_RATIOS = Set.of("1:1", "4:3", "16:9", "original");
    private static final Set<String> CARD_LAYOUTS = Set.of("grid", "carousel");
    private static final Set<String> CARD_HOVERS = Set.of("none", "lift", "zoom", "border");
    private static final Set<String> CARD_LASTS = Set.of("center", "fill");
    private static final java.util.regex.Pattern CARD_GAP = java.util.regex.Pattern.compile("^-?\\d{1,4}(?:\\.\\d{1,6})?$");
    private static final Set<String> TEXT_BOX_STYLES = Set.of("note", "info", "success", "warning", "tip", "outline", "plain");
    private static final Set<String> TEXT_ALIGNS = Set.of("start", "end", "left", "right", "center", "justify");
    private static final Set<String> SECTION_KINDS = Set.of("text", "free");
    private static final Set<String> SECTION_WIDTHS = Set.of("reading", "wide", "full", "custom");
    private static final Set<String> SECTION_PADS = Set.of("s", "m", "l", "xl");
    private static final Set<String> SECTION_DIVIDERS = Set.of("none", "wave", "curve", "slant", "triangle");
    private static final Set<String> SECTION_BGS = Set.of("none", "site", "color", "gradient", "image");
    private static final Set<String> SECTION_HIDES = Set.of("desktop", "tablet", "mobile");
    private static final Set<String> TABLE_STYLES = Set.of(
            "grid", "striped", "borderless", "minimal", "rounded", "dark", "brand", "comparison");
    private static final Set<String> TABLE_MOBILES = Set.of("scroll", "stack");
    private static final Set<String> TABLE_WRAPS = Set.of("none", "around");
    private static final Set<String> TABLE_VALIGNS = Set.of("top", "middle", "bottom");
    private static final Set<String> BUTTON_VARIANTS = Set.of("primary", "secondary", "outline", "text");
    private static final Set<String> BUTTON_SIZES = Set.of("sm", "md", "lg");
    private static final Set<String> BUTTON_ICONS = Set.of("arrow", "download", "external", "phone", "mail");
    private static final Set<String> BUTTON_GROUP_ALIGNS = Set.of("start", "center", "end");
    // About blocks (spec §9) — mirrors schema.ts.
    private static final Set<String> SOCIAL_NETS = Set.of("facebook", "instagram", "whatsapp",
            "youtube", "x", "telegram", "tiktok", "website", "email");
    private static final Set<String> ICON_NAMES = Set.of("info", "success", "warning", "danger",
            "note", "idea", "question", "star", "heart", "sparkles", "flag", "bell", "bookmark",
            "megaphone", "chat", "book", "academic", "music", "camera", "film", "users", "home",
            "globe", "map", "phone", "mail", "clock", "calendar", "gift", "trophy", "check", "x",
            "minus", "plus", "arrow", "arrow-back");
    private static final Set<String> ICON_SIZES = Set.of("sm", "md", "lg", "xl");
    private static final Set<String> SHAPE_KINDS = Set.of("rect", "circle", "line");
    private static final Set<String> STAT_COLS = Set.of("2", "3", "4");
    private static final Set<String> FLIP_COLS = Set.of("2", "3", "4");
    private static final Set<String> STAT_DIGITS = Set.of("latin", "arabic");
    private static final Set<String> GALLERY_COLS = Set.of("2", "3", "4");
    // Animations + hover (spec §12).
    private static final Set<String> ANIM_KINDS = Set.of("none", "fade", "up", "down", "start", "end", "zoom");
    private static final Set<String> IMAGE_HOVERS = Set.of("none", "zoom", "lift");
    private static final Set<String> IMAGE_MASKS = Set.of("none", "circle", "rounded", "arch", "blob");
    private static final Set<String> TABLE_HOVERS = Set.of("none", "row");
    private static final Set<Double> TABLE_WIDTHS = Set.of(25.0, 33.0, 50.0, 66.0, 75.0, 100.0);
    private static final Pattern COL_WIDTH = Pattern.compile("^\\d{1,4}(?:\\.\\d{1,2})?(?:px|%)$");
    private static final Pattern SPAN = Pattern.compile("^\\d{1,2}$");
    private static final Map<String, Double> SECTION_PAD_REM = Map.of(
            "s", 1.5, "m", 3.0, "l", 5.0, "xl", 7.5);
    private static final Pattern ANCHOR = Pattern.compile("^[a-zA-Z][a-zA-Z0-9_-]{0,59}$");

    static final double WIDTH_MIN = 5, WIDTH_MAX = 100;
    static final double X_MIN = -100, X_MAX = 100;
    static final double Y_MIN = -200, Y_MAX = 400;
    static final double OPACITY_MIN = 5, OPACITY_MAX = 100, OPACITY_BEHIND_MAX = 50;
    static final double PIXELS_MIN = 1, PIXELS_MAX = 20000;
    static final double COLUMN_COUNT_MIN = 2, COLUMN_COUNT_MAX = 4;
    static final double COLUMN_WIDTH_MIN = 10, COLUMN_WIDTH_MAX = 90;
    static final double SPACER_MIN = 0.5, SPACER_MAX = 20, SPACER_DEFAULT = 3;

    private static final Pattern YOUTUBE_ID = Pattern.compile("^[A-Za-z0-9_-]{11}$");
    private static final Pattern VIMEO_ID = Pattern.compile("^\\d{6,12}$");
    private static final Pattern CONTROL_OR_SPACE = Pattern.compile("[\\u0000-\\u001f\\u007f\\s]");
    private static final Pattern SAFE_SCHEME = Pattern.compile("^(?i:https?:|mailto:|tel:).*");
    private static final Pattern HTTP_URL = Pattern.compile("^(?i:https?://).+");
    private static final Pattern LENGTH = Pattern.compile("^(\\d{1,3}(?:\\.\\d{1,3})?)(px|rem|em|pt|%)$");
    private static final Pattern HEX_COLOR = Pattern.compile("^#(?:[0-9a-fA-F]{3,4}|[0-9a-fA-F]{6}|[0-9a-fA-F]{8})$");
    private static final Pattern RGB_COLOR = Pattern.compile(
            "^rgba?\\(\\s*\\d{1,3}%?\\s*,\\s*\\d{1,3}%?\\s*,\\s*\\d{1,3}%?\\s*(?:,\\s*(?:0|1|0?\\.\\d+)\\s*)?\\)$");
    private static final Pattern FONT_FAMILY = Pattern.compile("^[\\p{L}\\p{N}\\s\"',._-]{1,80}$");

    private static final String IFRAME_ALLOW =
            "accelerometer; clipboard-write; encrypted-media; gyroscope; picture-in-picture; web-share";

    /** Sanitize a rich-page document. {@code null} stays {@code null}. */
    public String sanitize(String html) {
        if (html == null) return null;
        if (html.isBlank()) return "";

        Document doc = Jsoup.parseBodyFragment(html);
        doc.outputSettings()
                .prettyPrint(false)
                .charset(StandardCharsets.UTF_8)
                .escapeMode(Entities.EscapeMode.base);
        Element body = doc.body();

        removeComments(body);

        // Children before parents, so unwrapping a parent never skips a child.
        List<Element> elements = new ArrayList<>(body.getAllElements());
        elements.remove(body);
        for (int i = elements.size() - 1; i >= 0; i--) {
            Element el = elements.get(i);
            if (el.parent() == null) continue; // already removed with an ancestor
            clean(el);
        }
        return body.html();
    }

    private static void removeComments(Node node) {
        for (Node child : new ArrayList<>(node.childNodes())) {
            if (child instanceof Comment) child.remove();
            else removeComments(child);
        }
    }

    private void clean(Element el) {
        String tag = el.normalName();
        if (DROP_WITH_CONTENT.contains(tag)) {
            el.remove();
            return;
        }
        if (!ALLOWED_TAGS.contains(tag)) {
            el.unwrap();
            return;
        }

        Map<String, String> in = new LinkedHashMap<>();
        for (Attribute a : el.attributes()) in.put(a.getKey().toLowerCase(), a.getValue());
        Set<String> classes = allowedClasses(tag, in.get("class"));
        Map<String, String> out = new LinkedHashMap<>();
        if (!classes.isEmpty()) out.put("class", String.join(" ", classes));

        switch (tag) {
            case "a" -> {
                String href = in.get("href");
                if (isSafeHref(href)) out.put("href", href.trim());
                boolean blank = "_blank".equals(in.get("target"));
                if (blank) out.put("target", "_blank");
                // rel is rebuilt, never trusted: noopener for new tabs plus
                // nofollow only when the editor marked it.
                List<String> rel = new ArrayList<>();
                if (blank) rel.addAll(List.of("noopener", "noreferrer"));
                String inRel = in.getOrDefault("rel", "");
                if (Pattern.compile("\\bnofollow\\b").matcher(inRel).find()) rel.add("nofollow");
                if (!rel.isEmpty()) out.put("rel", String.join(" ", rel));
                String title = in.get("title");
                if (title != null && !title.isBlank()) out.put("title", truncate(title.trim(), 200));
                if (classes.contains("rc-soc")) {
                    // Social link: net is validated, defaulted and — like
                    // normalizeSocialItem — guessed from the href when "website".
                    String net = in.get("data-net");
                    if (net == null || !SOCIAL_NETS.contains(net)) net = "website";
                    String safeHref = out.get("href");
                    if ("website".equals(net) && safeHref != null) net = socialNetFromHref(safeHref);
                    out.put("data-net", net);
                    out.put("aria-label", net);
                } else if (classes.contains("rc-icon")) {
                    // Icon link: canonical class/data-icon/aria-label rebuilt
                    // from the validated values (schema defaults bad → "star"/"md").
                    String icon = in.get("data-icon");
                    if (icon == null || !ICON_NAMES.contains(icon)) icon = "star";
                    String size = "md";
                    for (String c : classes) {
                        if (c.startsWith("rc-icon-") && ICON_SIZES.contains(c.substring(8))) {
                            size = c.substring(8);
                            break;
                        }
                    }
                    out.put("class", "rc-icon rc-icon-" + size);
                    out.put("data-icon", icon);
                    String ic = styleColor(in.get("style"), "--ic");
                    if (!ic.isEmpty()) out.put("style", "--ic: " + ic + ";");
                    out.put("aria-label", icon);
                } else if (classes.contains("rc-card-btn")) {
                    // Card button: variant only — no size/icon/aria-label.
                    out.put("data-variant", oneOf(in.get("data-variant"), BUTTON_VARIANTS, "primary"));
                } else if (classes.contains("rc-btn")) {
                    // Button block: only the schema's data-* set survives.
                    out.put("data-variant", oneOf(in.get("data-variant"), BUTTON_VARIANTS, "primary"));
                    out.put("data-size", oneOf(in.get("data-size"), BUTTON_SIZES, "md"));
                    String icon = in.get("data-icon");
                    if (icon != null && BUTTON_ICONS.contains(icon)) out.put("data-icon", icon);
                } else {
                    String label = in.get("aria-label");
                    if (label != null && (classes.contains("rc-card-link")
                            || classes.contains("rc-logo"))) {
                        out.put("aria-label", truncate(label, 300));
                    }
                }
            }
            case "svg" -> {
                // Icons exist inside a button link, a card, or a social link.
                Element p = el.parent();
                boolean inButton = p != null && p.normalName().equals("a")
                        && p.classNames().contains("rc-btn");
                boolean inCard = classes.contains("rc-card-icon") && p != null
                        && p.normalName().equals("article")
                        && p.classNames().contains("rc-card");
                boolean inSocial = classes.contains("rc-soc-svg") && p != null
                        && p.normalName().equals("a")
                        && p.classNames().contains("rc-soc");
                if (!inButton && !inCard && !inSocial) {
                    el.unwrap();
                    return;
                }
                if (inSocial) {
                    // Brand glyph: keep whichever paint mode the schema emitted.
                    if ("currentColor".equals(in.get("fill"))) out.put("fill", "currentColor");
                    if ("currentColor".equals(in.get("stroke"))) {
                        out.put("fill", "none");
                        out.put("stroke", "currentColor");
                        String sw = in.get("stroke-width");
                        if (sw != null && sw.matches("^\\d(?:\\.\\d)?$")) out.put("stroke-width", sw);
                        if ("round".equals(in.get("stroke-linecap"))) out.put("stroke-linecap", "round");
                        if ("round".equals(in.get("stroke-linejoin"))) out.put("stroke-linejoin", "round");
                    }
                } else if (inCard) {
                    String icon = in.get("data-icon");
                    if (icon != null && BUTTON_ICONS.contains(icon)) {
                        out.put("class", "rc-card-icon");
                        out.put("data-icon", icon);
                    }
                }
                out.put("viewBox", "0 0 24 24");
                out.put("aria-hidden", "true");
                if (!inSocial) {
                    out.put("fill", "none");
                    out.put("stroke", "currentColor");
                    out.put("stroke-width", "2");
                    out.put("stroke-linecap", "round");
                    out.put("stroke-linejoin", "round");
                }
            }
            case "path" -> {
                Element p = el.parent();
                Element gp = p == null ? null : p.parent();
                String d = in.get("d");
                // Icons live inside a button link or a card icon — a path
                // anywhere else would survive an svg unwrap, so drop it.
                boolean inButton = gp != null && gp.normalName().equals("a")
                        && gp.classNames().contains("rc-btn");
                boolean inCardIcon = gp != null && gp.normalName().equals("article")
                        && gp.classNames().contains("rc-card")
                        && p != null && p.classNames().contains("rc-card-icon");
                boolean inSocialIcon = p != null && p.classNames().contains("rc-soc-svg")
                        && gp != null && gp.normalName().equals("a")
                        && gp.classNames().contains("rc-soc");
                if (p == null || !p.normalName().equals("svg")
                        || (!inButton && !inCardIcon && !inSocialIcon)
                        || d == null || d.isBlank() || d.length() > 500) {
                    el.remove();
                    return;
                }
                // Path data is inert geometry — kept verbatim.
                out.put("d", d);
            }
            case "img" -> {
                String src = in.get("src");
                if (!isSafeImageSrc(src)) {
                    el.remove();
                    return;
                }
                out.put("src", src.trim());
                out.put("alt", truncate(in.getOrDefault("alt", ""), 500));
                Double w = clampOrNull(in.get("width"), PIXELS_MIN, PIXELS_MAX, 0);
                Double h = clampOrNull(in.get("height"), PIXELS_MIN, PIXELS_MAX, 0);
                if (w != null && h != null) {
                    out.put("width", fmt(w));
                    out.put("height", fmt(h));
                }
                String loading = in.get("loading");
                out.put("loading", "eager".equals(loading) ? "eager" : "lazy");
                out.put("decoding", "async");
                if ("true".equals(in.get("data-decorative"))) out.put("data-decorative", "true");
            }
            case "span" -> {
                if (classes.contains("rc-icon")) {
                    // Icon glyph host (non-link): canonical class/data-icon,
                    // role=img and aria-label=icon name — schema rebuilds all.
                    String icon = in.get("data-icon");
                    if (icon == null || !ICON_NAMES.contains(icon)) icon = "star";
                    String size = "md";
                    for (String c : classes) {
                        if (c.startsWith("rc-icon-") && ICON_SIZES.contains(c.substring(8))) {
                            size = c.substring(8);
                            break;
                        }
                    }
                    out.put("class", "rc-icon rc-icon-" + size);
                    out.put("data-icon", icon);
                    String ic = styleColor(in.get("style"), "--ic");
                    if (!ic.isEmpty()) out.put("style", "--ic: " + ic + ";");
                    out.put("role", "img");
                    out.put("aria-label", icon);
                } else if (classes.contains("rc-icon-glyph")) {
                    out.put("aria-hidden", "true");
                } else if (classes.contains("rc-img")) {
                    imageAttributes(in, out);
                } else if (classes.contains("rc-snip")) {
                    // Reusable text (spec §16.2): only a valid id; the value lives in the page settings.
                    String id = in.get("data-id");
                    if (id != null && RichPageSettings.SNIPPET_ID.matcher(id).matches()) out.put("data-id", id);
                } else if (classes.contains("rc-tip")) {
                    out.remove("class");
                    RichTextFormats.tooltip(in, out);
                } else if (!classes.contains("rc-img-cap")) {
                    RichTextFormats.inlineAttributes(in, textStyle(in.get("style")), out);
                    if (classes.contains("rc-logo")) {
                        String label = in.get("aria-label");
                        if (label != null) out.put("aria-label", truncate(label, 300));
                    }
                }
            }
            case "u" -> RichTextFormats.underline(in, out);
            case "sup" -> {
                // Footnote reference: the note is plain text in data-fn (spec §16.2).
                if (classes.contains("rc-fn")) {
                    String note = clip(in.get("data-fn"), 500);
                    if (!note.isEmpty()) out.put("data-fn", note);
                }
            }
            case "mark" -> RichTextFormats.highlight(in, out);
            case "abbr" -> {
                String title = in.get("title");
                if (title != null && !title.isBlank()) out.put("title", truncate(title.trim(), 200));
            }
            case "bdi" -> out.put("dir", "rtl".equals(in.get("dir")) ? "rtl" : "ltr");
            case "blockquote" -> {
                String v = RichTextFormats.oneOf(in.get("data-variant"), RichTextFormats.QUOTES);
                if (v != null) out.put("data-variant", v);
            }
            case "hr" -> RichTextFormats.divider(in, out);
            case "ul" -> RichTextFormats.list(in, false, out);
            case "ol" -> RichTextFormats.list(in, true, out);
            case "li" -> {
                String check = RichTextFormats.oneOf(in.get("data-check"), RichTextFormats.CHECKS);
                if (check != null) out.put("data-check", check);
            }
            case "pre" -> {
                if ("plain".equals(in.get("data-variant"))) out.put("data-variant", "plain");
            }
            case "details" -> {
                // Read more: "open by default" is data-open="true" (never the boolean `open`).
                if (classes.contains("rc-more") && "true".equals(in.get("data-open"))) out.put("data-open", "true");
            }
            case "code" -> {
                String cls = in.get("class");
                if (cls != null && RichTextFormats.CODE_LANGUAGE.matcher(cls.trim()).matches()) {
                    out.put("class", cls.trim());
                }
            }
            case "div" -> {
                if (classes.contains("rc-video")) {
                    // File mode wins (schema parseHTML reads data-file on any
                    // rc-video); otherwise provider/id must be valid.
                    String file = in.get("data-file");
                    if (isSafeImageSrc(file)) {
                        out.put("data-file", file.trim());
                        String poster = in.get("data-poster");
                        if (isSafeImageSrc(poster)) out.put("data-poster", poster.trim());
                        if ("true".equals(in.get("data-autoplay"))) out.put("data-autoplay", "true");
                    } else {
                        String provider = in.get("data-provider");
                        String id = in.get("data-id");
                        if (!isValidVideo(provider, id)) {
                            el.remove();
                            return;
                        }
                        out.put("data-provider", provider);
                        out.put("data-id", id);
                        String poster = in.get("data-poster");
                        if (isSafeImageSrc(poster)) out.put("data-poster", poster.trim());
                        if ("true".equals(in.get("data-autoplay"))) out.put("data-autoplay", "true");
                    }
                    // schema.ts videoSizeAttrs: a player narrower than its line keeps its width
                    // (5–100 % of the line) and its side; the style is rebuilt from them. A
                    // full-width player (every video stored before) writes nothing.
                    Double width = clampOrNull(in.get("data-width"), WIDTH_MIN, WIDTH_MAX, 1);
                    if (width != null && width < 100) {
                        out.put("data-width", fmt(width));
                        String align = in.get("data-align");
                        if (align != null && ALIGNS.contains(align) && !"center".equals(align)) {
                            out.put("data-align", align);
                        }
                        out.put("style", "--w: " + fmt(width) + "%;");
                    }
                } else if (classes.contains("rc-cards")) {
                    out.put("data-columns", fmt(clamp(in.get("data-columns"), 1, 4, 3, 0)));
                    out.put("data-image", oneOf(in.get("data-image"), CARD_IMAGE, "top"));
                    out.put("data-variant", oneOf(in.get("data-variant"), CARD_VARIANTS, "border"));
                    out.put("data-ratio", oneOf(in.get("data-ratio"), CARD_RATIOS, "4:3"));
                    String layout = oneOf(in.get("data-layout"), CARD_LAYOUTS, "grid");
                    if (!"grid".equals(layout)) out.put("data-layout", layout);
                    String hover = oneOf(in.get("data-hover"), CARD_HOVERS, "none");
                    if (!"none".equals(hover)) out.put("data-hover", hover);
                    // schema.ts picShare: in a floating box with its own height, the picture's share
                    // of the box (10–90 %); absent / 0 = automatic. Style rebuilt from it.
                    Double pic = positiveClamp(in.get("data-pic"), 10, 90, 0);
                    StringBuilder cardStyle = new StringBuilder();
                    if (pic != null) {
                        out.put("data-pic", fmt(pic));
                        cardStyle.append("--pic: ").append(fmt(pic)).append("%;");
                    }
                    // schema.ts cardGap: the space between the row's cards in rem (0–4, two decimals);
                    // absent = the page's own spacing. Only a plain decimal number counts.
                    String rawGap = in.get("data-gap");
                    Double gap = rawGap != null && CARD_GAP.matcher(rawGap.trim()).matches()
                            ? clampOrNull(rawGap, 0, 4, 2) : null;
                    if (gap != null) {
                        out.put("data-gap", fmt(gap));
                        if (cardStyle.length() > 0) cardStyle.append(' ');
                        cardStyle.append("--cgap: ").append(fmt(gap)).append("rem;");
                    }
                    // schema.ts CARD_LASTS: a last row with fewer cards than columns ("start" is not written).
                    String last = in.get("data-last");
                    if (last != null && CARD_LASTS.contains(last)) out.put("data-last", last);
                    if (cardStyle.length() > 0) out.put("style", cardStyle.toString());
                } else if (classes.contains("rc-tbox")) {
                    out.put("class", "rc-tbox");
                    out.put("data-tbox", oneOf(in.get("data-tbox"), TEXT_BOX_STYLES, "note"));
                    String title = in.get("data-title");
                    if (title != null && !title.isBlank()) out.put("data-title", truncate(title, 120));
                } else if (classes.contains("rc-free-item")) {
                    freeItemAttributes(in, out);
                } else if (classes.contains("rc-cols")) {
                    columnsAttributes(in, out);
                } else if (classes.contains("rc-spacer")) {
                    String h = fmt(clamp(in.get("data-h"), SPACER_MIN, SPACER_MAX, SPACER_DEFAULT, 2));
                    out.put("data-h", h);
                    out.put("aria-hidden", "true");
                    out.put("style", "--h: " + h + "rem;");
                } else if (classes.contains("rc-btns")) {
                    out.put("data-align", oneOf(in.get("data-align"), BUTTON_GROUP_ALIGNS, "start"));
                } else if (classes.contains("rc-callout")) {
                    RichTextFormats.callout(in, out);
                } else if (classes.contains("rc-stats")) {
                    String cols = in.get("data-cols");
                    if (cols != null && STAT_COLS.contains(cols)) out.put("data-cols", cols);
                    String digits = in.get("data-digits");
                    if (digits != null && STAT_DIGITS.contains(digits)) out.put("data-digits", digits);
                } else if (classes.contains("rc-steps")) {
                    if ("false".equals(in.get("data-numbers"))) out.put("data-numbers", "false");
                } else if (classes.contains("rc-step")) {
                    String icon = in.get("data-icon");
                    if (icon != null && ICON_NAMES.contains(icon)) out.put("data-icon", icon);
                } else if (classes.contains("rc-bar")) {
                    // data-value rebuilt as a 0–100 integer; style rebuilt from it.
                    String v = fmt(clamp(in.get("data-value"), 0, 100, 50, 0));
                    out.put("data-value", v);
                    out.put("style", "--v: " + v + "%;");
                } else if (classes.contains("rc-flips")) {
                    String cols = in.get("data-cols");
                    if (cols != null && FLIP_COLS.contains(cols) && !"3".equals(cols)) out.put("data-cols", cols);
                } else if (classes.contains("rc-marquee")) {
                    String speed = in.get("data-speed");
                    if ("slow".equals(speed) || "fast".equals(speed)) out.put("data-speed", speed);
                    if ("false".equals(in.get("data-pause"))) out.put("data-pause", "false");
                } else if (classes.contains("rc-bento")) {
                    if ("4".equals(in.get("data-cols"))) out.put("data-cols", "4");
                } else if (classes.contains("rc-bento-cell")) {
                    double c = clamp(in.get("data-c"), 1, 3, 1, 0);
                    double r = clamp(in.get("data-r"), 1, 2, 1, 0);
                    if (c > 1) out.put("data-c", fmt(c));
                    if (r > 1) out.put("data-r", fmt(r));
                    String look = in.get("data-look");
                    if ("plain".equals(look) || "brand".equals(look)) out.put("data-look", look);
                } else if (classes.contains("rc-contact")) {
                    contactAttributes(in, out);
                } else if (classes.contains("rc-qr")) {
                    qrAttributes(in, out);
                } else if (classes.contains("rc-ba")) {
                    String before = in.get("data-before");
                    String after = in.get("data-after");
                    if (isSafeImageSrc(before)) out.put("data-before", before.trim());
                    if (isSafeImageSrc(after)) out.put("data-after", after.trim());
                    String altB = clip(in.get("data-alt-b"), 300);
                    String altA = clip(in.get("data-alt-a"), 300);
                    if (!altB.isEmpty()) out.put("data-alt-b", altB);
                    if (!altA.isEmpty()) out.put("data-alt-a", altA);
                    double pos = clamp(in.get("data-pos"), 10, 90, 50, 0);
                    if (pos != 50) out.put("data-pos", fmt(pos));
                } else if (classes.contains("rc-cform")) {
                    String title = clip(in.get("data-title"), 120);
                    if (!title.isEmpty()) out.put("data-title", title);
                } else if (classes.contains("rc-audio")) {
                    String src = in.get("data-src");
                    if (isSafeImageSrc(src)) out.put("data-src", src.trim());
                    String title = clip(in.get("data-title"), 120);
                    if (!title.isEmpty()) out.put("data-title", title);
                } else if (classes.contains("rc-pdf")) {
                    String src = in.get("data-src");
                    if (isSafeImageSrc(src)) out.put("data-src", src.trim());
                    String title = clip(in.get("data-title"), 120);
                    if (!title.isEmpty()) out.put("data-title", title);
                    double vh = clamp(in.get("data-vh"), 30, 100, 70, 0);
                    if (vh != 70) out.put("data-vh", fmt(vh));
                } else if (classes.contains("rc-tabs")) {
                    if ("pills".equals(in.get("data-look"))) out.put("data-look", "pills");
                } else if (classes.contains("rc-logos")) {
                    if ("false".equals(in.get("data-gray"))) out.put("data-gray", "false");
                    if ("grid".equals(in.get("data-mobile"))) out.put("data-mobile", "grid");
                } else if (classes.contains("rc-gallery")) {
                    String cols = in.get("data-cols");
                    if (cols != null && GALLERY_COLS.contains(cols)) out.put("data-cols", cols);
                    if ("scroll".equals(in.get("data-mobile"))) out.put("data-mobile", "scroll");
                    // Schema always emits data-lightbox (default false).
                    out.put("data-lightbox", "true".equals(in.get("data-lightbox")) ? "true" : "false");
                } else if (classes.contains("rc-faq")) {
                    if ("true".equals(in.get("data-first"))) out.put("data-first", "true");
                } else if (classes.contains("rc-map")) {
                    // Provider is derived from the iframe src — mirrors parseMapUrl.
                    for (Element child : el.children()) {
                        if (child.normalName().equals("iframe")) {
                            String provider = mapEmbedProvider(child.attr("src"));
                            if (provider != null) out.put("data-provider", provider);
                            break;
                        }
                    }
                } else if (classes.contains("rc-shape")) {
                    // Canonical: one kind class, aria-hidden, --sc/--sb/--so.
                    String kind = "rect";
                    for (String k : SHAPE_KINDS) {
                        if (classes.contains("rc-shape-" + k)) { kind = k; break; }
                    }
                    out.put("class", "rc-shape rc-shape-" + kind);
                    out.put("aria-hidden", "true");
                    Map<String, String> decls = declarations(in.get("style"));
                    StringBuilder style = new StringBuilder();
                    String sc = decls.get("--sc");
                    String sb = decls.get("--sb");
                    String so = decls.get("--so");
                    if (sc != null && RichTextFormats.isCssColor(sc)) style.append("--sc: ").append(sc).append("; ");
                    if (sb != null && RichTextFormats.isCssColor(sb)) style.append("--sb: ").append(sb).append("; ");
                    if (so != null) {
                        try {
                            double opacity = Double.parseDouble(so.trim());
                            // schema: opacity 5–100 → --so 0.05–1, emitted < 1.
                            if (opacity >= 0.05 && opacity < 1) {
                                style.append("--so: ").append(so.trim()).append(";");
                            }
                        } catch (NumberFormatException ignored) { }
                    }
                    if (style.length() > 0) {
                        String s = style.toString().trim();
                        out.put("style", s.endsWith(";") ? s : s + ";");
                    }
                }
            }
            case "section" -> {
                if (classes.contains("rc-sec")) {
                    sectionAttributes(in, out);
                }
            }
            case "article" -> {
                if ("true".equals(in.get("data-decorative")) && classes.contains("rc-card")) {
                    out.put("data-decorative", "true");
                }
            }
            case "iframe" -> {
                Element parent = el.parent();
                String provider = parent == null ? null : parent.attr("data-provider");
                String id = parent == null ? null : parent.attr("data-id");
                boolean inPlayer = parent != null && parent.normalName().equals("div")
                        && parent.classNames().contains("rc-video") && isValidVideo(provider, id);
                if (inPlayer) {
                    // videoEmbedSrcAuto: autoplay adds provider-specific params.
                    boolean autoplay = "true".equals(parent.attr("data-autoplay"));
                    String base = "vimeo".equals(provider)
                            ? "https://player.vimeo.com/video/" + id
                            : "https://www.youtube-nocookie.com/embed/" + id;
                    if (autoplay) {
                        base += "vimeo".equals(provider)
                                ? "?autoplay=1&muted=1&loop=1"
                                : "?autoplay=1&mute=1&loop=1&playlist=" + id;
                    }
                    out.put("src", base);
                    String title = in.get("title");
                    out.put("title", title == null || title.isBlank()
                            ? ("vimeo".equals(provider) ? "Vimeo" : "YouTube")
                            : truncate(title, 300));
                    out.put("loading", "lazy");
                    out.put("allow", IFRAME_ALLOW);
                    out.put("allowfullscreen", "true");
                    out.put("referrerpolicy", "strict-origin-when-cross-origin");
                    break;
                }
                // Map embed inside div.rc-map — src must parse as a real embed.
                boolean inMap = parent != null && parent.normalName().equals("div")
                        && parent.classNames().contains("rc-map");
                String mapSrc = in.get("src");
                if (!inMap || mapEmbedProvider(mapSrc) == null || !isSafeMapSrc(mapSrc)) {
                    el.remove();
                    return;
                }
                out.put("src", mapSrc.trim());
                String mTitle = in.get("title");
                out.put("title", mTitle == null || mTitle.isBlank() ? "Map" : truncate(mTitle, 300));
                out.put("loading", "lazy");
                out.put("allowfullscreen", "true");
                out.put("referrerpolicy", "strict-origin-when-cross-origin");
            }
            case "video" -> {
                // File-mode player: only inside div.rc-video, safe src/poster.
                // Attrs rebuilt to the schema's canonical set/order.
                Element parent = el.parent();
                boolean inPlayer = parent != null && parent.normalName().equals("div")
                        && parent.classNames().contains("rc-video");
                String src = in.get("src");
                if (!inPlayer || !isSafeImageSrc(src)) {
                    el.remove();
                    return;
                }
                out.put("class", "rc-video-player");
                out.put("controls", "true");
                out.put("preload", "metadata");
                out.put("playsinline", "true");
                out.put("src", src.trim());
                String poster = in.get("poster");
                if (isSafeImageSrc(poster)) out.put("poster", poster.trim());
                boolean autoplay = "true".equals(parent.attr("data-autoplay"))
                        || in.get("autoplay") != null;
                if (autoplay) {
                    out.put("autoplay", "true");
                    out.put("muted", "true");
                    out.put("loop", "true");
                }
            }
            case "nav" -> {
                if (classes.contains("rc-toc")) {
                    double from = clamp(in.get("data-from"), 1, 6, 2, 0);
                    double to = clamp(in.get("data-to"), 1, 6, 3, 0);
                    if (from > to) { double tmp = from; from = to; to = tmp; }
                    out.put("data-from", fmt(from));
                    out.put("data-to", fmt(to));
                    String title = in.get("data-title");
                    if (title != null && !title.isBlank()) out.put("data-title", truncate(title, 120));
                    if ("true".equals(in.get("data-sticky"))) out.put("data-sticky", "true");
                }
            }
            case "p", "h1", "h2", "h3", "h4", "h5", "h6" -> {
                RichTextFormats.blockAttributes(in, textAlign(in.get("style")), out);
                if (tag.startsWith("h")) RichTextFormats.headingLook(in, tag, out);
            }
            case "figure" -> {
                if (classes.contains("rt-figure")) {
                    String align = in.get("data-align");
                    if (align != null && Set.of("center", "full", "left", "right", "behind").contains(align)) {
                        out.put("data-align", align);
                    }
                    Double width = clampOrNull(in.get("data-width"), WIDTH_MIN, WIDTH_MAX, 0);
                    if (width != null) out.put("data-width", fmt(width));
                } else if (classes.contains("rc-table")) {
                    tableAttributes(in, out);
                }
            }
            case "table" -> {
                String style = in.get("data-style");
                if (style != null && TABLE_STYLES.contains(style)) out.put("data-style", style);
            }
            case "td", "th" -> cellAttributes(in, out);
            case "col" -> {
                String width = extractWidth(in.get("style"));
                if (width != null && COL_WIDTH.matcher(width).matches()) {
                    out.put("style", "width: " + width + ";");
                }
                String span = in.get("span");
                if (span != null && SPAN.matcher(span).matches()) out.put("span", span);
            }
            default -> { /* no attributes */ }
        }

        // Private admin note (spec §16.8): plain text on block elements only.
        // Kept in the stored draft / versions / published copy; the public
        // payload and the website strip it (RichPageNotes).
        if (NOTE_TAGS.contains(tag)) {
            String note = RichPageNotes.clean(in.get("data-note"));
            if (note != null) out.put("data-note", note);
        }

        el.clearAttributes();
        out.forEach(el::attr);
    }

    private static final Set<String> NOTE_TAGS = Set.of(
            "p", "h1", "h2", "h3", "h4", "h5", "h6", "ul", "ol", "blockquote",
            "section", "div", "figure", "table");

    // ── Free items: placed boxes per device, style rebuilt ────────────────────

    private static final Pattern BOX_NUM = Pattern.compile("^-?\\d{1,3}(?:\\.\\d{1,2})?$");

    /**
     * schema.ts parseFreeBox: "x y w r z" or "x y w r z h" — % of the section, deg, z-index, and an
     * optional minimum height in % of the section (3–400). An automatic height (0, negative or absent)
     * is never written out, so boxes saved before heights existed keep their exact form.
     */
    static String freeBox(String raw, String fallback) {
        String[] t = raw == null ? new String[0] : raw.trim().split("\\s+");
        if (t.length != 5 && t.length != 6) return fallback;
        double[] n = new double[6];
        for (int i = 0; i < t.length; i++) {
            if (!BOX_NUM.matcher(t[i]).matches()) return fallback;
            n[i] = Double.parseDouble(t[i]);
        }
        String five = fmt(Math.min(150, Math.max(-50, n[0]))) + " " + fmt(Math.min(400, Math.max(-50, n[1]))) + " "
                + fmt(Math.min(100, Math.max(5, n[2]))) + " " + fmt(Math.min(180, Math.max(-180, n[3]))) + " "
                + fmt(Math.min(50, Math.max(0, Math.round(n[4]))));
        return n[5] <= 0 ? five : five + " " + fmt(Math.min(400, Math.max(3, n[5])));
    }

    private static String freeBoxStyle(String prefix, String box) {
        String[] v = box.split(" ");
        String base = "--" + prefix + "x: " + v[0] + "%; --" + prefix + "y: " + v[1] + "%; --" + prefix
                + "w: " + v[2] + "%; --" + prefix + "r: " + v[3] + "deg; --" + prefix + "z: " + v[4] + ";";
        return v.length > 5 ? base + " --" + prefix + "h: " + v[5] + "%;" : base;
    }

    /** Same rules as schema.ts normalizeFreeItemAttrs + freeItemAttrs. */
    private static void freeItemAttributes(Map<String, String> in, Map<String, String> out) {
        String d = freeBox(in.get("data-d"), "0 0 50 0 1");
        out.put("data-d", d);
        StringBuilder style = new StringBuilder(freeBoxStyle("d", d));
        // --ad/--add sit between the desktop box vars and the t/m box vars,
        // matching schema.ts freeItemAttrs.
        animAttributes(in, out, style);
        String t = freeBox(in.get("data-t"), null);
        if (t != null) {
            out.put("data-t", t);
            style.append(' ').append(freeBoxStyle("t", t));
        }
        String m = freeBox(in.get("data-m"), null);
        if (m != null) {
            out.put("data-m", m);
            style.append(' ').append(freeBoxStyle("m", m));
        }
        if ("true".equals(in.get("data-lock"))) out.put("data-lock", "true");
        String hide = in.get("data-hide");
        if (hide != null) {
            String kept = Arrays.stream(hide.trim().split("\\s+"))
                    .filter(Set.of("desktop", "tablet", "mobile")::contains)
                    .collect(Collectors.joining(" "));
            if (!kept.isEmpty()) out.put("data-hide", kept);
        }
        String name = in.get("data-name");
        if (name != null && !name.isBlank()) out.put("data-name", truncate(name, 60));
        out.put("style", style.toString());
    }

    /**
     * schema.ts normalizeAnimAttrs + animDataAttrs + animStyleVars: the
     * data-anim* attributes plus the --ad/--add declarations appended to the
     * element's rebuilt style. Emits nothing for "none".
     */
    private static void animAttributes(Map<String, String> in, Map<String, String> out, StringBuilder style) {
        String anim = in.get("data-anim");
        if (anim == null || !ANIM_KINDS.contains(anim) || "none".equals(anim)) return;
        out.put("data-anim", anim);
        double dur = clamp(in.get("data-anim-dur"), 0.2, 2, 0.6, 1);
        double delay = clamp(in.get("data-anim-delay"), 0, 3, 0, 1);
        out.put("data-anim-dur", fmt(dur));
        if (delay > 0) out.put("data-anim-delay", fmt(delay));
        style.append(" --ad: ").append(fmt(dur)).append("s;");
        if (delay > 0) style.append(" --add: ").append(fmt(delay)).append("s;");
    }

    // ── Contact block + QR code (spec §16.5): data-only placeholders ───────────

    private static final List<String> DAYS = List.of("sat", "sun", "mon", "tue", "wed", "thu", "fri");
    private static final Pattern PHONE_NUMBER = Pattern.compile("^\\+?\\d[\\d\\s().-]{4,30}$");
    private static final Pattern EMAIL_ADDRESS =
            Pattern.compile("^[^\\s@<>\"']{1,64}@[^\\s@<>\"']{1,200}\\.[a-z]{2,24}$", Pattern.CASE_INSENSITIVE);
    private static final Pattern TIMEZONE = Pattern.compile("^[A-Za-z]+(?:/[A-Za-z_+-]+){1,2}$");
    private static final Pattern HOURS_VALUE = Pattern.compile(
            "^(?:closed|\\d{2}:\\d{2}-\\d{2}:\\d{2}(?:,\\d{2}:\\d{2}-\\d{2}:\\d{2}){0,3})$");
    private static final String SITE_TIMEZONE = "Asia/Baghdad";

    /** schema `clip` (extras-render.ts): control chars → space, whitespace collapsed, trimmed, then cut. */
    static String clip(String value, int max) {
        if (value == null) return "";
        String v = value.replaceAll("[\\x00-\\x1f\\x7f]", " ").replaceAll("(?U)\\s+", " ").trim();
        return v.length() > max ? v.substring(0, max) : v;
    }

    /** extras-render.ts normalizeHours. */
    static String normalizeHours(String value) {
        String v = clip(value, 80).replaceAll("(?U)\\s+", "").toLowerCase();
        if (v.isEmpty() || !HOURS_VALUE.matcher(v).matches()) return "";
        if (v.equals("closed")) return v;
        for (String range : v.split(",")) {
            String[] ft = range.split("-");
            int[] from = clock(ft[0]);
            int[] to = clock(ft[1]);
            if (from[0] > 23 || to[0] > 23 || from[1] > 59 || to[1] > 59
                    || to[0] * 60 + to[1] <= from[0] * 60 + from[1]) return "";
        }
        return v;
    }

    private static int[] clock(String t) {
        String[] hm = t.split(":");
        return new int[] {Integer.parseInt(hm[0]), Integer.parseInt(hm[1])};
    }

    /** schema.ts / extras-render.ts normalizeContact + contactDataAttrs (same order). */
    private static void contactAttributes(Map<String, String> in, Map<String, String> out) {
        String address = clip(in.get("data-address"), 240);
        String phone = clip(in.get("data-phone"), 32);
        String email = clip(in.get("data-email"), 254);
        String wa = clip(in.get("data-wa"), 20).replaceAll("\\D", "");
        String waText = clip(in.get("data-wa-text"), 200);
        String tz = clip(in.get("data-tz"), 40);
        if (!address.isEmpty()) out.put("data-address", address);
        if (PHONE_NUMBER.matcher(phone).matches()) out.put("data-phone", phone);
        if (EMAIL_ADDRESS.matcher(email).matches()) out.put("data-email", email);
        if (wa.length() >= 7 && wa.length() <= 15) out.put("data-wa", wa);
        if (!waText.isEmpty()) out.put("data-wa-text", waText);
        if (TIMEZONE.matcher(tz).matches() && !SITE_TIMEZONE.equals(tz)) out.put("data-tz", tz);
        for (String d : DAYS) {
            String h = normalizeHours(in.get("data-h-" + d));
            if (!h.isEmpty()) out.put("data-h-" + d, h);
        }
    }

    /** extras-render.ts normalizeQr + qrDataAttrs. */
    private static void qrAttributes(Map<String, String> in, Map<String, String> out) {
        String kind = oneOf(in.get("data-kind"), Set.of("page", "whatsapp", "url"), "page");
        String value = "";
        if ("whatsapp".equals(kind)) {
            String d = clip(in.get("data-value"), 20).replaceAll("\\D", "");
            value = d.length() >= 7 && d.length() <= 15 ? d : "";
        } else if ("url".equals(kind)) {
            String v = clip(in.get("data-value"), 500);
            value = Pattern.compile("^https://[^\\s\"'<>]+$", Pattern.CASE_INSENSITIVE).matcher(v).matches() ? v : "";
        }
        out.put("data-kind", kind);
        if (!value.isEmpty()) out.put("data-value", value);
        String size = oneOf(in.get("data-size"), Set.of("s", "m", "l"), "m");
        if (!"m".equals(size)) out.put("data-size", size);
        String label = clip(in.get("data-label"), 80);
        if (!label.isEmpty()) out.put("data-label", label);
    }

    // ── Columns: widths validated, style rebuilt ───────────────────────────────

    /** Same rules as schema.ts normalizeColumnsAttrs + columnsWrapperAttrs. */
    private static void columnsAttributes(Map<String, String> in, Map<String, String> out) {
        String raw = in.getOrDefault("data-widths", "").trim();
        String[] tokens = raw.isEmpty() ? new String[0] : raw.split("\\s+");
        List<Double> widths = columnWidths(raw, tokens.length == 0 ? 2 : tokens.length);
        out.put("data-widths", widths.stream().map(RichPageSanitizer::fmt).collect(Collectors.joining(" ")));
        // schema.ts COLUMN_STACKS: nothing stored = pictures first on a phone; "reading" = as written; "reverse" = last first.
        String stack = in.get("data-stack");
        if ("reverse".equals(stack) || "reading".equals(stack)) out.put("data-stack", stack);
        double sticky = clamp(in.get("data-sticky"), 0, widths.size(), 0, 0);
        if (sticky > 0) out.put("data-sticky", fmt(sticky));
        out.put("style", "--cols: "
                + widths.stream().map(w -> fmt(w) + "fr").collect(Collectors.joining(" ")) + ";");
    }

    /** schema.ts equalColumnWidths. */
    static List<Double> equalColumns(int count) {
        int n = (int) clamp(String.valueOf(count), COLUMN_COUNT_MIN, COLUMN_COUNT_MAX, COLUMN_COUNT_MIN, 0);
        double each = Math.round(1000.0 / n) / 10.0;
        List<Double> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            out.add(i == n - 1 ? Math.round((100 - each * (n - 1)) * 10) / 10.0 : each);
        }
        return out;
    }

    /**
     * schema.ts normalizeColumnWidths: one width per column, each clamped and
     * rescaled so they add up to exactly 100 (rounding drift → last column).
     * Same operations in the same order, so the result is byte-identical.
     */
    static List<Double> columnWidths(String raw, int count) {
        List<Double> fallback = equalColumns(count);
        int n = fallback.size();
        List<Double> list = new ArrayList<>();
        for (String t : raw == null ? new String[0] : raw.trim().split("[\\s,]+")) {
            try {
                double v = Double.parseDouble(t);
                if (Double.isFinite(v)) list.add(v);
            } catch (NumberFormatException ignored) {
                // skipped, like NaN in parseFloat
            }
        }
        if (list.size() != n) return fallback;
        double total = 0;
        List<Double> clamped = new ArrayList<>();
        for (double v : list) {
            double c = Math.min(COLUMN_WIDTH_MAX, Math.max(COLUMN_WIDTH_MIN, v));
            clamped.add(c);
            total += c;
        }
        List<Double> out = new ArrayList<>();
        for (double c : clamped) out.add(Math.round((c / total) * 1000) / 10.0);
        double rest = 0;
        for (int i = 0; i < n - 1; i++) rest += out.get(i);
        out.set(n - 1, Math.round((100 - rest) * 10) / 10.0);
        return out;
    }

    // ── Tables: enums checked, width clamped ─────────────────────────────────

    /** Same rules as schema.ts normalizeTableAttrs + tableWrapperAttrs. */
    private static void tableAttributes(Map<String, String> in, Map<String, String> out) {
        out.put("data-style", oneOf(in.get("data-style"), TABLE_STYLES, "grid"));
        out.put("data-align", oneOf(in.get("data-align"), ALIGNS, "left"));
        out.put("data-wrap", oneOf(in.get("data-wrap"), TABLE_WRAPS, "none"));
        out.put("data-mobile", oneOf(in.get("data-mobile"), TABLE_MOBILES, "scroll"));
        Double width = clampOrNull(in.get("data-width"), 25, 100, 0);
        out.put("data-width", fmt(width != null && TABLE_WIDTHS.contains(width) ? width : 100));
        if ("true".equals(in.get("data-sticky"))) out.put("data-sticky", "true");
        String hover = oneOf(in.get("data-hover"), TABLE_HOVERS, "none");
        if (!"none".equals(hover)) out.put("data-hover", hover);
    }

    /** td/th: spans + scope + data markers; style rebuilt as --cbg only. */
    private static void cellAttributes(Map<String, String> in, Map<String, String> out) {
        for (String key : List.of("colspan", "rowspan")) {
            String v = in.get(key);
            if (v != null && SPAN.matcher(v).matches()) out.put(key, v);
        }
        String scope = in.get("scope");
        if ("col".equals(scope) || "row".equals(scope)) out.put("scope", scope);
        String label = in.get("data-label");
        if (label != null && !label.isEmpty() && label.length() <= 120) {
            out.put("data-label", label);
        }
        String valign = in.get("data-valign");
        if (valign != null && TABLE_VALIGNS.contains(valign)) out.put("data-valign", valign);
        if ("true".equals(in.get("data-num"))) out.put("data-num", "true");
        String bg = colorOrEmpty(in.get("data-bg"));
        if (!bg.isEmpty()) {
            out.put("data-bg", bg);
            out.put("style", "--cbg: " + bg + ";");
        }
    }

    /** Pull the width declaration out of a style string (col elements only). */
    private static String extractWidth(String style) {
        if (style == null) return null;
        java.util.regex.Matcher m = Pattern.compile(
                "width\\s*:\\s*([0-9.]{1,8}(?:px|%))", Pattern.CASE_INSENSITIVE)
                .matcher(style);
        return m.find() ? m.group(1) : null;
    }

    // ── Image wrapper: data-* validated, style rebuilt ────────────────────────

    /**
     * Same rules as schema.ts normalizeSectionAttrs + sectionWrapperAttrs +
     * sectionStyle: enums checked, numbers clamped, colours/src validated,
     * and the style string rebuilt from the clean values — the incoming
     * style is never trusted.
     */
    private static void sectionAttributes(Map<String, String> in, Map<String, String> out) {
        String kind = oneOf(in.get("data-kind"), SECTION_KINDS, "text");
        String width = oneOf(in.get("data-width"), SECTION_WIDTHS, "reading");
        double marginStart = clamp(in.get("data-ms"), 0, 45, 8, 1);
        double marginEnd = clamp(in.get("data-me"), 0, 45, 8, 1);
        String padTop = oneOf(in.get("data-pad-top"), SECTION_PADS, "m");
        String padBot = oneOf(in.get("data-pad-bot"), SECTION_PADS, "m");
        String bg = oneOf(in.get("data-bg"), SECTION_BGS, "none");
        String bgColor = colorOrEmpty(in.get("data-bg-color"));
        String bgColor2 = colorOrEmpty(in.get("data-bg-color2"));
        String bgImage = isSafeImageSrc(in.get("data-bg-image")) ? in.get("data-bg-image").trim() : null;
        String bgVideo = isSafeBgVideo(in.get("data-bg-video")) ? in.get("data-bg-video").trim() : null;
        boolean bgParallax = "true".equals(in.get("data-bg-parallax"));
        String bgOverlay = colorOrEmpty(in.get("data-bg-overlay"));
        double bgOpacity = clamp(in.get("data-bg-opacity"), 0, 90, 60, 0);
        double minH = clamp(in.get("data-min-h"), 0, 100, 0, 0);
        Double freeAr = positiveClamp(in.get("data-free-ar"), 0.3, 8, 2);
        Double freeArT = positiveClamp(in.get("data-free-art"), 0.3, 8, 2);
        Double freeArM = positiveClamp(in.get("data-free-arm"), 0.3, 8, 2);
        String anchor = in.get("id");
        anchor = anchor != null && ANCHOR.matcher(anchor).matches() ? anchor : null;
        List<String> hides = new ArrayList<>();
        if (in.get("data-hide") != null) {
            for (String h : in.get("data-hide").trim().split("[\\s,]+")) {
                if (SECTION_HIDES.contains(h) && !hides.contains(h)) hides.add(h);
            }
        }

        out.put("data-kind", kind);
        out.put("data-width", width);
        out.put("data-pad-top", padTop);
        out.put("data-pad-bot", padBot);
        out.put("data-bg", bg);
        if ("custom".equals(width)) {
            out.put("data-ms", fmt(marginStart));
            out.put("data-me", fmt(marginEnd));
        }
        if ("color".equals(bg) || "gradient".equals(bg)) {
            if (!bgColor.isEmpty()) out.put("data-bg-color", bgColor);
            if ("gradient".equals(bg) && !bgColor2.isEmpty()) out.put("data-bg-color2", bgColor2);
        }
        if ("image".equals(bg)) {
            if (bgImage != null) out.put("data-bg-image", bgImage);
            if (!bgOverlay.isEmpty()) {
                out.put("data-bg-overlay", bgOverlay);
                out.put("data-bg-opacity", fmt(bgOpacity));
            }
            if (bgVideo != null) out.put("data-bg-video", bgVideo);
            if (bgParallax) out.put("data-bg-parallax", "true");
        }
        if (minH > 0) out.put("data-min-h", fmt(minH));
        if (freeAr != null) out.put("data-free-ar", fmt(freeAr));
        if (freeArT != null) out.put("data-free-art", fmt(freeArT));
        if (freeArM != null) out.put("data-free-arm", fmt(freeArM));
        if (anchor != null) out.put("id", anchor);
        if (!hides.isEmpty()) out.put("data-hide", String.join(" ", hides));

        // Canonical style — same string as schema.ts sectionStyle().
        StringBuilder style = new StringBuilder()
                .append("--pt: ").append(fmt(SECTION_PAD_REM.get(padTop))).append("rem; ")
                .append("--pb: ").append(fmt(SECTION_PAD_REM.get(padBot))).append("rem;");
        if ("custom".equals(width)) {
            style.append(" --ms: ").append(fmt(marginStart)).append(";")
                    .append(" --me: ").append(fmt(marginEnd)).append(";");
        }
        if ("color".equals(bg) || "gradient".equals(bg) || ("image".equals(bg) && !bgOverlay.isEmpty())) {
            style.append(" --bgc: ").append(!bgColor.isEmpty() ? bgColor : bgOverlay).append(";");
        }
        if ("gradient".equals(bg) && !bgColor2.isEmpty()) style.append(" --bg2: ").append(bgColor2).append(";");
        if ("image".equals(bg) && bgImage != null) {
            style.append(" --bgimg: url(\"").append(bgImage).append("\");");
            if (!bgOverlay.isEmpty()) {
                style.append(" --bgo: ")
                        .append(fmt(BigDecimal.valueOf(bgOpacity).divide(BigDecimal.valueOf(100))))
                        .append("; --bgoc: ").append(bgOverlay).append(";");
            }
        }
        if (minH > 0) style.append(" --minh: ").append(fmt(minH)).append("vh;");
        if (freeAr != null) style.append(" --far: ").append(fmt(freeAr)).append(";");
        if (freeArT != null) style.append(" --fart: ").append(fmt(freeArT)).append(";");
        if (freeArM != null) style.append(" --farm: ").append(fmt(freeArM)).append(";");
        animAttributes(in, out, style);

        // Shape divider (spec §16.4) — mirrors schema.ts: data-* in a fixed order, vars after the animation's.
        String divider = oneOf(in.get("data-divider"), SECTION_DIVIDERS, "none");
        if (!"none".equals(divider)) {
            String dividerColor = colorOrEmpty(in.get("data-divider-color"));
            double dividerH = clamp(in.get("data-divider-h"), 24, 200, 72, 0);
            out.put("data-divider", divider);
            if ("top".equals(in.get("data-divider-pos"))) out.put("data-divider-pos", "top");
            if (dividerH != 72) out.put("data-divider-h", fmt(dividerH));
            if ("true".equals(in.get("data-divider-flip"))) out.put("data-divider-flip", "true");
            if (!dividerColor.isEmpty()) out.put("data-divider-color", dividerColor);
            style.append(" --dvh: ").append(fmt(dividerH)).append("px;");
            if (!dividerColor.isEmpty()) style.append(" --dvc: ").append(dividerColor).append(";");
        }
        out.put("style", style.toString());
    }

    /** Section background videos: an image-style URL that points at a video file (mirrors schema.ts isSafeBgVideo). */
    private static final Pattern BG_VIDEO_FILE =
            Pattern.compile("\\.(?:mp4|webm|ogv|m4v)(?:\\?[\\w=&%.,-]*)?$", Pattern.CASE_INSENSITIVE);

    private static boolean isSafeBgVideo(String value) {
        return isSafeImageSrc(value) && BG_VIDEO_FILE.matcher(value.trim()).find();
    }

    private static String colorOrEmpty(String value) {
        if (value == null) return "";
        String v = value.trim();
        return HEX_COLOR.matcher(v).matches() || RGB_COLOR.matcher(v).matches() ? v : "";
    }

    private static void imageAttributes(Map<String, String> in, Map<String, String> out) {
        String layout = oneOf(in.get("data-layout"), LAYOUTS, "block");
        boolean free = FREE_LAYOUTS.contains(layout);
        double width = clamp(in.get("data-width"), WIDTH_MIN, WIDTH_MAX, 100, 1);
        double x = clamp(in.get("data-x"), X_MIN, X_MAX, 0, 1);
        double y = clamp(in.get("data-y"), Y_MIN, Y_MAX, 0, 1);
        double opacity = clamp(in.get("data-opacity"), OPACITY_MIN, OPACITY_MAX, 100, 0);

        out.put("data-layout", layout);
        if ("block".equals(layout)) out.put("data-align", oneOf(in.get("data-align"), ALIGNS, "center"));
        out.put("data-width", fmt(width));
        if (free) {
            out.put("data-x", fmt(x));
            out.put("data-y", fmt(y));
        }
        if (opacity < 100) out.put("data-opacity", fmt(opacity));
        if ("true".equals(in.get("data-rounded"))) out.put("data-rounded", "true");
        if ("keep".equals(in.get("data-mobile"))) out.put("data-mobile", "keep");
        if ("true".equals(in.get("data-decorative"))) out.put("data-decorative", "true");
        double fx = clamp(in.get("data-fx"), 0, 100, 50, 1);
        double fy = clamp(in.get("data-fy"), 0, 100, 50, 1);
        double rotate = clamp(in.get("data-rotate"), -15, 15, 0, 2);
        if (fx != 50 || fy != 50) {
            out.put("data-fx", fmt(fx));
            out.put("data-fy", fmt(fy));
        }
        if (rotate != 0) out.put("data-rotate", fmt(rotate));
        if ("true".equals(in.get("data-shadow"))) out.put("data-shadow", "true");
        if ("true".equals(in.get("data-border"))) out.put("data-border", "true");
        if ("true".equals(in.get("data-lightbox"))) out.put("data-lightbox", "true");
        String imageHover = oneOf(in.get("data-hover"), IMAGE_HOVERS, "none");
        if (!"none".equals(imageHover)) out.put("data-hover", imageHover);
        // Shape mask + filters (spec §16.3): whole numbers, defaults emit nothing.
        String mask = oneOf(in.get("data-mask"), IMAGE_MASKS, "none");
        if (!"none".equals(mask)) out.put("data-mask", mask);
        double fb = clamp(in.get("data-fb"), 50, 150, 100, 0);
        double fc = clamp(in.get("data-fc"), 50, 150, 100, 0);
        double fs = clamp(in.get("data-fs"), 0, 200, 100, 0);
        double fg = clamp(in.get("data-fg"), 0, 100, 0, 0);
        double fbl = clamp(in.get("data-fbl"), 0, 10, 0, 0);
        if (fb != 100) out.put("data-fb", fmt(fb));
        if (fc != 100) out.put("data-fc", fmt(fc));
        if (fs != 100) out.put("data-fs", fmt(fs));
        if (fg != 0) out.put("data-fg", fmt(fg));
        if (fbl != 0) out.put("data-fbl", fmt(fbl));
        // Hotspots (spec 16.3): rewritten to the canonical form, dropped when none is valid.
        String hotspots = RichPageHotspots.normalize(in.get("data-hs"));
        if (!hotspots.isEmpty()) out.put("data-hs", hotspots);

        // Same string as schema.ts imageStyle().
        StringBuilder style = new StringBuilder("--w: ").append(fmt(width)).append("%;");
        if (free) {
            style.append(" --x: ").append(fmt(x)).append("%; --y: ").append(fmt(y)).append("%;");
        }
        double effective = "behind".equals(layout) ? Math.min(opacity, OPACITY_BEHIND_MAX) : opacity;
        if (effective < 100) {
            style.append(" --o: ").append(fmt(BigDecimal.valueOf(effective).divide(BigDecimal.valueOf(100))))
                    .append(";");
        }
        if (fx != 50 || fy != 50) {
            style.append(" --fx: ").append(fmt(fx)).append("%; --fy: ").append(fmt(fy)).append("%;");
        }
        if (rotate != 0) style.append(" --rot: ").append(fmt(rotate)).append("deg;");
        if (fb != 100) style.append(" --fb: ").append(fmt(percent(fb))).append(";");
        if (fc != 100) style.append(" --fc: ").append(fmt(percent(fc))).append(";");
        if (fs != 100) style.append(" --fs: ").append(fmt(percent(fs))).append(";");
        if (fg != 0) style.append(" --fg: ").append(fmt(percent(fg))).append(";");
        if (fbl != 0) style.append(" --fbl: ").append(fmt(fbl)).append("px;");
        out.put("style", style.toString());
    }

    // ── Text styles (existing editor: font size / colour / family) ────────────

    /** The old editor's colour / size / family declarations that are safe to keep. */
    private static List<String> textStyle(String style) {
        List<String> kept = new ArrayList<>();
        if (style == null) return kept;
        Map<String, String> decls = declarations(style);
        String family = decls.get("font-family");
        if (family != null && FONT_FAMILY.matcher(family).matches()) kept.add("font-family: " + family + ";");
        String size = decls.get("font-size");
        if (size != null && isSafeFontSize(size)) kept.add("font-size: " + size + ";");
        String color = decls.get("color");
        if (color != null && (HEX_COLOR.matcher(color).matches() || RGB_COLOR.matcher(color).matches())) {
            kept.add("color: " + color + ";"); // as written (old content stays byte-identical)
        } else if (color != null && color.matches("^var\\(--rc-c-[a-z-]+\\)$") && RichTextFormats.isCssColor(color)) {
            kept.add("color: " + color + ";");
        }
        return kept;
    }

    /** n / 100 as the same decimal JavaScript prints ("1.2", "0.57"). */
    private static BigDecimal percent(double n) {
        return BigDecimal.valueOf(n).divide(BigDecimal.valueOf(100));
    }

    private static boolean isSafeFontSize(String value) {
        var m = LENGTH.matcher(value);
        if (!m.matches()) return false;
        double n = Double.parseDouble(m.group(1));
        return switch (m.group(2)) {
            case "px", "pt" -> n >= 6 && n <= 120;
            case "rem", "em" -> n >= 0.4 && n <= 8;
            default -> n >= 40 && n <= 400; // %
        };
    }

    private static String textAlign(String style) {
        if (style == null) return null;
        String align = declarations(style).get("text-align");
        return align != null && TEXT_ALIGNS.contains(align) ? align : null;
    }

    private static Map<String, String> declarations(String style) {
        Map<String, String> out = new LinkedHashMap<>();
        for (String part : style.split(";")) {
            int colon = part.indexOf(':');
            if (colon <= 0) continue;
            String prop = part.substring(0, colon).trim().toLowerCase();
            String value = part.substring(colon + 1).trim();
            // Anything that could smuggle a function, URL or escape is refused.
            if (value.isEmpty() || value.contains("\\") || value.contains("/*")
                    || value.toLowerCase().contains("url(") || value.toLowerCase().contains("expression(")) {
                continue;
            }
            out.put(prop, value);
        }
        return out;
    }

    // ── URLs + ids ────────────────────────────────────────────────────────────

    /** http(s), mailto, tel, "/path" or "#anchor" — never "//host" or other schemes. */
    static boolean isSafeHref(String value) {
        if (value == null) return false;
        String href = value.trim();
        if (href.isEmpty() || href.length() > 2000) return false;
        if (CONTROL_OR_SPACE.matcher(href).find()) return false;
        if (href.startsWith("//")) return false;
        if (href.startsWith("/") || href.startsWith("#")) return true;
        return SAFE_SCHEME.matcher(href).matches();
    }

    static boolean isSafeImageSrc(String value) {
        if (value == null) return false;
        String src = value.trim();
        if (src.isEmpty() || src.length() > 2000) return false;
        if (CONTROL_OR_SPACE.matcher(src).find() || src.matches(".*[\"'<>].*")) return false;
        if (src.startsWith("//")) return false;
        if (src.startsWith("/")) return true;
        return HTTP_URL.matcher(src).matches();
    }

    static boolean isValidVideo(String provider, String id) {
        if (id == null) return false;
        if ("youtube".equals(provider)) return YOUTUBE_ID.matcher(id).matches();
        if ("vimeo".equals(provider)) return VIMEO_ID.matcher(id).matches();
        return false;
    }

    // ── About blocks: maps, style props ───────────────────────────────────────

    /**
     * schema.ts parseMapUrl: https only; Google Maps embed URLs on any
     * *.google.com host, OpenStreetMap /export/embed URLs.
     */
    static String mapEmbedProvider(String src) {
        if (src == null) return null;
        String s = src.trim();
        java.net.URI uri;
        try {
            uri = new java.net.URI(s);
        } catch (java.net.URISyntaxException e) {
            return null;
        }
        if (!"https".equalsIgnoreCase(uri.getScheme())) return null;
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase();
        String path = uri.getPath() == null ? "" : uri.getPath();
        String query = uri.getQuery() == null ? "" : uri.getQuery();
        if ((host.equals("google.com") || host.endsWith(".google.com"))
                && (path.startsWith("/maps/embed")
                || (path.startsWith("/maps") && query.contains("output=embed")))) {
            return "google";
        }
        if ((host.equals("openstreetmap.org") || host.equals("www.openstreetmap.org"))
                && path.startsWith("/export/embed")) {
            return "osm";
        }
        return null;
    }

    /** A map iframe src is safe only when it parses as a real embed URL. */
    static boolean isSafeMapSrc(String src) {
        return mapEmbedProvider(src) != null;
    }

    /** schema.ts socialNetFromHref — guesses the network from a profile URL. */
    static String socialNetFromHref(String href) {
        String h = href.toLowerCase();
        if (h.contains("facebook.com") || h.contains("fb.com")) return "facebook";
        if (h.contains("instagram.com")) return "instagram";
        if (h.contains("wa.me") || h.contains("whatsapp.com")) return "whatsapp";
        if (h.contains("youtube.com") || h.contains("youtu.be")) return "youtube";
        if (h.contains("x.com") || h.contains("twitter.com")) return "x";
        if (h.contains("t.me") || h.contains("telegram.")) return "telegram";
        if (h.contains("tiktok.com")) return "tiktok";
        if (h.startsWith("mailto:")) return "email";
        return "website";
    }

    /** One custom property out of an inline style, if it is a CSS colour. */
    private static String styleColor(String style, String prop) {
        if (style == null) return "";
        String v = declarations(style).get(prop);
        return v != null && RichTextFormats.isCssColor(v) ? v : "";
    }

    // ── Small helpers ─────────────────────────────────────────────────────────

    private static Set<String> allowedClasses(String tag, String classAttr) {
        Set<String> allowed = CLASSES.getOrDefault(tag, Set.of());
        if (classAttr == null || allowed.isEmpty()) return Set.of();
        return Arrays.stream(classAttr.trim().split("\\s+"))
                .filter(allowed::contains)
                .collect(Collectors.toCollection(java.util.LinkedHashSet::new));
    }

    private static String oneOf(String value, Set<String> allowed, String fallback) {
        return value != null && allowed.contains(value) ? value : fallback;
    }

    /**
     * Like {@link #clamp} but only for strictly-positive values: 0 / missing /
     * unparsable → null (used for the free-section aspect-ratio attrs where 0
     * means "unset" and must survive the clamp).
     */
    private static Double positiveClamp(String value, double min, double max, int digits) {
        if (value == null) return null;
        try {
            double n = Double.parseDouble(value.trim());
            if (!Double.isFinite(n) || n <= 0) return null;
        } catch (NumberFormatException e) {
            return null;
        }
        return clamp(value, min, max, 0, digits);
    }

    /** Parse, clamp to [min, max] and round to {@code digits}; unparsable → fallback. */
    static double clamp(String value, double min, double max, double fallback, int digits) {
        Double n = clampOrNull(value, min, max, digits);
        return n == null ? fallback : n;
    }

    private static Double clampOrNull(String value, double min, double max, int digits) {
        if (value == null) return null;
        double n;
        try {
            n = Double.parseDouble(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
        if (!Double.isFinite(n)) return null;
        double factor = Math.pow(10, digits);
        double rounded = Math.round(Math.min(max, Math.max(min, n)) * factor) / factor;
        return rounded == 0 ? 0.0 : rounded;
    }

    /** Same text as JavaScript's String(n): "16", "12.5", "-3", "0". */
    static String fmt(double n) {
        return fmt(BigDecimal.valueOf(n));
    }

    private static String fmt(BigDecimal n) {
        BigDecimal stripped = n.stripTrailingZeros();
        if (stripped.signum() == 0) return "0";
        return stripped.toPlainString();
    }

    private static String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }
}
