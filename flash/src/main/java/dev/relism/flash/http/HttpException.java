package dev.relism.flash.http;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * A failure that already knows its status. The app's error handler answers it with that status, its
 * headers and an RFC 9457 problem: {@code type} when set, {@code title} (the status's reason
 * phrase), {@code status}, {@code detail} (the message) and the extension {@link #member members}.
 *
 * <p>It carries no stack trace: it is how a request is refused, not a bug, and a 404 should cost
 * what a return costs.
 *
 * <pre>{@code
 * throw HttpException.notFound("Project");
 * throw HttpException.unauthorized().header("WWW-Authenticate", "Bearer");
 * }</pre>
 */
public class HttpException extends RuntimeException {

    private static final Set<String> RESERVED = Set.of("type", "title", "status", "detail", "instance");

    private final int status;
    private List<PreEncodedHeader> headers = List.of();
    private URI type;
    private Map<String, Object> members = Map.of();

    public HttpException(int status, String message) {
        super(message, null, false, false);
        this.status = status;
    }

    public int status() { return status; }

    /**
     * Headers the error response carries: a challenge, an {@code Allow}, a {@code Retry-After}.
     * {@link #header} adds to this instance, so an exception is thrown new, never shared.
     */
    public List<PreEncodedHeader> headers() { return headers; }

    public HttpException header(String name, String value) {
        if (headers.isEmpty()) headers = new ArrayList<>(2);
        headers.add(new PreEncodedHeader(name, value));
        return this;
    }

    /** The problem type, or null for {@code about:blank}. */
    public URI type() { return type; }

    /** What kind of problem this is, a URI a client can tell problems apart by (RFC 9457 3.1.1). */
    public HttpException type(URI type) {
        this.type = Objects.requireNonNull(type, "type");
        return this;
    }

    /** The extension members, in the order they were added. */
    public Map<String, Object> members() { return members; }

    public HttpException member(String name, String value) { return put(name, value); }

    public HttpException member(String name, long value) { return put(name, value); }

    public HttpException member(String name, double value) { return put(name, value); }

    public HttpException member(String name, boolean value) { return put(name, value); }

    public HttpException member(String name, List<?> value) { return put(name, value); }

    public HttpException member(String name, Map<String, ?> value) { return put(name, value); }

    private HttpException put(String name, Object value) {
        if (RESERVED.contains(Objects.requireNonNull(name, "name")))
            throw new IllegalArgumentException("\"" + name + "\" is a member every problem has");
        json(value);
        if (members.isEmpty()) members = new LinkedHashMap<>(4);
        members.put(name, value);
        return this;
    }

    private static void json(Object value) {
        switch (value) {
            case null -> {}
            case String s -> {}
            case Boolean b -> {}
            case Long l -> {}
            case Integer i -> {}
            case Double d when Double.isFinite(d) -> {}
            case Float f when Float.isFinite(f) -> {}
            case List<?> list -> list.forEach(HttpException::json);
            case Map<?, ?> map -> map.forEach((key, each) -> {
                if (!(key instanceof String)) throw new IllegalArgumentException("A JSON object's keys are strings: " + key);
                json(each);
            });
            default -> throw new IllegalArgumentException("Not a JSON value: " + value);
        }
    }

    public static HttpException badRequest(String message) { return new HttpException(400, message); }

    public static HttpException unauthorized() { return new HttpException(401, "Unauthorized"); }

    public static HttpException forbidden() { return forbidden("Forbidden"); }

    /** Refused with a reason the caller may be told — why the credential is not enough, never what it would take. */
    public static HttpException forbidden(String message) { return new HttpException(403, message); }

    public static HttpException notFound(String what) { return new HttpException(404, what + " not found"); }

    public static HttpException methodNotAllowed(String allow) {
        return new HttpException(405, "Method Not Allowed").header("Allow", allow);
    }

    public static HttpException conflict(String message) { return new HttpException(409, message); }

    public static HttpException unprocessable(String message) { return new HttpException(422, message); }

    public static HttpException tooManyRequests(long retryAfterSeconds) {
        return new HttpException(429, "Too Many Requests").header("Retry-After", Long.toString(retryAfterSeconds));
    }

    public static HttpException internal(String message) { return new HttpException(500, message); }
}
