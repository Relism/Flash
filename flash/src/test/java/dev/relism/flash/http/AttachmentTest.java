package dev.relism.flash.http;

import dev.relism.flash.App;
import dev.relism.flash.Server;
import dev.relism.flash.ServerConfig;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** A download carries its name in UTF-8 and an ASCII stand-in (RFC 6266, RFC 8187). */
class AttachmentTest {

    @Test
    void theNameReachesEveryClientItCan() throws Exception {
        Server server = Server.start(App.create().get("/file", (req, res) -> res.attachment(req.query("name")).body("x")),
                ServerConfig.builder().host("127.0.0.1").port(0).build());
        try (HttpClient client = HttpClient.newHttpClient()) {
            for (String[] expected : new String[][]{
                    {"report.pdf", "attachment; filename=\"report.pdf\"; filename*=UTF-8''report.pdf"},
                    {"my file (1).txt", "attachment; filename=\"my file (1).txt\"; filename*=UTF-8''my%20file%20%281%29.txt"},
                    {"résumé \"50%\".txt", "attachment; filename=\"r_sum_ _50__.txt\"; filename*=UTF-8''r%C3%A9sum%C3%A9%20%2250%25%22.txt"},
                    {"📄\\.md", "attachment; filename=\"__.md\"; filename*=UTF-8''%F0%9F%93%84%5C.md"}}) {
                URI uri = URI.create("http://127.0.0.1:" + server.port() + "/file?name=" + URLEncoder.encode(expected[0], StandardCharsets.UTF_8));
                HttpResponse<String> response = client.send(HttpRequest.newBuilder(uri).build(), HttpResponse.BodyHandlers.ofString());
                assertEquals(expected[1], response.headers().firstValue("Content-Disposition").orElse(null), expected[0]);
            }
            client.shutdownNow();
        } finally {
            server.stop().join();
        }
    }
}
