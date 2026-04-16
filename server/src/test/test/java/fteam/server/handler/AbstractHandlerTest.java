package fteam.server.handler;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;

/**
 * Base class for HTTP handler integration tests.
 *
 * <p>Spins up a real {@link HttpServer} bound to an ephemeral port before each
 * test and shuts it down after. Subclasses register their specific handlers via
 * {@link #registerHandlers(HttpServer)} and then use the provided helper methods
 * ({@link #post}, {@link #get}, {@link #sendMethod}) to make requests.
 */
abstract class AbstractHandlerTest {

    protected HttpServer server;
    protected HttpClient client;
    protected int port;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        registerHandlers(server);
        server.setExecutor(Executors.newSingleThreadExecutor());
        server.start();
        port = server.getAddress().getPort();
        client = HttpClient.newHttpClient();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    /** Subclasses register the handler(s) under test. */
    protected abstract void registerHandlers(HttpServer server);

    // ── Request helpers ──────────────────────────────────────────────

    protected HttpResponse<String> post(String path, String body) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "text/plain; charset=utf-8")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        return client.send(req, HttpResponse.BodyHandlers.ofString());
    }

    protected HttpResponse<String> get(String path) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .GET()
                .build();
        return client.send(req, HttpResponse.BodyHandlers.ofString());
    }

    /** Sends an arbitrary HTTP method (e.g. DELETE) with no body. */
    protected HttpResponse<String> sendMethod(String method, String path) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .method(method, HttpRequest.BodyPublishers.noBody())
                .build();
        return client.send(req, HttpResponse.BodyHandlers.ofString());
    }
}
