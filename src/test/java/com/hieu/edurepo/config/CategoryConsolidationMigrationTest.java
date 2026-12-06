package com.hieu.edurepo.config;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CategoryConsolidationMigrationTest {
    @Test
    void movesDocumentsIntoSharedCategoriesAndKeepsUnrelatedCategories() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:category-merge-" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("create table categories(id bigint primary key auto_increment, name varchar(150) unique, description varchar(255), active boolean)");
        jdbc.execute("create table documents(id bigint primary key, category_id bigint)");
        String[] names = {"Công Nghệ Phần Mềm", "Hệ Thống Thông Tin", "Kiểm thử phần mềm",
                "Khoa học máy tính", "Ngôn ngữ Anh", "Trí Tuệ Nhân Tạo Doanh Nghiệp", "Trí tuệ nhân tạo"};
        for (int i = 0; i < names.length; i++) {
            jdbc.update("insert into categories(id,name,active) values (?,?,true)", i + 1, names[i]);
            jdbc.update("insert into documents(id,category_id) values (?,?)", i + 1, i + 1);
        }

        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V38__consolidate_academic_categories.sql"))
                .execute(dataSource);

        for (long documentId : new long[]{1, 2, 3}) {
            assertEquals("Công nghệ thông tin", jdbc.queryForObject("""
                    select c.name from documents d join categories c on c.id=d.category_id where d.id=?
                    """, String.class, documentId));
        }
        assertEquals("Trí tuệ nhân tạo", jdbc.queryForObject("""
                select c.name from documents d join categories c on c.id=d.category_id where d.id=6
                """, String.class));
        assertEquals("Khoa học máy tính", jdbc.queryForObject("""
                select c.name from documents d join categories c on c.id=d.category_id where d.id=4
                """, String.class));
        assertEquals("Ngôn ngữ Anh", jdbc.queryForObject("""
                select c.name from documents d join categories c on c.id=d.category_id where d.id=5
                """, String.class));
        assertEquals(4L, jdbc.queryForObject("select count(*) from categories where active=true", Long.class));
        assertEquals(4L, jdbc.queryForObject("select count(*) from categories", Long.class));
    }
}
