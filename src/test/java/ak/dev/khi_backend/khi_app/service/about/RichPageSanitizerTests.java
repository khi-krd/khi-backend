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
}
