package dev.relism.flash.ext.serde;

import dev.relism.flash.Services;
import dev.relism.flash.ext.openapi.OpenApiContributor;
import dev.relism.flash.ext.openapi.OpenApiOperationContribution;
import dev.relism.flash.ext.openapi.OpenApiResponseContribution;
import java.lang.reflect.Field;
import java.lang.reflect.Type;
import java.util.List;

/**
 * Tells the published document what the codecs say. A {@code CodecRequestHandler}'s two types come
 * from its signature and each end's media type from its codec; an input that is {@link FromRequest}
 * is left to whoever describes its parameters, with its codec's names. A schema is shared by every
 * codec: a field is named by the first codec that renames it, and left out only when no codec carries
 * it. Installed by {@link Codec#module}, and loaded only when flash-ext-openapi is there.
 */
final class CodecDocs implements OpenApiContributor {

    private final List<Codec> codecs;
    private final Services services;

    CodecDocs(List<Codec> codecs, Services services) {
        this.codecs = codecs;
        this.services = services;
    }

    @Override
    public OpenApiOperationContribution operationFor(Class<?> handler) {
        if (!CodecRequestHandler.class.isAssignableFrom(handler)) return OpenApiOperationContribution.empty();
        Type[] signature = TypeArguments.of(handler, CodecRequestHandler.class);
        boolean parameters = CodecBinding.fromRequest(signature[1]);
        boolean body = !parameters && signature[1] != Void.class;
        OpenApiOperationContribution.Builder operation = OpenApiOperationContribution.builder()
                .consumes(body ? codec(signature[0]).contentType() : null)
                .produces(codec(signature[2]).contentType())
                .requestType(body ? signature[1] : null)
                .responseType(signature[3]);
        // Named as the binder reads it: with the input codec's names.
        if (parameters) operation.requestParameters(signature[1], codec(signature[0])::wireName);
        if (body) {
            operation.response(400, OpenApiResponseContribution.of("The body could not be read"))
                    .response(415, OpenApiResponseContribution.of("The body is not " + codec(signature[0]).contentType().value()));
            if (services.all(Check.class).stream().anyMatch(check -> check.of(signature[1], codec(signature[0])) != null))
                operation.response(422, OpenApiResponseContribution.of("The body breaks a rule of its type"));
        }
        return operation.build();
    }

    @Override
    public String name(Field field) {
        String name = wireName(field);
        return name == null || name.equals(field.getName()) ? null : name;
    }

    @Override
    public boolean ignored(Field field) {
        return wireName(field) == null;
    }

    /** The first rename among the codecs that carry the field, its Java name, or null when none carries it. */
    private String wireName(Field field) {
        String name = null;
        for (Codec codec : codecs) {
            String said = codec.wireName(field);
            if (said == null) continue;
            if (!said.equals(field.getName())) return said;
            name = said;
        }
        return name;
    }

    @SuppressWarnings("unchecked")
    private Codec codec(Type codec) {
        return services.get((Class<? extends Codec>) codec);
    }
}
