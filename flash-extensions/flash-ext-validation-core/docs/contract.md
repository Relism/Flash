# The validation contract

## Validation

```java
public interface Validation {
    void verify(Object value);
    default boolean checks(Class<?> type) { return true; }
    default void describe(Constraints constraints) {}
    static Module module(Validation engine) { ... }
}
```

`verify` checks a value against the rules its own type declares and throws `ValidationException`
when it breaks any. Which annotations exist and how they are enforced is the engine's business.

`checks` says whether the engine has rules for a type. It is asked once per decoded type, at boot,
and a type no engine checks is decoded with no call at all. An engine answers `true` for a type
whose values may be of a subclass with rules: an interface or an abstract class.

Engines install themselves through `Validation.module(engine)`, so several live in one app. Each
decoded type is checked by the one engine that checks it; two engines that both check a type fail
the boot at the handler that decodes it, naming both.

## ValidationException

```java
public final class ValidationException extends HttpException {
    public List<Violation> violations();
    public record Violation(String pointer, String message) {
        public static String pointer(Iterable<?> segments);
    }
}
```

Status is `422`, message `The request is invalid`. Each violation is also an entry of the problem's
`errors` member, so the default error handler answers:

```json
{"title": "Unprocessable Entity", "status": 422, "detail": "The request is invalid",
 "errors": [{"pointer": "/name", "detail": "must not be blank"},
            {"pointer": "/lines/0/quantity", "detail": "must be greater than or equal to 1"}]}
```

`pointer` is an RFC 6901 JSON Pointer into the decoded document, `""` for the whole of it: property
names, then indexes and keys, with `~` and `/` escaped as `~0` and `~1`. An engine builds it with
`Violation.pointer(segments)` from its own path. When the value came through a codec, each property
is renamed as the codec writes it (`Codec.wireName`), so a field mapped as `first_name` is pointed at
as `/first_name`. A collection checked element by element starts each pointer with the index.

The exception carries every violation the engine reported, in the engine's order, not only the first.

## Who calls it

No codec does. With flash-ext-serde on the classpath, `Validation.module` adds a serde `Check`, and
every protocol decodes through `Decoder.of`: a typed handler's body, an NDJSON line and a gRPC
message are all checked, whatever the codec. A collection or an array is checked by the engine of its
element type. See [serde's codecs.md](../../flash-ext-serde/docs/codecs.md#checks).

A handler that wants to check a value it built itself takes `List<Validation>` as a constructor
parameter and calls `verify` on the engine that `checks` the value's type, or `Validation` when the
app installs one engine.

Without an engine installed, values are parsed and not checked.
