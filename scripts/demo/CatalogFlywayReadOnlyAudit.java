import com.fasterxml.jackson.databind.ObjectMapper;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.datasource.AbstractDataSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

/** Shared audit: info/validate only; no Spring application or migration execution. */
public class CatalogFlywayReadOnlyAudit {
    public static void main(String[] args) throws Exception {
        Path root = Path.of(args[0]);
        String service = args.length > 2 ? args[2] : "Catalog";
        Map<String, String> databases = Map.of("Catalog", "catalog_db", "Customer", "customer_db",
                "Order", "order_db", "Inventory", "inventory_db", "Payment", "payment_db",
                "Recommendation", "recommend_app");
        String database = databases.get(service);
        if (database == null) {
            throw new IllegalArgumentException("Unsupported owning service");
        }
        String envFile = service.equals("Recommendation") ? "recommend.env" : service.toLowerCase() + ".env";
        Map<String, String> env = new LinkedHashMap<>();
        for (String raw : Files.readAllLines(root.resolve("services/" + service + "-Service/" + envFile))) {
            String line = raw.strip();
            if (!line.startsWith("#") && line.contains("=")) {
                int split = line.indexOf('=');
                env.put(line.substring(0, split).strip(), line.substring(split + 1).strip().replaceAll("^[\"']|[\"']$", ""));
            }
        }
        boolean pythonService = service.equals("Recommendation");
        String url = pythonService ? "jdbc:mysql://" + env.get("MYSQL_HOST") + ":"
                + env.getOrDefault("MYSQL_PORT", "3306") + "/" + env.get("MYSQL_DATABASE")
                + "?useSSL=false&allowPublicKeyRetrieval=true" : env.get("SPRING_DATASOURCE_URL");
        if (!url.startsWith("jdbc:mysql://100.99.2.30:3306/" + database)) {
            throw new IllegalStateException("Refuse changed shared audit target");
        }
        var source = new AbstractDataSource() {
            @Override
            public Connection getConnection() throws SQLException {
                Connection connection = DriverManager.getConnection(url,
                        env.get(pythonService ? "MYSQL_USER" : "SPRING_DATASOURCE_USERNAME"),
                        env.get(pythonService ? "MYSQL_PASSWORD" : "SPRING_DATASOURCE_PASSWORD"));
                try (var statement = connection.createStatement()) {
                    statement.execute("SET SESSION TRANSACTION READ ONLY");
                    statement.execute("SET SESSION MAX_EXECUTION_TIME=15000");
                    try (var row = statement.executeQuery("SELECT @@server_uuid,@@session.transaction_read_only,DATABASE()")) {
                        row.next();
                        if (!row.getString(1).equals("a5116344-6161-11f1-b832-aac623966e32")
                                || row.getInt(2) != 1 || !row.getString(3).equals(database)) {
                            connection.close();
                            throw new SQLException("Shared identity/read-only mismatch");
                        }
                    }
                }
                return connection;
            }

            @Override
            public Connection getConnection(String username, String password) throws SQLException {
                throw new SQLException("Alternate credentials are forbidden for this audit");
            }
        };
        Flyway flyway = Flyway.configure().dataSource(source)
                .locations("filesystem:" + root.resolve("services/" + service + "-Service/"
                        + (pythonService ? "flyway/sql" : "src/main/resources/db/migration")).toString().replace('\\', '/'))
                .outOfOrder(false).cleanDisabled(true).baselineOnMigrate(false).validateOnMigrate(true).load();
        var migrationStates = new ArrayList<Map<String, Object>>();
        for (var info : flyway.info().all()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("version", info.getVersion() == null ? null : info.getVersion().toString());
            row.put("state", info.getState().toString());
            row.put("script", info.getScript());
            row.put("checksum", info.getChecksum());
            migrationStates.add(row);
        }
        var validation = flyway.validateWithResult();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("mode", "SESSION_READ_ONLY_INFO_VALIDATE_ONLY");
        result.put("service", service);
        result.put("applicationStarted", false);
        result.put("migrateRepairCleanCalled", false);
        result.put("validationSuccessful", validation.validationSuccessful);
        result.put("invalidMigrations", validation.invalidMigrations);
        result.put("migrationStates", migrationStates);
        new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(Path.of(args[1]).toFile(), result);
        System.out.println("Read-only Flyway validationSuccessful=" + validation.validationSuccessful);
    }
}
