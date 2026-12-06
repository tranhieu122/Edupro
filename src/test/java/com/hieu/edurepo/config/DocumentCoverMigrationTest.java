package com.hieu.edurepo.config;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;

import static org.junit.jupiter.api.Assertions.*;

class DocumentCoverMigrationTest {
    @Test
    void addsNullableManualKeyWithoutChangingExistingDocument() throws Exception {
        try (var connection = DriverManager.getConnection("jdbc:h2:mem:covermigration;MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
             var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE documents (id BIGINT PRIMARY KEY, title VARCHAR(255) NOT NULL)");
            statement.execute("INSERT INTO documents (id, title) VALUES (7, 'Existing PDF')");
            String migration = Files.readString(Path.of("src/main/resources/db/migration/V39__document_manual_cover.sql"));
            statement.execute(migration.trim());
            try (var rows = statement.executeQuery("SELECT title, manual_cover_key FROM documents WHERE id = 7")) {
                assertTrue(rows.next());
                assertEquals("Existing PDF", rows.getString(1));
                assertNull(rows.getString(2));
            }
        }
    }
}
