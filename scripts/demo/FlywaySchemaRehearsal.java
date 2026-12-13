import com.fasterxml.jackson.databind.ObjectMapper;
import org.flywaydb.core.Flyway;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;

/** CLI only: migrate fresh schemas on the pinned dedicated server; no Spring runtime. */
public class FlywaySchemaRehearsal {
    public static void main(String[] args) throws Exception {
        Properties config = new Properties();
        try (var reader = Files.newBufferedReader(Path.of(args[0]))) {
            config.load(reader);
        }
        String baseUrl = "jdbc:mysql://127.0.0.1:13317/";
        String parameters = "?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC";
        String password = config.getProperty("password");
        Path root = Path.of(config.getProperty("repository"));
        Map<String, String> services = new LinkedHashMap<>();
        services.put("catalog_db", "Catalog-Service");
        services.put("customer_db", "Customer-Service");
        services.put("order_db", "Order-Service");
        services.put("inventory_db", "Inventory-Service");
        services.put("payment_db", "Payment-Service");
        services.put("recommend_app", "Recommendation-Service");
        Map<String, Object> results = new LinkedHashMap<>();
        try (Connection connection = DriverManager.getConnection(baseUrl + "mysql" + parameters, "root", password)) {
            for (var entry : services.entrySet()) {
                String database = entry.getKey();
                Map<String, Object> result = new LinkedHashMap<>();
                try {
                    verifyIdentity(connection, config);
                    try (var statement = connection.createStatement()) {
                        statement.executeUpdate("CREATE DATABASE IF NOT EXISTS " + database + " CHARACTER SET utf8mb4");
                        try (var tables = statement.executeQuery("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='" + database + "'")) {
                            tables.next();
                            if (tables.getInt(1) != 0) {
                                throw new IllegalStateException("Fresh empty schema required; never repair/retry failed history");
                            }
                        }
                    }
                    String relative = entry.getValue().equals("Recommendation-Service")
                            ? "flyway/sql" : "src/main/resources/db/migration";
                    Path migrations = root.resolve("services").resolve(entry.getValue()).resolve(relative);
                    verifyIdentity(connection, config);
                    Flyway flyway = Flyway.configure()
                            .dataSource(baseUrl + database + parameters, "root", password)
                            .locations("filesystem:" + migrations.toString().replace('\\', '/'))
                            .baselineOnMigrate(false).outOfOrder(false).cleanDisabled(true)
                            .validateOnMigrate(true).load();
                    var migration = flyway.migrate();
                    var validation = flyway.validateWithResult();
                    result.put("status", validation.validationSuccessful ? "MIGRATED_VALIDATED" : "VALIDATION_FAILED");
                    result.put("migrationsExecuted", migration.migrationsExecuted);
                    result.put("validated", validation.validationSuccessful);
                    result.put("migrationSource", migrations.toString());
                } catch (Exception exception) {
                    result.put("status", "BLOCKED_SOURCE_MIGRATION");
                    result.put("errorClass", exception.getClass().getSimpleName());
                    result.put("reason", exception.getMessage());
                    // Preserve any failed history unchanged. Continue independent schemas.
                }
                results.put(database, result);
            }
        }
        new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(Path.of(args[1]).toFile(), results);
        System.out.println("Fresh isolated schema attempts recorded; no repair/clean/baseline/out-of-order used.");
    }

    private static void verifyIdentity(Connection connection, Properties config) throws Exception {
        try (var statement = connection.createStatement();
             var row = statement.executeQuery("SELECT @@server_uuid,@@datadir,@@port")) {
            row.next();
            if (!row.getString(1).equals(config.getProperty("serverUuid"))
                    || row.getString(1).equals(config.getProperty("sharedUuid"))
                    || !Path.of(row.getString(2)).toRealPath().equals(Path.of(config.getProperty("datadir")).toRealPath())
                    || row.getInt(3) != 13317) {
                throw new IllegalStateException("Dedicated server identity mismatch");
            }
        }
    }
}
