package dev.relism.flash.ext.validation;

import dev.relism.flash.http.HttpException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Raised when a value breaks its rules. Extends {@link HttpException} with status 422, so Flash's
 * default exception handler renders it without this module registering anything, each failure in
 * the {@code errors} member.
 *
 * <p>Whichever engine found them, the failures reach the caller in one shape.
 */
public final class ValidationException extends HttpException {

    private final transient List<Violation> violations;

    public ValidationException(List<Violation> violations) {
        super(422, "The request is invalid");
        this.violations = List.copyOf(violations);
        List<Map<String, String>> errors = new ArrayList<>(violations.size());
        for (Violation violation : violations) {
            Map<String, String> error = new LinkedHashMap<>(4);
            error.put("pointer", violation.pointer());
            error.put("detail", violation.message());
            errors.add(error);
        }
        member("errors", errors);
    }

    /** The individual failures, in the order the engine reported them. */
    public List<Violation> violations() {
        return violations;
    }

    /**
     * One broken rule: the RFC 6901 pointer to the value that broke it in the decoded document,
     * {@code ""} for the whole of it, and what it wanted.
     */
    public record Violation(String pointer, String message) {

        /** The pointer to {@code segments}, outermost first. */
        public static String pointer(Iterable<?> segments) {
            StringBuilder out = new StringBuilder();
            for (Object segment : segments) out.append('/').append(segment.toString().replace("~", "~0").replace("/", "~1"));
            return out.toString();
        }
    }
}
