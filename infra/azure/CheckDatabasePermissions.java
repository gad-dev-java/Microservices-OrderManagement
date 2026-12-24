import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/** Read-only check using the application's own credentials, never admin credentials. */
public class CheckDatabasePermissions {
    public static void main(String[] args) {
        if (args.length != 2 || System.getenv("ORDERMANAGEMENT_CHECK_DB_PASSWORD") == null) {
            System.err.println("Expected JDBC URL, application user and password environment variable.");
            System.exit(2);
        }
        DriverManager.setLoginTimeout(20);
        String sql = "SELECT current_database(), current_user, "
                + "has_database_privilege(current_user, current_database(), 'CONNECT'), "
                + "has_schema_privilege(current_user, 'public', 'USAGE'), "
                + "has_schema_privilege(current_user, 'public', 'CREATE'), "
                + "(SELECT ssl FROM pg_stat_ssl WHERE pid = pg_backend_pid())";
        try (Connection c = DriverManager.getConnection(args[0], args[1],
                System.getenv("ORDERMANAGEMENT_CHECK_DB_PASSWORD"));
             Statement statement = c.createStatement()) {
            statement.setQueryTimeout(20);
            try (ResultSet result = statement.executeQuery(sql)) {
                result.next();
                // Names come from the connection; escape them before emitting JSON.
                System.out.printf("{\"database\":\"%s\",\"user\":\"%s\","
                                + "\"connect\":%s,\"usage\":%s,\"create\":%s,\"tls\":%s}%n",
                        json(result.getString(1)), json(result.getString(2)),
                        result.getBoolean(3), result.getBoolean(4), result.getBoolean(5), result.getBoolean(6));
            }
        } catch (SQLException exception) {
            // Do not print connection properties, password or server error text.
            System.err.println("Database permission check failed. SQLState=" + exception.getSQLState());
            System.exit(2);
        }
    }

    private static String json(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r");
    }
}
