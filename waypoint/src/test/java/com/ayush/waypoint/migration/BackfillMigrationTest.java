package com.ayush.waypoint.migration;

import com.ayush.waypoint.utils.UrlShortUtil;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Upgrades a database that already holds links created under the old schema
 * (V1) and checks that every short URL already handed out keeps working.
 */
class BackfillMigrationTest {

    @Test
    void existingLinksKeepTheirCodesAndTheNewRulesApply() {
        try (PostgreSQLContainer postgres = new PostgreSQLContainer(DockerImageName.parse("postgres:16-alpine"))) {
            postgres.start();
            DriverManagerDataSource dataSource =
                    new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            UrlShortUtil util = new UrlShortUtil("legacy-salt");

            // 1. the database as it was before this change
            Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").target("1").load().migrate();
            JdbcTemplate jdbc = new JdbcTemplate(dataSource);
            jdbc.update("INSERT INTO short_url (id, count, created, url) VALUES (100050, 7, now(), 'https://a.example/1')");
            jdbc.update("INSERT INTO short_url (id, count, created, url) VALUES (100100, 0, now(), 'https://b.example/2')");

            // 2. upgrade
            Flyway.configure().dataSource(dataSource).locations("classpath:db/migration")
                    .javaMigrations(new V3__BackfillCodes(util)).load().migrate();

            // old codes are reproduced exactly, and nothing else about the rows changed
            List<Map<String, Object>> rows = jdbc.queryForList("SELECT id, code, count, url FROM short_url ORDER BY id");
            assertThat(rows).hasSize(2);
            assertThat(rows.get(0)).containsEntry("code", util.encode(100050L)).containsEntry("count", 7L)
                    .containsEntry("url", "https://a.example/1");
            assertThat(rows.get(1)).containsEntry("code", util.encode(100100L));

            // new rules: one URL may have many codes, but a code is unique and mandatory
            jdbc.update("INSERT INTO short_url (id, count, created_at, url, code) VALUES (1, 0, now(), 'https://a.example/1', 'second')");
            assertThatThrownBy(() -> jdbc.update(
                    "INSERT INTO short_url (id, count, created_at, url, code) VALUES (2, 0, now(), 'https://x.example', 'second')"))
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThatThrownBy(() -> jdbc.update(
                    "INSERT INTO short_url (id, count, created_at, url) VALUES (3, 0, now(), 'https://y.example')"))
                    .isInstanceOf(DataIntegrityViolationException.class);

            // ids now advance one at a time
            Long first = jdbc.queryForObject("SELECT nextval('seq')", Long.class);
            Long second = jdbc.queryForObject("SELECT nextval('seq')", Long.class);
            assertThat(second - first).isEqualTo(1L);
        }
    }
}
