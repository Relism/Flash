package dev.relism.flash.routing;

import dev.relism.flash.http.ContentType;
import dev.relism.flash.http.HttpException;
import dev.relism.flash.http.Response;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Failures are answered as RFC 9457 problems. */
class ErrorsTest {

    private static String render(HttpException refused) {
        return new String(Errors.render(refused, new Response(200, ContentType.NONE)), StandardCharsets.UTF_8);
    }

    @Test
    void aProblemCarriesItsTypeTitleStatusDetailAndMembersInOrder() {
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("pointer", "/items/0/name");
        error.put("detail", "must not be \"blank\"");
        HttpException refused = new HttpException(422, "The request is invalid")
                .type(URI.create("urn:example:invalid"))
                .member("errors", List.of(error))
                .member("retry", false)
                .member("count", 2)
                .member("ratio", 0.5)
                .member("none", Arrays.asList((Object) null));

        assertEquals("{\"type\":\"urn:example:invalid\",\"title\":\"Unprocessable Entity\",\"status\":422,"
                + "\"detail\":\"The request is invalid\",\"errors\":[{\"pointer\":\"/items/0/name\",\"detail\":\"must not be \\\"blank\\\"\"}],"
                + "\"retry\":false,\"count\":2,\"ratio\":0.5,\"none\":[null]}", render(refused));
    }

    @Test
    void aMessageThatOnlyRepeatsTheTitleIsNoDetail() {
        assertEquals("{\"title\":\"Unauthorized\",\"status\":401}", render(HttpException.unauthorized()));
        assertEquals("{\"status\":599,\"detail\":\"odd\"}", render(new HttpException(599, "odd")));
    }

    @Test
    void membersAreJsonValuesUnderNamesNoProblemReserves() {
        HttpException refused = new HttpException(400, "bad");
        assertThrows(IllegalArgumentException.class, () -> refused.member("status", "x"));
        assertThrows(IllegalArgumentException.class, () -> refused.member("when", List.of(new Object())));
        assertThrows(IllegalArgumentException.class, () -> refused.member("ratio", Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> refused.member("map", List.of(Map.of(1, "one"))));
    }
}
