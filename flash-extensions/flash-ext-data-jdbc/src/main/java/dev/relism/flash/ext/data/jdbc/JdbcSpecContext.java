package dev.relism.flash.ext.data.jdbc;

import dev.relism.flash.ext.data.core.SpecContext;

import java.util.ArrayList;
import java.util.List;

final class JdbcSpecContext implements SpecContext {
    private final List<Object> params = new ArrayList<>();

    @Override
    public String bind(Object value) {
        params.add(value);
        return "?";
    }

    Object[] parameters() {
        return params.toArray();
    }
}
