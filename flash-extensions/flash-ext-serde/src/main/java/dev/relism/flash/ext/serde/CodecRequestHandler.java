package dev.relism.flash.ext.serde;

import dev.relism.flash.http.HttpException;
import dev.relism.flash.http.Request;
import dev.relism.flash.http.RequestHandler;
import dev.relism.flash.http.Response;
import dev.relism.fpr.core.ByteView;
import java.lang.reflect.Type;

import static dev.relism.flash.bytes.ByteScan.equalsIgnoreCase;

/** A request handler whose input and output formats are fixed by its signature. */
public abstract class CodecRequestHandler<CI extends Codec, I, CO extends Codec, O>
        extends RequestHandler {
    private InputBinder.Reader input;
    private String mediaType;
    private Codec writer;
    private boolean noContent;

    @Override
    protected final void onInit() {
        CodecBinding binding = CodecBinding.resolve(services(), getClass(), CodecRequestHandler.class);
        input = binding.input(services(), getClass());
        if (input != null && !CodecBinding.fromRequest(binding.inType))
            mediaType = binding.in.contentType().value();
        writer = passThrough(binding.outType) ? null : binding.out;
        if (writer != null) writer.encoder(binding.outType);
        noContent = binding.outType == Void.class;
        onCodecInit();
    }

    protected void onCodecInit() {}

    protected abstract O handle(Request request, Response response, I input) throws Exception;

    @Override
    protected final Object handle(Request request, Response response) throws Exception {
        @SuppressWarnings("unchecked")
        I value = read(request) ? (I) input.read(request) : null;
        O answer = handle(request, response, value);
        if (noContent && response.getStatusCode() == 200) response.status(204);
        return writer == null || answer == null ? answer : writer.write(response, answer);
    }

    private boolean read(Request request) {
        if (input == null) return false;
        if (mediaType == null || mediaType.isEmpty()) return true;
        ByteView type = request.headerView("Content-Type");
        if (type == null && request.body().isEmpty()) return false;
        if (type == null || !mediaType(type, mediaType)) throw new HttpException(415, "The body is not " + mediaType);
        return true;
    }

    private static boolean mediaType(ByteView header, String expected) {
        int start = 0, end = header.length();
        while (start < end && (header.byteAt(start) == ' ' || header.byteAt(start) == '\t')) start++;
        int stop = start;
        while (stop < end && header.byteAt(stop) != ';' && header.byteAt(stop) != ' ' && header.byteAt(stop) != '\t') stop++;
        return equalsIgnoreCase(header, start, stop, expected);
    }

    private static boolean passThrough(Type type) {
        return type == Void.class || type == byte[].class || type instanceof Class<?> raw
                && (Response.class.isAssignableFrom(raw) || CharSequence.class.isAssignableFrom(raw));
    }
}
