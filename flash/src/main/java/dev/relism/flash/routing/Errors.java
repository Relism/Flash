package dev.relism.flash.routing;

import dev.relism.flash.http.ContentType;
import dev.relism.flash.http.Handler;
import dev.relism.flash.http.HttpException;
import dev.relism.flash.http.HttpStatus;
import dev.relism.flash.http.PreEncodedHeader;
import dev.relism.flash.http.Request;
import dev.relism.flash.http.RequestHandler;
import dev.relism.flash.http.Response;
import dev.relism.flash.template.ErrorPages;
import lombok.extern.slf4j.Slf4j;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/**
 * What an app answers when nobody said otherwise. In development: HTML pages with the stack trace.
 * Otherwise: RFC 9457 problems as {@code application/problem+json}, and nothing internal leaves the
 * server.
 */
@Slf4j
public final class Errors {

    private static final byte[] NOT_FOUND = "{\"title\":\"Not Found\",\"status\":404}".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] INTERNAL = "{\"title\":\"Internal Server Error\",\"status\":500}".getBytes(StandardCharsets.US_ASCII);

    private Errors() {}

    /** An {@link HttpException} is answered as it says; anything else is a logged 500. */
    public static ErrorHandler handler(boolean dev) {
        return (failure, request, response) -> {
            if (failure instanceof HttpException refused) return render(refused, response);
            log.error("Unhandled exception in {} {}", request.requestLine().getMethodName(), request.path(), failure);
            response.status(500);
            if (dev) {
                response.type(ContentType.TEXT_HTML);
                return ErrorPages.renderException(request, failure);
            }
            response.type(ContentType.PROBLEM_JSON);
            return INTERNAL;
        };
    }

    public static Handler notFound(boolean dev) {
        return RequestHandler.of(dev
                ? (request, response) -> {
                    response.status(404).type(ContentType.TEXT_HTML);
                    return ErrorPages.renderNotFound(request);
                }
                : (request, response) -> {
                    response.status(404).type(ContentType.PROBLEM_JSON);
                    return NOT_FOUND;
                });
    }

    public static Object recover(ErrorHandler errors, Exception failure, Request request, Response response) {
        // Too late for an error page: the connection breaks the exchange off instead.
        if (response.isCommitted()) throw new IllegalStateException("the exchange failed after its response started", failure);
        try {
            return errors.handle(failure, request, response);
        } catch (Exception broken) {
            log.error("The error handler failed on {} {}", request.requestLine().getMethodName(), request.path(), broken);
            response.status(500).type(ContentType.PROBLEM_JSON);
            return INTERNAL;
        }
    }

    /** The status, the headers and the problem of {@code refused}; a message that only repeats the title is no detail. */
    public static byte[] render(HttpException refused, Response response) {
        int status = refused.status();
        response.status(status).type(ContentType.PROBLEM_JSON);
        for (PreEncodedHeader header : refused.headers()) response.header(header);
        StringBuilder out = new StringBuilder(64).append('{');
        if (refused.type() != null) string(out.append("\"type\":"), refused.type().toString()).append(',');
        String title = HttpStatus.reasonForCode(status);
        if (title != null) string(out.append("\"title\":"), title).append(',');
        out.append("\"status\":").append(status);
        String detail = refused.getMessage();
        if (detail != null && !detail.equals(title)) string(out.append(",\"detail\":"), detail);
        refused.members().forEach((name, value) -> value(string(out.append(','), name).append(':'), value));
        return out.append('}').toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void value(StringBuilder out, Object value) {
        switch (value) {
            case null -> out.append("null");
            case String text -> string(out, text);
            case List<?> list -> {
                out.append('[');
                for (int i = 0; i < list.size(); i++) value(i == 0 ? out : out.append(','), list.get(i));
                out.append(']');
            }
            case Map<?, ?> map -> {
                out.append('{');
                boolean first = true;
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    if (!first) out.append(',');
                    first = false;
                    value(string(out, (String) entry.getKey()).append(':'), entry.getValue());
                }
                out.append('}');
            }
            default -> out.append(value); // a boolean or a finite number
        }
    }

    private static StringBuilder string(StringBuilder out, String text) {
        out.append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) out.append("\\u00").append(Character.forDigit(c >> 4, 16)).append(Character.forDigit(c & 15, 16));
                    else out.append(c);
                }
            }
        }
        return out.append('"');
    }
}
