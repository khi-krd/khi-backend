package ak.dev.khi_backend.khi_app.service.about;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

class RichPageSanitizerTests {

    private final RichPageSanitizer sanitizer = new RichPageSanitizer();

    private static String fixture(String name) throws IOException {
        try (InputStream in = RichPageSanitizerTests.class.getResourceAsStream("/rich-page/" + name)) {
            assertThat(in).as(name).isNotNull();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void migratedAboutDocumentsPassThroughByteForByte() throws IOException {
        // The documents the migrations generated from the live About page:
        // the first rich documents, then the sectioned drafts.
        for (String name : new String[]{"about-ckb.html", "about-ku.html",
                "about-draft-ckb.html", "about-draft-ku.html"}) {
            String html = fixture(name);
            assertThat(sanitizer.sanitize(html)).as(name).isEqualTo(html);
        }
    }

    @Test
    void sanitizingIsIdempotent() {
        String dirty = "<p style=\"text-align: center; position: fixed\" onclick=\"x()\">Hi <b>there</b>"
                + "<span class=\"rc-img evil\" data-layout=\"front\" data-width=\"250\" data-x=\"abc\" data-y=\"9\""
                + " style=\"position:fixed;--w:999%\"><img src=\"https://cdn.test/a.jpg\" alt=\"A\" onerror=\"x()\"></span></p>";
        String once = sanitizer.sanitize(dirty);
        assertThat(sanitizer.sanitize(once)).isEqualTo(once);
    }

    @Test
    void removesScriptsAndEventHandlers() {
        String out = sanitizer.sanitize(
                "<p onclick=\"steal()\" onmouseover=\"x()\">Text</p><script>alert(1)</script>"
                        + "<img src=\"https://cdn.test/a.jpg\" onerror=\"alert(1)\"><style>p{}</style>"
                        + "<svg onload=\"alert(1)\"><circle/></svg>");
        assertThat(out).doesNotContain("<script", "alert", "onclick", "onmouseover", "onerror", "onload", "<style", "<svg");
        assertThat(out).contains("<p>Text</p>");
    }

    @Test
    void removesDangerousUrlsButKeepsLinkText() {
        String out = sanitizer.sanitize(
                "<p><a href=\"javascript:alert(1)\">one</a> <a href=\" jAvAsCrIpT:alert(1)\">two</a>"
                        + " <a href=\"data:text/html,x\">three</a> <a href=\"//evil.test\">four</a>"
                        + " <a href=\"/services#4\" target=\"_blank\">five</a></p>");
        assertThat(out).doesNotContainIgnoringCase("javascript").doesNotContain("data:", "//evil");
        assertThat(out).contains("one", "two", "three", "four");
        assertThat(out).contains("<a href=\"/services#4\" target=\"_blank\" rel=\"noopener noreferrer\">five</a>");
    }

    @Test
    void keepsOnlyApprovedVideoPlayersAndRebuildsTheirSource() {
        String out = sanitizer.sanitize(
                "<div class=\"rc-video\" data-provider=\"youtube\" data-id=\"LFo3Zt6RAzU\">"
                        + "<iframe src=\"https://evil.test/x\" srcdoc=\"<script>\"></iframe></div>"
                        + "<iframe src=\"https://evil.test/frame\"></iframe>"
                        + "<div class=\"rc-video\" data-provider=\"dailymotion\" data-id=\"x8abc\"><iframe></iframe></div>");
        assertThat(out).contains("src=\"https://www.youtube-nocookie.com/embed/LFo3Zt6RAzU\"");
        assertThat(out).doesNotContain("evil.test", "srcdoc", "dailymotion");
        assertThat(out.split("<iframe", -1)).hasSize(2);
    }

    @Test
    void clampsNumbersAndRebuildsImageStyle() {
        String out = sanitizer.sanitize(
                "<p><span class=\"rc-img\" data-layout=\"behind\" data-width=\"250\" data-x=\"-500\" data-y=\"12.345\""
                        + " data-opacity=\"90\" style=\"position: fixed; background: url(x)\">"
                        + "<img src=\"https://cdn.test/a.jpg\" alt=\"A\" width=\"999999\" height=\"10\"></span>Text</p>");
        assertThat(out).contains("data-width=\"100\"", "data-x=\"-100\"", "data-y=\"12.3\"", "data-opacity=\"90\"");
        // Behind-text opacity is capped at 50% so text stays readable.
        assertThat(out).contains("style=\"--w: 100%; --x: -100%; --y: 12.3%; --o: 0.5;\"");
        assertThat(out).doesNotContain("position", "url(", "width=\"999999\"");
    }

    @Test
    void dropsUnknownClassesDataAttributesAndFreeStyles() {
        String out = sanitizer.sanitize(
                "<p class=\"evil\" data-foo=\"1\" style=\"color: red; text-align: right\">A</p>"
                        + "<h2 id=\"x\" style=\"text-align: center\">B</h2>"
                        + "<div class=\"rc-cards hacked\" data-columns=\"9\" data-variant=\"neon\">"
                        + "<article class=\"rc-card\"><div class=\"rc-card-body\"><h3 class=\"rc-card-title\">T</h3>"
                        + "<p class=\"rc-card-text\">D</p></div></article></div>");
        assertThat(out).contains("<p style=\"text-align: right;\">A</p>", "<h2 style=\"text-align: center;\">B</h2>");
        assertThat(out).contains("class=\"rc-cards\" data-columns=\"4\" data-image=\"top\" data-variant=\"border\" data-ratio=\"4:3\"");
        assertThat(out).doesNotContain("evil", "data-foo", "hacked", "id=\"x\"", "color: red");
    }

    @Test
    void keepsExistingEditorTextStylesWithValidatedValues() {
        String out = sanitizer.sanitize(
                "<p><span style=\"font-size: 18px;\"><strong>Name</strong></span>"
                        + "<span style=\"font-size: 9999px; color: expression(alert(1))\">x</span></p>");
        assertThat(out).contains("<span style=\"font-size: 18px;\"><strong>Name</strong></span>");
        assertThat(out).doesNotContain("9999px", "expression");
    }

    @Test
    void neverChangesText() {
        String text = "ئینستیتیوتی کەلەپووری کورد \"مەزهەر خالقی\" & <3 — Enstîtûya Kelepûra Kurd";
        String html = "<p>" + text.replace("&", "&amp;").replace("<", "&lt;") + "</p>";
        String out = sanitizer.sanitize("<div class=\"x\"><font color=\"red\">" + html + "</font></div>");
        assertThat(org.jsoup.Jsoup.parse(out).text()).isEqualTo(text);
    }

    @Test
    void nullAndBlankInput() {
        assertThat(sanitizer.sanitize(null)).isNull();
        assertThat(sanitizer.sanitize("   ")).isEmpty();
    }

    @Test
    void columnsAndSpacersFromTheEditorPassThroughByteForByte() {
        // Exactly what schema.ts serializes (see the website's rich-page.test.ts).
        String[] canonical = {
                "<div class=\"rc-cols\" data-widths=\"30 70\" data-stack=\"reverse\" style=\"--cols: 30fr 70fr;\"><div class=\"rc-col\"><p>left</p></div><div class=\"rc-col\"><p>right</p></div></div>",
                "<div class=\"rc-cols\" data-widths=\"33.3 33.3 33.4\" style=\"--cols: 33.3fr 33.3fr 33.4fr;\"><div class=\"rc-col\"><p>a</p></div><div class=\"rc-col\"><p>b</p></div><div class=\"rc-col\"><p>c</p></div></div>",
                "<div class=\"rc-cols\" data-widths=\"25 25 25 25\" style=\"--cols: 25fr 25fr 25fr 25fr;\"><div class=\"rc-col\"><p>1</p></div><div class=\"rc-col\"><p>2</p></div><div class=\"rc-col\"><p>3</p></div><div class=\"rc-col\"><p>4</p></div></div>",
                "<p>above</p><div class=\"rc-spacer\" data-h=\"4.5\" aria-hidden=\"true\" style=\"--h: 4.5rem;\"></div><p>below</p>",
        };
        for (String html : canonical) {
            assertThat(sanitizer.sanitize(html)).isEqualTo(html);
        }
    }

    @Test
    void columnWidthsAreClampedRescaledAndTheStyleRebuilt() {
        String out = sanitizer.sanitize(
                "<div class=\"rc-cols evil\" data-widths=\"5 300\" data-stack=\"sideways\" style=\"--cols: 1fr; position: fixed\" onclick=\"x()\">"
                        + "<div class=\"rc-col\"><p>a</p></div><div class=\"rc-col\"><p>b</p></div></div>");
        assertThat(out).isEqualTo(
                "<div class=\"rc-cols\" data-widths=\"10 90\" style=\"--cols: 10fr 90fr;\">"
                        + "<div class=\"rc-col\"><p>a</p></div><div class=\"rc-col\"><p>b</p></div></div>");
        // Same arithmetic as schema.ts normalizeColumnWidths.
        assertThat(RichPageSanitizer.columnWidths("40 40 40", 3)).containsExactly(33.3, 33.3, 33.4);
        assertThat(RichPageSanitizer.columnWidths("12 88", 2)).containsExactly(12.0, 88.0);
        assertThat(RichPageSanitizer.columnWidths("20 30 50", 2)).containsExactly(50.0, 50.0);
        assertThat(RichPageSanitizer.columnWidths("", 4)).containsExactly(25.0, 25.0, 25.0, 25.0);
    }

    @Test
    void spacerHeightIsClampedAndNoOtherDivKeepsAStyle() {
        assertThat(sanitizer.sanitize("<div class=\"rc-spacer\" data-h=\"999\" style=\"height:100vh\" onclick=\"x()\"></div>"))
                .isEqualTo("<div class=\"rc-spacer\" data-h=\"20\" aria-hidden=\"true\" style=\"--h: 20rem;\"></div>");
        assertThat(sanitizer.sanitize("<div class=\"rc-card-body\" style=\"--cols: 1fr 1fr\" data-h=\"3\"><p>x</p></div>"))
                .isEqualTo("<div class=\"rc-card-body\"><p>x</p></div>");
    }

    @Test
    void keepsTextFormatsWithValidatedValues() {
        String out = sanitizer.sanitize(
                "<p class=\"rc-lead\" style=\"text-align: end; position: fixed\" data-indent=\"2\" data-lh=\"1.4\" data-sb=\"0.5\""
                        + " data-box=\"side\" data-box-bg=\"sunken\" data-drop=\"3\" data-cols=\"2\" data-wrap=\"\" onclick=\"x()\">a</p>"
                        + "<h4 data-look=\"2\" data-lh=\"compact\">b</h4><h2 data-look=\"2\">c</h2>"
                        + "<blockquote data-variant=\"pull\"><p>q</p></blockquote>"
                        + "<div class=\"rc-callout\" data-tone=\"custom\" data-icon=\"heart\" data-bg=\"#FFF7ED\" data-border=\"primary\" style=\"top:0\"><div class=\"rc-callout-body\"><p>n</p></div></div>"
                        + "<ul data-style=\"icon\" data-icon=\"star\" data-marker-color=\"primary\" data-spacing=\"relaxed\"><li data-check=\"no\"><p>i</p></li></ul>"
                        + "<ol start=\"3\" reversed=\"\" data-style=\"abjad\"><li><p>o</p></li></ol>"
                        + "<pre data-variant=\"plain\"><code class=\"language-js\">x</code></pre><hr data-variant=\"icon\" data-icon=\"star\">"
                        + "<p><s>s</s><sup>1</sup><sub>2</sub><code>c</code><kbd>k</kbd><mark data-color=\"#fde68a\">m</mark>"
                        + "<abbr title=\"Kurdish Heritage Institute\">KHI</abbr><bdi dir=\"ltr\">+964</bdi>"
                        + "<u data-u=\"wavy\" data-uc=\"danger\" data-ut=\"2\">u</u>"
                        + "<span class=\"rc-tip\" data-tip=\"note\">t</span>"
                        + "<span style=\"color: var(--rc-c-primary); --fs: 1.5rem\" data-fs=\"1.5\" data-fw=\"600\" data-case=\"smallcaps\" data-grad=\"#ff0000 primary\" data-font=\"archivo\" data-cs=\"note\">f</span></p>");
        assertThat(out)
                .contains("<p class=\"rc-lead\" data-indent=\"2\" data-lh=\"1.4\" data-sb=\"0.5\" data-box=\"side\" data-box-bg=\"sunken\" data-drop=\"3\" data-cols=\"2\" data-wrap=\"\" style=\"text-align: end; --lh: 1.4; --sb: 0.5em; --bxb: var(--rc-c-sunken);\">a</p>")
                .contains("<h4 data-lh=\"compact\" data-look=\"2\">b</h4><h2>c</h2>")
                .contains("<blockquote data-variant=\"pull\">")
                .contains("<div class=\"rc-callout\" data-tone=\"custom\" data-icon=\"heart\" data-bg=\"#fff7ed\" data-border=\"primary\" style=\"--cb: #fff7ed; --cbd: var(--rc-c-primary);\"><div class=\"rc-callout-body\">")
                .contains("<ul data-style=\"icon\" data-icon=\"star\" data-marker-color=\"primary\" style=\"--mc: var(--rc-c-primary);\" data-spacing=\"relaxed\"><li data-check=\"no\">")
                .contains("<ol data-style=\"abjad\" start=\"3\" reversed>")
                .contains("<pre data-variant=\"plain\"><code class=\"language-js\">x</code></pre><hr data-variant=\"icon\" data-icon=\"star\">")
                .contains("<s>s</s><sup>1</sup><sub>2</sub><code>c</code><kbd>k</kbd><mark data-color=\"#fde68a\" style=\"--hl: #fde68a;\">m</mark>")
                .contains("<abbr title=\"Kurdish Heritage Institute\">KHI</abbr><bdi dir=\"ltr\">+964</bdi>")
                .contains("<u data-u=\"wavy\" data-uc=\"danger\" data-ut=\"2\" style=\"--uc: var(--rc-c-danger); --ut: 2px;\">u</u>")
                .contains("<span class=\"rc-tip\" tabindex=\"0\" data-tip=\"note\" aria-description=\"note\">t</span>")
                .contains("data-fs=\"1.5\" data-fw=\"600\" data-case=\"smallcaps\" data-grad=\"#ff0000 primary\" data-font=\"archivo\" data-cs=\"note\" style=\"color: var(--rc-c-primary); --fs: 1.5rem; --g1: #ff0000; --g2: var(--rc-c-primary);\">f</span>")
                .doesNotContain("position").doesNotContain("onclick").doesNotContain("top:0");
    }

    @Test
    void textFormatValuesAreClampedOrDropped() {
        String out = sanitizer.sanitize(
                "<p data-indent=\"99\" data-lh=\"7\" data-sb=\"-3\" data-drop=\"9\" data-box=\"glow\" data-box-bg=\"red\">a</p>"
                        + "<ul data-style=\"upper-roman\" data-marker-color=\"url(x)\"><li data-check=\"maybe\"><p>b</p></li></ul>"
                        + "<p><span data-fs=\"99\" data-fw=\"650\" data-grad=\"red blue\" data-cs=\"Bad Id\" style=\"color: expression(x); --fs: 9rem\">c</span>"
                        + "<bdi dir=\"evil\">d</bdi><code class=\"language-js onclick\">e</code><span class=\"rc-tip\" data-tip=\" \">f</span>"
                        + "<abbr title=\"\">g</abbr><mark data-color=\"javascript:x\">h</mark></p>"
                        + "<div class=\"rc-callout\" data-tone=\"evil\" data-icon=\"skull\"><div class=\"rc-callout-body\"><p>i</p></div></div>");
        assertThat(out)
                .contains("<p data-indent=\"8\" data-lh=\"3\" data-sb=\"0\" data-drop=\"4\" style=\"--lh: 3; --sb: 0em;\">a</p>")
                .contains("<ul><li><p>b</p></li></ul>")
                .contains("<span data-fs=\"6\" data-fw=\"700\" style=\"--fs: 6rem;\">c</span>")
                .contains("<bdi dir=\"ltr\">d</bdi><code>e</code><span>f</span><abbr>g</abbr><mark>h</mark>")
                .contains("<div class=\"rc-callout\" data-tone=\"info\" data-icon=\"info\">")
                .doesNotContain("expression").doesNotContain("javascript").doesNotContain("Bad Id")
                .doesNotContain("onclick").doesNotContain("skull").doesNotContain("url(");
    }

    @Test
    void textStylesSettingsAreNormalizedLikeTheWebsite() {
        String json = RichPageSettings.normalize(java.util.Map.of(
                "v", 1,
                "styles", java.util.Map.of(
                        "p", java.util.Map.of("all", java.util.Map.of(
                                "color", "red; } body { display:none", "font", "Comic Sans",
                                "size", java.util.Map.of("d", 99), "lh", -1, "weight", 650)),
                        "evil", java.util.Map.of("all", java.util.Map.of("color", "#000"))),
                "custom", java.util.List.of(
                        java.util.Map.of("id", "fine", "name", "Fine", "props", java.util.Map.of("color", "primary", "italic", true)),
                        java.util.Map.of("id", "x} body{", "name", "x"),
                        java.util.Map.of("id", "fine", "name", "Dupe"))));
        assertThat(json).isEqualTo(
                "{\"v\":1,\"styles\":{\"p\":{\"all\":{\"weight\":700,\"size\":{\"d\":6},\"lh\":1}}},"
                        + "\"custom\":[{\"id\":\"fine\",\"name\":\"Fine\",\"props\":{\"color\":\"primary\",\"italic\":true}}]}");
        assertThat(RichPageSettings.normalize("not json")).isNull();
        assertThat(RichPageSettings.normalize(java.util.Map.of("v", 1, "styles", java.util.Map.of()))).isNull();
    }

    @Test
    void aboutBlocksKeepValidatedAttributes() {
        String out = sanitizer.sanitize(
                "<div class=\"rc-stats\" data-cols=\"5\" data-digits=\"bad\"><div class=\"rc-stat\">"
                        + "<span class=\"rc-stat-num\" data-digits=\"arabic\">2024</span>"
                        + "<span class=\"rc-stat-label\">Years</span></div></div>"
                        + "<div class=\"rc-logos\" data-gray=\"false\" data-mobile=\"grid\">"
                        + "<a class=\"rc-logo\" href=\"https://x.test\" aria-label=\"L\"><img class=\"rc-logo-img\" src=\"https://cdn.test/a.png\" alt=\"\"></a></div>"
                        + "<div class=\"rc-gallery\" data-cols=\"9\" data-mobile=\"scroll\" data-lightbox=\"yes\">"
                        + "<figure class=\"rc-gal-item\"><a class=\"rc-gal-link\" href=\"https://cdn.test/a.png\"><img class=\"rc-gal-img\" src=\"https://cdn.test/a.png\" alt=\"\"></a></figure></div>"
                        + "<div class=\"rc-map\" data-provider=\"evil\">"
                        + "<iframe src=\"https://www.google.com/maps/embed?pb=x\" title=\"M\" allowfullscreen></iframe></div>"
                        + "<div class=\"rc-social\"><a class=\"rc-soc\" data-net=\"evil\" href=\"https://x.test\">"
                        + "<svg class=\"rc-soc-svg\" viewBox=\"0 0 24 24\" fill=\"currentColor\"><path d=\"M1 2\"/></svg></a></div>"
                        + "<span class=\"rc-icon rc-icon-lg\" data-icon=\"skull\" role=\"img\" aria-label=\"bad\" style=\"--ic: red; color: red\"></span>"
                        + "<div class=\"rc-shape rc-shape-circle\" style=\"--sc: #f00; --sb: url(x); top:0\" aria-hidden=\"true\"></div>"
                        + "<nav class=\"rc-toc\" data-from=\"9\" data-to=\"2\" data-title=\"T\"></nav>"
                        + "<div class=\"rc-faq\" data-first=\"true\"><details class=\"rc-faq-item\" open=\"\">"
                        + "<summary class=\"rc-faq-q\">Q?</summary><div class=\"rc-faq-a\"><p>A</p></div></details></div>");
        assertThat(out)
                .contains("<div class=\"rc-stats\">")
                .contains("<span class=\"rc-stat-num\">2024</span>")
                .contains("<div class=\"rc-logos\" data-gray=\"false\" data-mobile=\"grid\">")
                .contains("<div class=\"rc-gallery\" data-mobile=\"scroll\" data-lightbox=\"false\">")
                .contains("<div class=\"rc-map\" data-provider=\"google\">")
                .contains("<iframe src=\"https://www.google.com/maps/embed?pb=x\"")
                .contains("<a class=\"rc-soc\" href=\"https://x.test\" data-net=\"website\" aria-label=\"website\">")
                .contains("fill=\"currentColor\"")
                .contains("<span class=\"rc-icon rc-icon-lg\" data-icon=\"star\" role=\"img\" aria-label=\"star\">")
                .contains("<div class=\"rc-shape rc-shape-circle\" aria-hidden=\"true\" style=\"--sc: #f00;\">")
                .contains("<nav class=\"rc-toc\" data-from=\"2\" data-to=\"6\" data-title=\"T\">")
                .contains("<div class=\"rc-faq\" data-first=\"true\">")
                .doesNotContain("data-icon=\"skull\"").doesNotContain("evil").doesNotContain("top:0")
                .doesNotContain("--sb").doesNotContain("--ic").doesNotContain("data-cols=\"5\"")
                .doesNotContain("data-digits=\"bad\"");
    }

    @Test
    void aboutBlocksDropInvalidMediaAndMapSources() {
        String out = sanitizer.sanitize(
                "<div class=\"rc-map\" data-provider=\"google\">"
                        + "<iframe src=\"https://evil.test/embed\" title=\"x\"></iframe></div>"
                        + "<div class=\"rc-video rc-video-file\" data-file=\"javascript:x\" data-poster=\"https://cdn.test/p.png\">"
                        + "<video class=\"rc-video-player\" src=\"javascript:x\" poster=\"javascript:y\" controls></video></div>"
                        + "<div class=\"rc-video rc-video-file\" data-file=\"https://cdn.test/v.mp4\" data-autoplay=\"true\">"
                        + "<video class=\"rc-video-player\" src=\"https://cdn.test/v.mp4\" autoplay muted></video></div>"
                        + "<nav class=\"rc-toc\" data-from=\"x\" data-to=\"99\"></nav>");
        assertThat(out)
                .contains("<div class=\"rc-map\"></div>")
                .doesNotContain("evil.test")
                .doesNotContain("javascript")
                .contains("<div class=\"rc-video rc-video-file\" data-file=\"https://cdn.test/v.mp4\" data-autoplay=\"true\">")
                .contains("<video class=\"rc-video-player\" controls=\"true\" preload=\"metadata\" playsinline=\"true\" src=\"https://cdn.test/v.mp4\" autoplay=\"true\" muted=\"true\" loop=\"true\">")
                .contains("<nav class=\"rc-toc\" data-from=\"2\" data-to=\"6\">");
    }

    @Test
    void animationsAndHoverKeepValidatedAttributes() {
        String out = sanitizer.sanitize(
                "<section class=\"rc-sec\" data-kind=\"text\" data-width=\"reading\""
                        + " data-pad-top=\"m\" data-pad-bot=\"m\" data-bg=\"none\""
                        + " data-anim=\"up\" data-anim-dur=\"0.8\" data-anim-delay=\"0.4\""
                        + " style=\"--pt: 3rem; --pb: 3rem; --ad: 9s; --add: 9s;\">"
                        + "<div class=\"rc-sec-body\"><p>a</p></div></section>"
                        + "<div class=\"rc-free-item\" data-d=\"0 0 50 0 1\" data-anim=\"zoom\""
                        + " data-anim-dur=\"1.2\"><p>b</p></div>"
                        + "<figure class=\"rc-table\" data-style=\"grid\" data-align=\"left\""
                        + " data-width=\"100\" data-wrap=\"none\" data-mobile=\"scroll\" data-hover=\"row\">"
                        + "<table data-style=\"grid\"><tbody><tr><td>x</td></tr></tbody></table>"
                        + "<figcaption></figcaption></figure>"
                        + "<span class=\"rc-img\" data-layout=\"block\" data-width=\"100\" data-hover=\"lift\""
                        + " style=\"--w: 100%;\"><img src=\"https://cdn.test/a.jpg\" alt=\"\"></span>");
        assertThat(out)
                .contains("data-anim=\"up\"")
                .contains("data-anim-dur=\"0.8\"")
                .contains("data-anim-delay=\"0.4\"")
                .contains("--ad: 0.8s;")
                .contains("--add: 0.4s;")
                .contains("data-anim=\"zoom\"")
                .contains("data-anim-dur=\"1.2\"")
                .doesNotContain("data-anim-delay=\"0\"")
                .contains("data-hover=\"row\"")
                .contains("data-hover=\"lift\"");
    }

    @Test
    void animationsAndHoverDropInvalidValues() {
        String out = sanitizer.sanitize(
                "<section class=\"rc-sec\" data-kind=\"text\" data-width=\"reading\""
                        + " data-pad-top=\"m\" data-pad-bot=\"m\" data-bg=\"none\""
                        + " data-anim=\"bogus\" data-anim-dur=\"99\" data-anim-delay=\"-4\""
                        + " style=\"--pt: 3rem; --pb: 3rem; --ad: 9s; --add: 9s;\">"
                        + "<div class=\"rc-sec-body\"><p>a</p></div></section>"
                        + "<div class=\"rc-free-item\" data-d=\"0 0 50 0 1\" data-anim=\"fade\""
                        + " data-anim-dur=\"0.05\" data-anim-delay=\"9\""
                        + " style=\"--dx: 0%; --dy: 0%; --dw: 50%; --dr: 0deg; --dz: 1; --ad: 9s; --add: 9s;\">"
                        + "<p>b</p></div>"
                        + "<figure class=\"rc-table\" data-style=\"grid\" data-align=\"left\""
                        + " data-width=\"100\" data-wrap=\"none\" data-mobile=\"scroll\" data-hover=\"bogus\">"
                        + "<table data-style=\"grid\"><tbody><tr><td>x</td></tr></tbody></table>"
                        + "<figcaption></figcaption></figure>");
        assertThat(out)
                // Junk kind → no anim on the section, no stray --ad/--add there.
                .contains("<section class=\"rc-sec\" data-kind=\"text\" data-width=\"reading\""
                        + " data-pad-top=\"m\" data-pad-bot=\"m\" data-bg=\"none\"")
                .doesNotContain("data-anim=\"bogus\"")
                .doesNotContain("data-hover=\"bogus\"")
                // Valid kind survives with clamped timing.
                .contains("data-anim=\"fade\"")
                .contains("data-anim-dur=\"0.2\"")
                .contains("data-anim-delay=\"3\"")
                .contains("--ad: 0.2s;")
                .contains("--add: 3s;");
    }
}
