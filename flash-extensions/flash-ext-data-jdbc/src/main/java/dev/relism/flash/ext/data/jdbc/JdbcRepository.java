package dev.relism.flash.ext.data.jdbc;

import dev.relism.flash.ext.data.core.*;

import java.sql.*;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public abstract class JdbcRepository<T, ID> extends Repository<T, ID> {

    private final String table;
    private final String idColumn;

    protected JdbcRepository(Tx tx, String table, String idColumn) {
        super(tx);
        this.table = table;
        this.idColumn = idColumn;
    }

    protected Connection connection() {
        return tx().resource(Connection.class);
    }

    protected abstract T mapRow(ResultSet rs) throws SQLException;

    /** What {@code findById} and {@code findAll} select: every column unless overridden. */
    protected String columns() {
        return "*";
    }

    /** For {@code save}: override with {@link #bindInsert}. */
    protected String insertSql() {
        throw new UnsupportedOperationException(getClass().getSimpleName() + " does not override insertSql()");
    }

    protected void bindInsert(PreparedStatement ps, T entity) throws SQLException {
        throw new UnsupportedOperationException(getClass().getSimpleName() + " does not override bindInsert()");
    }

    /** For {@code update}: override with {@link #bindUpdate}. */
    protected String updateSql() {
        throw new UnsupportedOperationException(getClass().getSimpleName() + " does not override updateSql()");
    }

    protected void bindUpdate(PreparedStatement ps, T entity) throws SQLException {
        throw new UnsupportedOperationException(getClass().getSimpleName() + " does not override bindUpdate()");
    }

    @Override
    protected Optional<T> doFindById(ID id) {
        return queryOne("select " + columns() + " from " + table + " where " + idColumn + " = ?", id);
    }

    /** A limit is a row limit of JDBC itself ({@code setMaxRows}), which every driver honours. */
    @Override
    protected List<T> doFind(Query<T> query) {
        JdbcSpecContext ctx = new JdbcSpecContext();
        String order = query.sort().isSorted() ? " order by " + orderClause(query.sort()) : "";
        String where = query.spec().toFragment(ctx);
        return query("select " + columns() + " from " + table + " where " + where + order, this::mapRow, query.limit(), ctx.parameters());
    }

    @Override
    protected boolean doExistsById(ID id) {
        return queryOne("select 1 from " + table + " where " + idColumn + " = ?", rs -> rs.getInt(1), id).isPresent();
    }

    @Override
    protected long doCount(Spec<T> spec) {
        JdbcSpecContext ctx = new JdbcSpecContext();
        String where = spec.toFragment(ctx);
        return queryOne("select count(*) from " + table + " where " + where, rs -> rs.getLong(1), ctx.parameters()).orElse(0L);
    }

    @Override
    protected T doSave(T entity) {
        try (PreparedStatement ps = connection().prepareStatement(insertSql(), Statement.RETURN_GENERATED_KEYS)) {
            bindInsert(ps, entity);
            ps.executeUpdate();
            applyGeneratedKey(ps, entity);
            return entity;
        } catch (SQLException e) {
            throw new TxException(e);
        }
    }

    @Override
    protected List<T> doSaveAll(Iterable<T> entities) {
        List<T> saved = new ArrayList<>();
        for (T entity : entities) {
            saved.add(doSave(entity));
        }
        return saved;
    }

    @Override
    protected T doUpdate(T entity) {
        try (PreparedStatement ps = connection().prepareStatement(updateSql())) {
            bindUpdate(ps, entity);
            ps.executeUpdate();
            return entity;
        } catch (SQLException e) {
            throw new TxException(e);
        }
    }

    @Override
    protected void doDelete(T entity) {
        throw new UnsupportedOperationException("Override doDelete() or use deleteById()");
    }

    @Override
    protected void doDeleteById(ID id) {
        mutate("delete from " + table + " where " + idColumn + " = ?", id);
    }

    @Override
    protected int doDeleteAll(Spec<T> spec) {
        JdbcSpecContext ctx = new JdbcSpecContext();
        String where = " where " + spec.toFragment(ctx);
        return mutate("delete from " + table + where, ctx.parameters());
    }

    @Override
    protected int doUpdateAll(Spec<T> spec, T patch) {
        throw new UnsupportedOperationException("Override doUpdateAll() for bulk UPDATE support");
    }

    protected Optional<T> queryOne(String sql, Object... args) {
        return queryOne(sql, this::mapRow, args);
    }

    protected <R> Optional<R> queryOne(String sql, SqlMapper<R> mapper, Object... args) {
        List<R> rows = query(sql, mapper, 0, args);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    protected List<T> queryMany(String sql, Object... args) {
        return query(sql, this::mapRow, 0, args);
    }

    protected <R> List<R> queryMany(String sql, SqlMapper<R> mapper, Object... args) {
        return query(sql, mapper, 0, args);
    }

    protected int mutate(String sql, Object... args) {
        try (PreparedStatement ps = connection().prepareStatement(sql)) {
            bind(ps, args);
            return ps.executeUpdate();
        } catch (SQLException e) {
            throw new TxException(e);
        }
    }

    private <R> List<R> query(String sql, SqlMapper<R> mapper, int maxRows, Object[] args) {
        try (PreparedStatement ps = connection().prepareStatement(sql)) {
            bind(ps, args);
            if (maxRows > 0) ps.setMaxRows(maxRows);
            try (ResultSet rs = ps.executeQuery()) {
                List<R> rows = new ArrayList<>();
                while (rs.next()) rows.add(mapper.map(rs));
                return rows;
            }
        } catch (SQLException e) {
            throw new TxException(e);
        }
    }

    private static void bind(PreparedStatement ps, Object[] args) throws SQLException {
        for (int i = 0; i < args.length; i++) {
            // JDBC 4.2 drivers must take an OffsetDateTime, not an Instant (PgJDBC refuses one)
            ps.setObject(i + 1, args[i] instanceof Instant instant ? instant.atOffset(ZoneOffset.UTC) : args[i]);
        }
    }

    protected void applyGeneratedKey(PreparedStatement ps, T entity) throws SQLException {
        // override when entity has a generated PK
    }

    private String orderClause(Sort sort) {
        return sort.columns().stream()
                .map(c -> c.column() + (c.asc() ? " ASC" : " DESC"))
                .collect(java.util.stream.Collectors.joining(", "));
    }

    @FunctionalInterface
    public interface SqlMapper<R> {
        R map(ResultSet rs) throws SQLException;
    }
}
