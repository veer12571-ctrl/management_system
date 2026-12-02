import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.Map;

/** POST /register - creates a customer account with a salted PBKDF2 password hash. */
public class RegisterServlet {

    public static final HttpHandler HANDLER = new RegisterHandler();

    public static void main(String[] args) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(8081), 0);
        server.createContext("/register", HANDLER);
        server.setExecutor(null);
        server.start();
        System.out.println("RegisterServlet running on port 8081");
    }

    static class RegisterHandler implements HttpHandler {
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

            String fullName = Json.string(body, "fullName");
            String email = Json.string(body, "email").toLowerCase();
            String mobile = Json.string(body, "mobile");
            String password = Json.string(body, "password");

            if (fullName.isEmpty() || email.isEmpty() || mobile.isEmpty() || password.isEmpty()) {
                HttpUtil.sendError(exchange, 400, "All fields are required");
                return;
            }
            if (!Validation.validName(fullName)) {
                HttpUtil.sendError(exchange, 400, "Full name must be 2-100 characters");
                return;
            }
            if (!Validation.validEmail(email)) {
                HttpUtil.sendError(exchange, 400, "Invalid email format");
                return;
            }
            if (!Validation.validMobile(mobile)) {
                HttpUtil.sendError(exchange, 400, "Invalid mobile number (10-15 digits required)");
                return;
            }
            if (!Validation.validPassword(password)) {
                HttpUtil.sendError(exchange, 400, "Password must be 8-128 characters");
                return;
            }

            String sql = "INSERT INTO users (full_name, email, mobile, password) VALUES (?, ?, ?, ?)";
            try (Connection connection = DatabaseConnection.getConnection();
                 PreparedStatement ps = connection.prepareStatement(sql)) {
                ps.setString(1, fullName);
                ps.setString(2, email);
                ps.setString(3, mobile);
                ps.setString(4, PasswordUtil.hash(password));
                ps.executeUpdate();
                HttpUtil.sendSuccess(exchange, 201, "Registration successful. Please login.",
                        "{\"email\":" + Json.str(email) + "}");
            } catch (SQLException e) {
                String state = e.getSQLState() == null ? "" : e.getSQLState();
                if (state.startsWith("23")) {
                    HttpUtil.sendError(exchange, 409, "Email already registered");
                } else {
                    System.err.println("[register] " + DatabaseConnection.safeMessage(e));
                    HttpUtil.sendError(exchange, 500, "Database error");
                }
            }
        }
    }
}
