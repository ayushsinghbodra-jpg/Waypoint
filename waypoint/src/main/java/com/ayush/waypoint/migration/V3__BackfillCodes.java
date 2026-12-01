package com.ayush.waypoint.migration;

import com.ayush.waypoint.utils.UrlShortUtil;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/**
 * Gives every pre-existing link a stored {@code code}, computed exactly the way
 * the old code derived it (Hashids of the id), so every short URL already handed
 * out keeps working. Afterwards {@code code} is mandatory and unique, and the
 * salt is no longer needed to resolve links.
 */
@Component
public class V3__BackfillCodes extends BaseJavaMigration {

    private static final int BATCH = 1000;

    private final UrlShortUtil urlShortUtil;

    public V3__BackfillCodes(UrlShortUtil urlShortUtil) {
        this.urlShortUtil = urlShortUtil;
    }

    @Override
    public void migrate(Context context) throws Exception {
        Connection connection = context.getConnection();

        List<Long> ids = new ArrayList<>();
        try (Statement select = connection.createStatement();
             ResultSet rs = select.executeQuery("SELECT id FROM short_url WHERE code IS NULL")) {
            while (rs.next()) {
                ids.add(rs.getLong(1));
            }
        }

        try (PreparedStatement update = connection.prepareStatement("UPDATE short_url SET code = ? WHERE id = ?")) {
            int pending = 0;
            for (Long id : ids) {
                update.setString(1, urlShortUtil.encode(id));
                update.setLong(2, id);
                update.addBatch();
                if (++pending == BATCH) {
                    update.executeBatch();
                    pending = 0;
                }
            }
            if (pending > 0) {
                update.executeBatch();
            }
        }

        try (Statement alter = connection.createStatement()) {
            alter.execute("ALTER TABLE short_url ALTER COLUMN code SET NOT NULL");
            alter.execute("ALTER TABLE short_url ADD CONSTRAINT short_url_code_key UNIQUE (code)");
        }
    }
}
