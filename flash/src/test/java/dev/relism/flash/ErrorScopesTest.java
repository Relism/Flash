package dev.relism.flash;

import dev.relism.flash.http.HttpException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Error and not-found handlers belong to the app or mount that declares them. */
class ErrorScopesTest {

    private final HttpClient client = HttpClient.newHttpClient();
    private Server server;

    @AfterEach
    void stop() {
        client.shutdownNow();
        if (server != null) server.stop().join();
    }

    private HttpResponse<String> send(String method, String path) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + path))
                .method(method, HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
    }

    private void start(App app) {
        server = Server.start(app, ServerConfig.builder().host("127.0.0.1").port(0).build());
    }

    @Test
    void aMountAnswersTheFailuresOfItsRoutesAndOfTheMountsInsideItThatSayNothing() throws Exception {
        start(App.create()
                .onError((failure, req, res) -> res.status(500).body("root"))
                .get("/top", (req, res) -> { throw new IllegalStateException(); })
                .mount("/api", api -> api
                        .onError((failure, req, res) -> res.status(418).body("api"))
                        .get("/fail", (req, res) -> { throw new IllegalStateException(); })
                        .mount("/v1", v1 -> v1.get("/fail", (req, res) -> { throw new IllegalStateException(); }))));

        assertEquals("root", send("GET", "/top").body());
        assertEquals("api", send("GET", "/api/fail").body());
        assertEquals("api", send("GET", "/api/v1/fail").body());
    }

    @Test
    void aTargetThatIsNoPathIsAMissOfTheRoot() throws Exception {
        start(App.create()
                .onNotFound((req, res) -> res.status(404).body("root"))
                .mount("/api", api -> api.onNotFound((req, res) -> res.status(404).body("api"))));

        for (String target : new String[] {"CONNECT example.com:443", "OPTIONS *"}) {
            try (var socket = new java.net.Socket("127.0.0.1", server.port())) {
                socket.getOutputStream().write((target + " HTTP/1.1\r\nHost: x\r\nConnection: close\r\n\r\n").getBytes());
                String answer = new String(socket.getInputStream().readAllBytes());
                assertTrue(answer.endsWith("root"), target + " answered " + answer);
            }
        }
    }

    @Test
    void aMissIsAnsweredByTheDeepestMountThatSaysSoThroughItsOwnMiddleware() throws Exception {
        start(App.create()
                .onNotFound((req, res) -> "root page")
                .mount("/api", api -> api
                        .use((exchange, next) -> {
                            exchange.response().header("X-Api", "yes");
                            next.handle(exchange);
                        })
                        .onNotFound((req, res) -> res.status(404).body("no api " + req.path()))
                        .get("/items", (req, res) -> "items"))
                .mount("/plain", plain -> plain.get("/thing", (req, res) -> "thing")));

        HttpResponse<String> api = send("GET", "/api/nothing/here");
        assertEquals(404, api.statusCode());
        assertEquals("no api /api/nothing/here", api.body());
        assertEquals("yes", api.headers().firstValue("X-Api").orElse(null));
        assertEquals("no api /api", send("GET", "/api").body());
        assertEquals("root page", send("GET", "/apiary").body());
        assertEquals("root page", send("GET", "/plain/other").body());
        assertEquals("root page", send("GET", "/").body());
    }

    @Test
    void aMountWithAPathParameterOwnsItsMissesAndReadsTheParameter() throws Exception {
        start(App.create().mount("/panels/{resource}", panel -> panel
                .onNotFound((req, res) -> res.status(404).body("panel " + req.param("resource")))
                .get("/view", (req, res) -> "view")));

        assertEquals("panel r-1", send("GET", "/panels/r-1/missing").body());
        assertEquals("view", send("GET", "/panels/r-1/view").body());
    }

    @Test
    void aPathOfOtherMethodsUnderAMountIsStillA405() throws Exception {
        start(App.create().mount("/api", api -> api
                .onNotFound((req, res) -> res.status(404).body("none"))
                .post("/items", (req, res) -> "made")));

        HttpResponse<String> response = send("GET", "/api/items");
        assertEquals(405, response.statusCode());
        assertEquals("POST", response.headers().firstValue("Allow").orElse(null));
    }

    @Test
    void anErrorHandlerOfAMountAlsoAnswersItsMisses() throws Exception {
        start(App.create().mount("/api", api -> api
                .onError((failure, req, res) -> res.status(((HttpException) failure).status()).body("api error"))
                .get("/items", (req, res) -> "items")));

        HttpResponse<String> response = send("GET", "/api/missing");
        assertEquals(404, response.statusCode());
        assertEquals("api error", response.body());
    }

    @Test
    void aMountAtThePrefixOfTheMountAroundItAnswersItsMissesAndInheritsItsErrors() throws Exception {
        start(App.create()
                .onError((failure, req, res) -> res.status(599).body("root"))
                .mount("/", web -> web.onNotFound((req, res) -> { throw new IllegalStateException(); })));

        assertEquals("root", send("GET", "/anything").body());
    }

    @Test
    void twoMountsAtOnePrefixCannotBothSayHowFailuresAreAnswered() {
        App app = App.create()
                .mount("/api", api -> api.onNotFound((req, res) -> "one"))
                .mount("/api", api -> api.onError((failure, req, res) -> "two"));

        IllegalStateException refused = assertThrows(IllegalStateException.class, () -> start(app));
        assertTrue(refused.getMessage().contains("/api"));
    }
}
