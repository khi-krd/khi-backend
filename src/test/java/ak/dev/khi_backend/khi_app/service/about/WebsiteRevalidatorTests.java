package ak.dev.khi_backend.khi_app.service.about;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class WebsiteRevalidatorTests {

    @Test
    void staysOffWithoutAUrlAndSecret() {
        assertThat(new WebsiteRevalidator("", "").enabled()).isFalse();
        assertThat(new WebsiteRevalidator("http://x/api", "").enabled()).isFalse();
        assertThat(new WebsiteRevalidator("", "s").enabled()).isFalse();
        // Must not throw or block when disabled.
        new WebsiteRevalidator("", "").aboutChanged();
    }

    @Test
    void postsTheAboutTagWithTheSecretHeader() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicReference<String> body = new AtomicReference<>();
        AtomicReference<String> secret = new AtomicReference<>();
        AtomicReference<String> method = new AtomicReference<>();
        CountDownLatch seen = new CountDownLatch(1);
        server.createContext("/api/revalidate", exchange -> {
            method.set(exchange.getRequestMethod());
            secret.set(exchange.getRequestHeaders().getFirst("x-revalidation-secret"));
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
            seen.countDown();
        });
        server.start();
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/api/revalidate";
            WebsiteRevalidator revalidator = new WebsiteRevalidator(url, "topsecret");
            assertThat(revalidator.enabled()).isTrue();
            revalidator.aboutChanged(); // no transaction here → sent immediately
            assertThat(seen.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(method.get()).isEqualTo("POST");
            assertThat(secret.get()).isEqualTo("topsecret");
            assertThat(body.get()).isEqualTo("{\"tags\":[\"about\"]}");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void anUnreachableWebsiteNeverBreaksAPublish() {
        // Nothing listens on port 9 — the call fails asynchronously and is only logged.
        new WebsiteRevalidator("http://127.0.0.1:9/api/revalidate", "s").aboutChanged();
    }
}
