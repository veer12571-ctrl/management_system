import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Staff endpoints: login, request listing, status changes and request history. */
public class AdminServlet {

    public static final HttpHandler LOGIN_HANDLER = new AdminLoginHandler();
    public static final HttpHandler LOGOUT_HANDLER = new AdminLogoutHandler();
    public static final HttpHandler LIST_HANDLER = new AdminListHandler();
    public static final HttpHandler UPDATE_HANDLER = new AdminUpdateHandler();
    public static final HttpHandler HISTORY_HANDLER = new AdminHistoryHandler();

    private static final Set<String> VALID_STATUSES = new HashSet<>(
            Arrays.asList("Pending", "Approved", "Rejected", "Completed", "Cancelled"));

    public static void main(String[] args) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(8084), 0);
        server.createContext("/admin-login", LOGIN_HANDLER);
        server.createContext("/admin-logout", LOGOUT_HANDLER);
        server.createContext("/admin-requests", LIST_HANDLER);
        server.createContext("/admin-update", UPDATE_HANDLER);
        server.createContext("/admin-history", HISTORY_HANDLER);
        server.setExecutor(null);
        server.start();
        System.out.println("AdminServlet running on port 8084");
    }

    /** Allowed state transitions; prevents e.g. Completed -> Pending or re-approving a rejected request. */
    static boolean canTransition(String from, String to) {
        if (from == null || to == null) return false;
        switch (from) {
            case "Pending": return "Approved".equals(to) || "Rejected".equals(to);
            case "Approved": return "Completed".equals(to);
            case "Rejected": return "Pending".equals(to);
            default: return false;
        }
    }

    private static String authorize(HttpExchange exchange, Connection connection) throws SQLException, IOException {
        String admin = TokenService.authenticatedAdmin(connection, HttpUtil.token(exchange, "X-Admin-Token"));
        if (admin == null) {
            HttpUtil.sendError(exchange, 401, "Admin login required");
            return null;
        }
        return admin;
    }

    static class AdminLoginHandler implements HttpHandler {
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
            String username = Json.string(body, "username");
            String password = Json.string(body, "password");
            if (username.isEmpty() || password.isEmpty()) {
                HttpUtil.sendError(exchange, 400, "Username and password are required");
                return;
            }
            if (!Validation.validUsername(username)) {
                HttpUtil.sendError(exchange, 401, "Invalid admin credentials");
                return;
            }

            try (Connection connection = DatabaseConnection.getConnection()) {
                PreparedStatement ps = connection.prepareStatement(
                        "SELECT full_name, password FROM admin WHERE username = ?");
                ps.setString(1, username);
                ResultSet rs = ps.executeQuery();
                if (!rs.next() || !PasswordUtil.matches(password, rs.getString("password"))) {
                    HttpUtil.sendError(exchange, 401, "Invalid admin credentials");
                    return;
                }
                String name = rs.getString("full_name");
                if (!PasswordUtil.isHashed(rs.getString("password"))) {
                    try (PreparedStatement upgrade = connection.prepareStatement(
                            "UPDATE admin SET password = ? WHERE username = ?")) {
                        upgrade.setString(1, PasswordUtil.hash(password));
                        upgrade.setString(2, username);
                        upgrade.executeUpdate();
                    } catch (SQLException ignored) {
                        // Retry on next successful login.
                    }
                }
                String token = TokenService.issueAdminToken(connection, username);
                String response = "{\"success\":true,\"message\":\"Admin login successful\","
                        + "\"fullName\":" + Json.str(name) + ",\"adminToken\":" + Json.str(token)
                        + ",\"data\":{\"fullName\":" + Json.str(name) + ",\"adminToken\":" + Json.str(token)
                        + ",\"expiresInSeconds\":43200}}";
                HttpUtil.sendJson(exchange, 200, response);
            } catch (SQLException e) {
                System.err.println("[admin-login] " + DatabaseConnection.safeMessage(e));
                HttpUtil.sendError(exchange, 500, "Database error");
            }
        }
    }

    static class AdminLogoutHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            if (HttpUtil.handlePreflight(exchange)) return;
            if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
                HttpUtil.methodNotAllowed(exchange);
                return;
            }
            try (Connection connection = DatabaseConnection.getConnection()) {
                TokenService.revoke(connection, "admin_sessions", HttpUtil.token(exchange, "X-Admin-Token"));
                HttpUtil.sendSuccess(exchange, 200, "Logged out", null);
            } catch (SQLException e) {
                HttpUtil.sendError(exchange, 500, "Database error");
            }
        }
    }

    static class AdminListHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            if (HttpUtil.handlePreflight(exchange)) return;
            if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
                HttpUtil.methodNotAllowed(exchange);
                return;
            }
            Map<String, String> params = HttpUtil.query(exchange);
            try (Connection connection = DatabaseConnection.getConnection()) {
                if (authorize(exchange, connection) == null) return;

                String status = params.get("status");
                String search = params.get("search");
                int limit = boundedInt(params.get("limit"), 200, 1, 500);
                int offset = boundedInt(params.get("offset"), 0, 0, 1000000);

                StringBuilder sql = new StringBuilder(
                        "SELECT r.request_id, r.user_id, u.full_name AS user_name, r.mobile, "
                                + "r.current_network, r.new_network, r.upc_code, r.notes, r.status, "
                                + "r.submitted_at, r.updated_at FROM mnp_requests r "
                                + "LEFT JOIN users u ON r.user_id = u.id");
                List<String> conditions = new ArrayList<>();
                List<String> values = new ArrayList<>();
                if (status != null && VALID_STATUSES.contains(status)) {
                    conditions.add("r.status = ?");
                    values.add(status);
                } else if (status != null && !status.isEmpty() && !"All".equals(status)) {
                    HttpUtil.sendError(exchange, 400, "Invalid status filter");
                    return;
                }
                if (search != null && !search.trim().isEmpty()) {
                    conditions.add("(r.request_id LIKE ? ESCAPE '\\\\' OR r.mobile LIKE ? ESCAPE '\\\\' "
                            + "OR u.full_name LIKE ? ESCAPE '\\\\' OR r.upc_code LIKE ? ESCAPE '\\\\')");
                    String like = "%" + escapeLike(search.trim()) + "%";
                    values.add(like);
                    values.add(like);
                    values.add(like);
                    values.add(like);
                }
                if (!conditions.isEmpty()) sql.append(" WHERE ").append(String.join(" AND ", conditions));
                sql.append(" ORDER BY r.submitted_at DESC LIMIT ? OFFSET ?");

                try (PreparedStatement ps = connection.prepareStatement(sql.toString())) {
                    int index = 1;
                    for (String value : values) ps.setString(index++, value);
                    ps.setInt(index++, limit);
                    ps.setInt(index, offset);
                    try (ResultSet rs = ps.executeQuery()) {
                        StringBuilder rows = new StringBuilder("[");
                        boolean first = true;
                        while (rs.next()) {
                            if (!first) rows.append(',');
                            rows.append(rowToJson(rs));
                            first = false;
                        }
                        rows.append(']');
                        HttpUtil.sendSuccess(exchange, 200, "Requests loaded", rows.toString());
                    }
                }
            } catch (SQLException e) {
                System.err.println("[admin-list] " + DatabaseConnection.safeMessage(e));
                HttpUtil.sendError(exchange, 500, "Database error");
            }
        }
    }

    static class AdminUpdateHandler implements HttpHandler {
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
            String requestId = Json.string(body, "requestId");
            String status = Json.string(body, "status");
            if (requestId.isEmpty() || status.isEmpty()) {
                HttpUtil.sendError(exchange, 400, "requestId and status are required");
                return;
            }
            if (!VALID_STATUSES.contains(status)) {
                HttpUtil.sendError(exchange, 400,
                        "Invalid status. Use Pending/Approved/Rejected/Completed/Cancelled");
                return;
            }

            try (Connection connection = DatabaseConnection.getConnection()) {
                String admin = authorize(exchange, connection);
                if (admin == null) return;
                connection.setAutoCommit(false);
                try {
                    String current;
                    try (PreparedStatement check = connection.prepareStatement(
                            "SELECT status FROM mnp_requests WHERE request_id = ? FOR UPDATE")) {
                        check.setString(1, requestId);
                        try (ResultSet rs = check.executeQuery()) {
                            if (!rs.next()) {
                                connection.rollback();
                                HttpUtil.sendError(exchange, 404, "Request ID not found");
                                return;
                            }
                            current = rs.getString("status");
                        }
                    }
                    if (!canTransition(current, status)) {
                        connection.rollback();
                        HttpUtil.sendError(exchange, 409,
                                "Cannot change status from " + current + " to " + status);
                        return;
                    }
                    try (PreparedStatement update = connection.prepareStatement(
                            "UPDATE mnp_requests SET status = ?, updated_at = NOW() WHERE request_id = ?")) {
                        update.setString(1, status);
                        update.setString(2, requestId);
                        update.executeUpdate();
                    }
                    PortRequestServlet.insertHistory(connection, requestId, status, "admin:" + admin,
                            "Status changed by " + admin);
                    connection.commit();
                    HttpUtil.sendSuccess(exchange, 200, "Status updated to " + status,
                            "{\"requestId\":" + Json.str(requestId) + ",\"status\":" + Json.str(status) + "}");
                } catch (SQLException e) {
                    connection.rollback();
                    throw e;
                } finally {
                    connection.setAutoCommit(true);
                }
            } catch (SQLException e) {
                System.err.println("[admin-update] " + DatabaseConnection.safeMessage(e));
                HttpUtil.sendError(exchange, 500, "Database error");
            }
        }
    }

    static class AdminHistoryHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            if (HttpUtil.handlePreflight(exchange)) return;
            if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
                HttpUtil.methodNotAllowed(exchange);
                return;
            }
            String requestId = HttpUtil.query(exchange).getOrDefault("requestId", "");
            if (!Validation.validRequestId(requestId)) {
                HttpUtil.sendError(exchange, 400, "Valid ?requestId= is required");
                return;
            }
            try (Connection connection = DatabaseConnection.getConnection()) {
                if (authorize(exchange, connection) == null) return;
                try (PreparedStatement ps = connection.prepareStatement(
                        "SELECT status, changed_by, note, changed_at FROM request_history "
                                + "WHERE request_id = ? ORDER BY changed_at, id")) {
                    ps.setString(1, requestId);
                    try (ResultSet rs = ps.executeQuery()) {
                        StringBuilder rows = new StringBuilder("[");
                        boolean first = true;
                        while (rs.next()) {
                            if (!first) rows.append(',');
                            Timestamp when = rs.getTimestamp("changed_at");
                            rows.append('{')
                                    .append("\"status\":").append(Json.str(rs.getString("status")))
                                    .append(",\"changedBy\":").append(Json.str(rs.getString("changed_by")))
                                    .append(",\"note\":").append(Json.str(rs.getString("note")))
                                    .append(",\"changedAt\":").append(Json.str(when == null ? "" : when.toString()))
                                    .append('}');
                            first = false;
                        }
                        HttpUtil.sendSuccess(exchange, 200, "History loaded", rows.append(']').toString());
                    }
                }
            } catch (SQLException e) {
                System.err.println("[admin-history] " + DatabaseConnection.safeMessage(e));
                HttpUtil.sendError(exchange, 500, "Database error");
            }
        }
    }

    static String rowToJson(ResultSet rs) throws SQLException {
        Timestamp submitted = rs.getTimestamp("submitted_at");
        Timestamp updated = rs.getTimestamp("updated_at");
        String notes = rs.getString("notes");
        String user = rs.getString("user_name");
        return "{" +
                "\"requestId\":" + Json.str(rs.getString("request_id")) +
                ",\"userId\":" + rs.getInt("user_id") +
                ",\"userName\":" + Json.str(user == null ? "" : user) +
                ",\"mobile\":" + Json.str(rs.getString("mobile")) +
                ",\"currentNetwork\":" + Json.str(rs.getString("current_network")) +
                ",\"newNetwork\":" + Json.str(rs.getString("new_network")) +
                ",\"upc\":" + Json.str(rs.getString("upc_code")) +
                ",\"upcCode\":" + Json.str(rs.getString("upc_code")) +
                ",\"notes\":" + Json.str(notes == null ? "" : notes) +
                ",\"status\":" + Json.str(rs.getString("status")) +
                ",\"submittedAt\":" + Json.str(submitted == null ? "" : submitted.toString()) +
                ",\"updatedAt\":" + Json.str(updated == null ? "" : updated.toString()) +
                "}";
    }

    private static String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static int boundedInt(String raw, int fallback, int min, int max) {
        try {
            int value = Integer.parseInt(raw);
            return Math.max(min, Math.min(value, max));
        } catch (Exception e) {
            return fallback;
        }
    }
}
