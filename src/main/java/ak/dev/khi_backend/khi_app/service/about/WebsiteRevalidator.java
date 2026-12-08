package ak.dev.khi_backend.khi_app.service.about;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/**
 * Tells the public website its cached About page is stale (spec §14: "clear
 * the cache when the page is published"). Fire-and-forget: a failure only
 * means visitors see the previous page until the website's own short cache
 * expires, so it must never fail a publish. Disabled while no URL is set.
 */
@Slf4j
@Component
public class WebsiteRevalidator {

    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .build();

    private final String url;
    private final String secret;

    public WebsiteRevalidator(
            @Value("${khi.website.revalidate-url:}") String url,
            @Value("${khi.website.revalidate-secret:}") String secret) {
        this.url = url == null ? "" : url.trim();
        this.secret = secret == null ? "" : secret.trim();
    }

    public boolean enabled() {
        return !url.isEmpty() && !secret.isEmpty();
    }

    /** Revalidate the website's "about" cache tag once the surrounding transaction has committed. */
    public void aboutChanged() {
        if (!enabled()) return;
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    send();
                }
            });
        } else {
            send();
        }
    }

    void send() {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(5))
                    .header("Content-Type", "application/json")
                    .header("x-revalidation-secret", secret)
                    .POST(HttpRequest.BodyPublishers.ofString("{\"tags\":[\"about\"]}"))
                    .build();
            CLIENT.sendAsync(request, HttpResponse.BodyHandlers.discarding()).whenComplete((res, err) -> {
                if (err != null) log.warn("About revalidation failed: {}", err.toString());
                else if (res.statusCode() >= 300) log.warn("About revalidation answered {}", res.statusCode());
            });
        } catch (RuntimeException e) {
            log.warn("About revalidation not sent: {}", e.toString());
        }
    }
}
