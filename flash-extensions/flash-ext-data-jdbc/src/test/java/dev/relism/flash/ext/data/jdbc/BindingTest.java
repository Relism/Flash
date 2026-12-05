package dev.relism.flash.ext.data.jdbc;

import dev.relism.flash.ext.data.core.Tx;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The arguments of a repository's own queries fill their placeholders in order, whatever their type. */
class BindingTest {

    record Blob(UUID id, String name, Instant at, byte[] data) {}

    static final class Blobs extends JdbcRepository<Blob, UUID> {
        Blobs(Tx tx) { super(tx, "blob", "id"); }

        @Override protected Blob mapRow(ResultSet rs) throws SQLException {
            OffsetDateTime at = rs.getObject("at", OffsetDateTime.class);
            return new Blob(rs.getObject("id", UUID.class), rs.getString("name"), at == null ? null : at.toInstant(), rs.getBytes("data"));
        }

        int put(Blob blob) {
            return rwQuery(() -> mutate("insert into blob values (?, ?, ?, ?)", blob.id(), blob.name(), blob.at(), blob.data()));
        }

        Optional<Blob> named(String name) { return roQuery(() -> queryOne("select * from blob where name = ?", name)); }

        List<String> before(Instant at) {
            return roQuery(() -> queryMany("select name from blob where at < ? order by name", rs -> rs.getString(1), at));
        }

        List<Blob> unnamed() { return roQuery(() -> queryMany("select * from blob where name is null")); }

        Optional<String> firstName(SqlMapper<String> mapper) {
            return roQuery(() -> queryOne("select name from blob where name is not null order by name", mapper));
        }
    }

    @Test
    void uuidsInstantsBytesNullsAndStringsAreBoundInOrder() throws SQLException {
        JdbcDataSource source = new JdbcDataSource();
        source.setURL("jdbc:h2:mem:binding;DB_CLOSE_DELAY=-1");
        try (Connection c = source.getConnection(); Statement s = c.createStatement()) {
            s.execute("create table blob (id uuid primary key, name varchar(20), at timestamp with time zone, data varbinary(8))");
        }
        Blobs blobs = new Blobs(new Tx(new JdbcTxManager(source)));
        Instant noon = Instant.parse("2026-12-05T12:00:00Z");
        Blob first = new Blob(UUID.randomUUID(), "first", noon, new byte[] {1, 2});

        assertEquals(1, blobs.put(first));
        assertEquals(1, blobs.put(new Blob(UUID.randomUUID(), null, noon, null)));
        assertEquals(1, blobs.put(new Blob(UUID.randomUUID(), "early", noon.minusSeconds(60), null)));

        Blob read = blobs.named("first").orElseThrow();
        assertEquals(first.id(), read.id());
        assertEquals(noon, read.at());
        assertArrayEquals(first.data(), read.data());
        assertTrue(blobs.findById(first.id()).isPresent());
        assertEquals(List.of("early"), blobs.before(noon));
        assertNull(blobs.unnamed().getFirst().name());
        assertTrue(blobs.named("none").isEmpty());

        int[] mapped = {0};
        assertEquals(Optional.of("early"), blobs.firstName(rs -> { mapped[0]++; return rs.getString(1); }));
        assertEquals(1, mapped[0], "queryOne maps the first row only");
    }
}
