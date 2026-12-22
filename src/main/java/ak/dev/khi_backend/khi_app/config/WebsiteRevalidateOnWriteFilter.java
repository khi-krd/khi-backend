package ak.dev.khi_backend.khi_app.config;

import ak.dev.khi_backend.khi_app.service.about.WebsiteRevalidator;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Busts the public website's data cache after successful admin writes.
 *
 * The website caches its upstream GETs on short tagged TTLs; without a bust a
 * dashboard edit would only surface when the window expires. Mutating verbs
 * on /api/v1/{entity}/… map to the website's fetch tags — the tags are cheap
 * to over-send (an unknown tag is a no-op), and reads from the same prefixes
 * never reach this code path.
 *
 * The ping is deferred to afterCommit inside the revalidator when a
 * transaction is still open — but by the time the filter regains control the
 * service transaction has already committed, so sending here is safe.
 */
@Component
@RequiredArgsConstructor
public class WebsiteRevalidateOnWriteFilter extends OncePerRequestFilter {

    private static final Set<String> MUTATING = Set.of("POST", "PUT", "PATCH", "DELETE");
    private static final String API_PREFIX = "/api/v1/";

    /** Sections whose records feed every home rail — a flag toggle or shared
     *  vocabulary edit has to bust all of them. */
    private static final List<String> ALL_CONTENT_TAGS = List.of(
            "writings", "sound-tracks", "videos", "image-collections", "news", "projects");

    private static final Map<String, List<String>> PATH_TAGS = Map.ofEntries(
            Map.entry("about", List.of("about", "about-team", "about-partners")),
            Map.entry("sound-tracks", List.of("sound-tracks", "album-of-memories", "sound-reklam-video", "topic-counts")),
            Map.entry("sound-states", List.of("sound-tracks", "sound-states")),
            Map.entry("writings", List.of("writings", "topic-counts")),
            Map.entry("book-genres", List.of("book-genres", "writings")),
            Map.entry("videos", List.of("videos", "film-reklam-video", "topic-counts")),
            Map.entry("video-categories", List.of("videos", "video-categories")),
            Map.entry("news", List.of("news", "topic-counts")),
            Map.entry("projects", List.of("projects", "topic-counts")),
            Map.entry("image-collections", List.of("image-collections", "topic-counts")),
            Map.entry("services", List.of("services")),
            Map.entry("contact", List.of("contact")),
            Map.entry("nav-menu", List.of("nav-menu")),
            Map.entry("social", List.of("social")),
            Map.entry("featured", List.of("featured")),
            Map.entry("site-settings", List.of("site-settings")),
            Map.entry("site-fonts", List.of("site-fonts")),
            Map.entry("sitemap", List.of("sitemap")),
            Map.entry("donations",
                    List.of("donations", "donation-types", "donation-type-cards", "donation-settings",
                            "donation-archive-videos")),
            // Shared vocabularies and flags reach every section's cards.
            Map.entry("topics", ALL_CONTENT_TAGS),
            Map.entry("tags", ALL_CONTENT_TAGS),
            Map.entry("popular", ALL_CONTENT_TAGS),
            Map.entry("text-blocks", ALL_CONTENT_TAGS),
            Map.entry("locations", ALL_CONTENT_TAGS));

    private final WebsiteRevalidator websiteRevalidator;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        chain.doFilter(request, response);

        if (!MUTATING.contains(request.getMethod()) || response.getStatus() >= 400
                || !websiteRevalidator.enabled()) {
            return;
        }

        String path = request.getRequestURI();
        if (!path.startsWith(API_PREFIX)) {
            return;
        }
        String rest = path.substring(API_PREFIX.length());
        String segment = rest.contains("/") ? rest.substring(0, rest.indexOf('/')) : rest;
        if (segment.isEmpty()) {
            return;
        }

        // Unknown segments pass through as their own tag — the website ignores
        // tags it never registered, so nothing is lost by sending one too many.
        List<String> tags = PATH_TAGS.getOrDefault(segment, List.of(segment));
        if (!tags.isEmpty()) {
            websiteRevalidator.tagsChanged(tags.toArray(new String[0]));
        }
    }
}
