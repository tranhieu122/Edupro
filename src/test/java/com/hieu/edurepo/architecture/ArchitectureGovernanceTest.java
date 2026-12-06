package com.hieu.edurepo.architecture;

import org.junit.jupiter.api.Test;
import org.springframework.security.access.prepost.PreAuthorize;

import java.io.IOException;
import java.nio.file.*;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Phase 20 — Modular Monolith Architecture Governance & Security Invariants Test.
 * Runs completely offline without extra dependencies.
 */
class ArchitectureGovernanceTest {

    private static final Path JAVA_SRC = Path.of("src/main/java/com/hieu/edurepo");

    @Test
    void allAdminControllersMustDeclareAdminPreAuthorize() throws IOException {
        Path adminDir = JAVA_SRC.resolve("controller/admin");
        assertTrue(Files.isDirectory(adminDir));

        List<String> violations = new ArrayList<>();
        try (Stream<Path> files = Files.list(adminDir)) {
            for (Path p : files.filter(f -> f.toString().endsWith("Controller.java")).toList()) {
                String content = Files.readString(p);
                if (!content.contains("PreAuthorize(\"hasRole('ADMIN')\")")) {
                    violations.add(p.getFileName().toString());
                }
            }
        }
        assertTrue(violations.isEmpty(), "Admin controllers missing class-level @PreAuthorize(\"hasRole('ADMIN')\"): " + violations);
    }

    @Test
    void controllersMustNotImportEntityManagerDirectly() throws IOException {
        List<String> violations = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(JAVA_SRC)) {
            for (Path p : walk.filter(f -> f.toString().endsWith("Controller.java")).toList()) {
                String content = Files.readString(p);
                if (content.contains("jakarta.persistence.EntityManager")) {
                    violations.add(JAVA_SRC.relativize(p).toString());
                }
            }
        }
        assertTrue(violations.isEmpty(), "Controllers must go through services/repositories, not raw EntityManager: " + violations);
    }

    @Test
    void domainModulesMustNotDependOnAdminControllers() throws IOException {
        List<String> domainDirs = List.of("governance", "recommendation", "moderation", "observability");
        List<String> violations = new ArrayList<>();
        for (String dir : domainDirs) {
            Path root = JAVA_SRC.resolve(dir);
            if (!Files.isDirectory(root)) continue;
            try (Stream<Path> walk = Files.walk(root)) {
                for (Path p : walk.filter(f -> f.toString().endsWith(".java")).toList()) {
                    String content = Files.readString(p);
                    if (content.contains("com.hieu.edurepo.controller.admin.")) {
                        violations.add(JAVA_SRC.relativize(p).toString());
                    }
                }
            }
        }
        assertTrue(violations.isEmpty(), "Domain modules must not import admin controllers: " + violations);
    }

    @Test
    void productionConfigEnforcesSafetyInvariantsAndV57MigrationExists() throws IOException {
        String prodProps = Files.readString(Path.of("src/main/resources/application-prod.properties"));
        assertTrue(prodProps.contains("app.seed.sample-data=false"), "Prod must force sample-data=false");
        assertTrue(prodProps.contains("server.servlet.session.cookie.secure=true"), "Prod must force secure session cookie");
        assertTrue(prodProps.contains("server.servlet.session.cookie.http-only=true"), "Prod must force HttpOnly cookie");

        Path v57 = Path.of("src/main/resources/db/migration/V57__edurepo_v2_memory_v4_governance.sql");
        assertTrue(Files.exists(v57), "V57 Flyway migration must exist");
        String sql = Files.readString(v57);
        assertTrue(sql.contains("memory_layer"));
        assertTrue(sql.contains("importance_score"));
        assertTrue(sql.contains("conversation_history_enabled"));
    }
}
