package dev.relism.flash.ext.validation.protovalidate;

import build.buf.protovalidate.ValidationResult;
import build.buf.protovalidate.Validator;
import build.buf.protovalidate.ValidatorFactory;
import build.buf.validate.FieldPathElement;
import com.google.protobuf.Message;
import dev.relism.flash.App;
import dev.relism.flash.Module;
import dev.relism.flash.ext.openapi.OpenApiContributor;
import dev.relism.flash.ext.validation.Validation;
import dev.relism.flash.ext.validation.ValidationException;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Validates protobuf messages with rules declared in their descriptors, whichever codec decoded them.
 * It checks only messages, so it lives beside an engine for everything else.
 */
public final class ProtovalidateValidation implements Module, Validation {

    private final Validator validator;

    public ProtovalidateValidation() {
        this(ValidatorFactory.newBuilder().build());
    }

    /** Uses a preconfigured, thread-safe Protovalidate validator. */
    public ProtovalidateValidation(Validator validator) {
        this.validator = validator;
    }

    @Override
    public void install(App app) {
        app.install(Validation.module(this), Module.ifPresent("dev.relism.flash.ext.openapi.OpenApiContributor",
                () -> docs -> docs.add(OpenApiContributor.class, ProtovalidateDocs.class)));
    }

    @Override
    public boolean checks(Class<?> type) {
        return Message.class.isAssignableFrom(type);
    }

    /** A collection is checked element by element, each failure's pointer starting with its index. */
    @Override
    public void verify(Object value) {
        List<ValidationException.Violation> failures = new ArrayList<>();
        if (value instanceof Collection<?> items) {
            int index = 0;
            for (Object item : items) check(item, List.of(index++), failures);
        } else {
            check(value, List.of(), failures);
        }
        if (!failures.isEmpty()) throw new ValidationException(failures);
    }

    private void check(Object value, List<Object> prefix, List<ValidationException.Violation> failures) {
        if (!(value instanceof Message message)) return;
        ValidationResult result;
        try {
            result = validator.validate(message);
        } catch (build.buf.protovalidate.exceptions.ValidationException failure) {
            throw new IllegalStateException("Could not evaluate protobuf validation rules", failure);
        }
        for (build.buf.protovalidate.Violation violation : result.getViolations()) {
            build.buf.validate.Violation detail = violation.toProto();
            failures.add(new ValidationException.Violation(pointer(prefix, detail),
                    detail.hasMessage() ? detail.getMessage() : "is invalid"));
        }
    }

    private static String pointer(List<Object> prefix, build.buf.validate.Violation violation) {
        List<Object> segments = new ArrayList<>(prefix);
        for (FieldPathElement element : violation.getField().getElementsList()) {
            if (element.hasFieldName()) segments.add(element.getFieldName());
            switch (element.getSubscriptCase()) {
                case INDEX -> segments.add(element.getIndex());
                case BOOL_KEY -> segments.add(element.getBoolKey());
                case INT_KEY -> segments.add(element.getIntKey());
                case UINT_KEY -> segments.add(Long.toUnsignedString(element.getUintKey()));
                case STRING_KEY -> segments.add(element.getStringKey());
                default -> { }
            }
        }
        return ValidationException.Violation.pointer(segments);
    }
}
