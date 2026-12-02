import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Map;

/** POST /login - verifies a password and issues a database-backed session token. */
public class LoginServlet {

    public static final HttpHandler HANDLER = new LoginHandler();
    public static final HttpHandler LOGOUT_HANDLER = new LogoutHandler();

    public static void main(String[] args) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(8082), 0);
        server.createContext("/login", HANDLER);
        server.createContext("/logout", LOGOUT_HANDLER);
        server.setExecutor(null);
        server.start();
        System.out.println("LoginServlet running on port 8082");
    }

    static class LoginHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            if (HttpUtil.handlePreflight(exchange)) return;
            if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
                HttpUtil.methodNotAllowed(exchange);
                return;
            }

            Map<String, Object> body;
            try {
                body = HttpUtil.readJson(exchange);
            } catch (IOException e) {
                HttpUtil.sendError(exchange, 400, "Malformed JSON body");
                return;
            }

            String email = Json.string(body, "email").toLowerCase();
            String password = Json.string(body, "password");
            if (email.isEmpty() || password.isEmpty()) {
                HttpUtil.sendError(exchange, 400, "Email and password are required");
                return;
            }
            if (!Validation.validEmail(email)) {
                HttpUtil.sendError(exchange, 400, "Invalid email format");
                return;
            }

            try (Connection connection = DatabaseConnection.getConnection()) {
                PreparedStatement ps = connection.prepareStatement(
                        "SELECT id, full_name, password FROM users WHERE email = ?");
                ps.setString(1, email);
                ResultSet rs = ps.executeQuery();
                if (!rs.next() || !PasswordUtil.matches(password, rs.getString("password"))) {
                    HttpUtil.sendError(exchange, 401, "Invalid email or password");
                    return;
                }

                int userId = rs.getInt("id");
                String name = rs.getString("full_name");
                if (!PasswordUtil.isHashed(rs.getString("password"))) {
                    try (PreparedStatement upgrade = connection.prepareStatement(
                            "UPDATE users SET password = ? WHERE id = ?")) {
                        upgrade.setString(1, PasswordUtil.hash(password));
                        upgrade.setInt(2, userId);
                        upgrade.executeUpdate();
                    } catch (SQLException ignored) {
                        // A legacy row is still usable; upgrade will be retried on next login.
                    }
                }

                String token = TokenService.issueUserToken(connection, userId);
                String data = "{" +
                        "\"userId\":" + userId +
                        ",\"fullName\":" + Json.str(name) +
                        ",\"token\":" + Json.str(token) +
                        ",\"expiresInSeconds\":7200}";
                String response = "{\"success\":true,\"message\":\"Login successful\","
                        + "\"userId\":" + userId + ",\"fullName\":" + Json.str(name)
                        + ",\"token\":" + Json.str(token) + ",\"data\":" + data + "}";
                HttpUtil.sendJson(exchange, 200, response);
            } catch (SQLException e) {
                System.err.println("[login] " + DatabaseConnection.safeMessage(e));
                HttpUtil.sendError(exchange, 500, "Database error");
            }
        }
    }

    static class LogoutHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            if (HttpUtil.handlePreflight(exchange)) return;
            if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
                HttpUtil.methodNotAllowed(exchange);
                return;
            }
            String token = HttpUtil.token(exchange, "X-User-Token");
            try (Connection connection = DatabaseConnection.getConnection()) {
                TokenService.revoke(connection, "user_sessions", token);
                HttpUtil.sendSuccess(exchange, 200, "Logged out", null);
            } catch (SQLException e) {
                HttpUtil.sendError(exchange, 500, "Database error");
            }
        }
    }
}
