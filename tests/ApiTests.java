import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.UUID;

/** End-to-end API tests. Run: java -cp "tests/classes:backend/classes:backend/lib/*" ApiTests [baseUrl] */
public class ApiTests {

    private static final String DEFAULT_BASE = "http://localhost:8080/api";
    private static int passed;
    private static int failed;

    static class Response {
        final int status;
        final String body;
        final String cors;

        Response(int status, String body, String cors) {
            this.status = status;
            this.body = body;
            this.cors = cors;
        }

        boolean has(String text) { return body != null && body.contains(text); }
    }

    public static void main(String[] args) throws Exception {
        String base = args.length > 0 ? args[0]
                : firstNonEmpty(System.getenv("MNP_TEST_BASE_URL"), DEFAULT_BASE);
        String adminUser = System.getenv("MNP_TEST_ADMIN_USER");
        String adminPass = System.getenv("MNP_TEST_ADMIN_PASS");
        if (adminUser == null || adminUser.isEmpty()) adminUser = "admin";
        if (adminPass == null || adminPass.isEmpty()) adminPass = "Admin@1234";

        System.out.println("Testing API at " + base);
        Response health = request(base, "/health", "GET", null, null, null);
        check("health endpoint returns ok", health.status == 200 && health.has("\"status\":\"ok\""));
        Response dbHealth = request(base, "/db-health", "GET", null, null, null);
        check("database health endpoint connects", dbHealth.status == 200 && dbHealth.has("connected"));

        Response preflight = request(base, "/port-request", "OPTIONS", null, "http://example.com", null);
        check("CORS preflight is allowed", preflight.status == 204 && preflight.cors != null);

        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String email = "qa+" + suffix + "@example.com";
        String password = "Test@1234";

        Response registered = request(base, "/register", "POST",
                json("fullName", "QA Tester", "email", email, "mobile", "0712345678", "password", password),
                null, null);
        check("new user registration", registered.status == 201 && registered.has("\"success\":true"));

        Response duplicate = request(base, "/register", "POST",
                json("fullName", "QA Tester", "email", email, "mobile", "0712345678", "password", password),
                null, null);
        check("duplicate email is rejected", duplicate.status == 409 && duplicate.has("already registered"));

        Response invalid = request(base, "/register", "POST",
                json("fullName", "Q", "email", "bad-email", "mobile", "123", "password", "weak"),
                null, null);
        check("invalid registration is rejected", invalid.status == 400);

        Response badLogin = request(base, "/login", "POST",
                json("email", email, "password", "Wrong@1234"), null, null);
        check("invalid login is rejected", badLogin.status == 401);

        Response login = request(base, "/login", "POST", json("email", email, "password", password), null, null);
        check("valid login issues token", login.status == 200 && login.has("\"token\""));
        String userToken = extract(login.body, "token");
        String userId = extract(login.body, "userId");

        Response unauth = request(base, "/port-request?userId=" + userId, "GET", null, null, null);
        check("request listing requires a token", unauth.status == 401);

        Response submitted = request(base, "/port-request", "POST",
                json("userId", userId, "mobile", "0712345678", "currentNetwork", "Network A",
                        "newNetwork", "Network B", "upc", "UPC123456", "notes", "QA request"),
                null, userToken);
        if (submitted.status != 201) System.out.println("DEBUG submit: " + submitted.status + " " + submitted.body);
        check("port request submission", submitted.status == 201 && submitted.has("requestId"));
        String requestId = extract(submitted.body, "requestId");

        Response duplicatePending = request(base, "/port-request", "POST",
                json("userId", userId, "mobile", "0712345678", "currentNetwork", "Network A",
                        "newNetwork", "Network B", "upc", "UPC123456"),
                null, userToken);
        check("duplicate pending request is rejected", duplicatePending.status == 409);

        Response listed = request(base, "/port-request?userId=" + userId, "GET", null, null, userToken);
        check("request tracking list includes new request", listed.status == 200 && listed.has(requestId));

        Response tracked = request(base, "/port-request?userId=" + userId + "&requestId=" + requestId,
                "GET", null, null, userToken);
        check("request tracking by ID", tracked.status == 200 && tracked.has("\"status\":\"Pending\""));

        Response edited = request(base, "/port-request?requestId=" + requestId + "&userId=" + userId,
                "PUT", json("newNetwork", "Network C", "notes", "Edited by QA"), null, userToken);
        check("pending request edit", edited.status == 200);
        Response afterEdit = request(base, "/port-request?userId=" + userId + "&requestId=" + requestId,
                "GET", null, null, userToken);
        check("edit is persisted", afterEdit.status == 200 && afterEdit.has("Network C"));

        Response adminBad = request(base, "/admin-login", "POST",
                json("username", adminUser, "password", "definitely-wrong"), null, null);
        check("invalid admin login is rejected", adminBad.status == 401);

        Response adminLogin = request(base, "/admin-login", "POST",
                json("username", adminUser, "password", adminPass), null, null);
        check("admin login issues token", adminLogin.status == 200 && adminLogin.has("adminToken"));
        String adminToken = extract(adminLogin.body, "adminToken");

        Response adminUnauth = request(base, "/admin-requests", "GET", null, null, null);
        check("admin listing requires a token", adminUnauth.status == 401);

        Response adminList = request(base, "/admin-requests?search=" + requestId, "GET", null, null, adminToken);
        check("admin request listing", adminList.status == 200 && adminList.has(requestId));

        Response approve = request(base, "/admin-update", "POST",
                json("requestId", requestId, "status", "Approved"), null, adminToken);
        check("admin approves request", approve.status == 200);

        Response illegal = request(base, "/admin-update", "POST",
                json("requestId", requestId, "status", "Approved"), null, adminToken);
        check("illegal status transition is rejected", illegal.status == 409);

        Response complete = request(base, "/admin-update", "POST",
                json("requestId", requestId, "status", "Completed"), null, adminToken);
        check("request completion", complete.status == 200);

        Response cancelCompleted = request(base, "/port-request?requestId=" + requestId + "&userId=" + userId,
                "DELETE", null, null, userToken);
        check("completed request cannot be cancelled", cancelCompleted.status == 409);

        Response history = request(base, "/admin-history?requestId=" + requestId, "GET", null, null, adminToken);
        check("status history is recorded", history.status == 200 && history.has("Approved") && history.has("Completed"));

        Response second = request(base, "/port-request", "POST",
                json("userId", userId, "mobile", "0799999999", "currentNetwork", "Network B",
                        "newNetwork", "Network C", "upc", "UPC654321"),
                null, userToken);
        String secondId = extract(second.body, "requestId");
        check("second request for cancellation", second.status == 201);

        Response cancel = request(base, "/port-request?requestId=" + secondId + "&userId=" + userId,
                "DELETE", null, null, userToken);
        check("user cancels pending request", cancel.status == 200);
        Response afterCancel = request(base, "/port-request?userId=" + userId + "&requestId=" + secondId,
                "GET", null, null, userToken);
        check("cancelled status is persisted", afterCancel.status == 200 && afterCancel.has("Cancelled"));

        Response third = request(base, "/port-request", "POST",
                json("userId", userId, "mobile", "0788888888", "currentNetwork", "Network C",
                        "newNetwork", "Network D", "upc", "UPC111111"),
                null, userToken);
        String thirdId = extract(third.body, "requestId");
        check("third request for rejection flow", third.status == 201);
        Response reject = request(base, "/admin-update", "POST",
                json("requestId", thirdId, "status", "Rejected"), null, adminToken);
        check("admin rejects request", reject.status == 200);
        Response reopen = request(base, "/admin-update", "POST",
                json("requestId", thirdId, "status", "Pending"), null, adminToken);
        check("rejected request can be reopened", reopen.status == 200);

        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement ps = connection.prepareStatement("SELECT status FROM mnp_requests WHERE request_id = ?")) {
            ps.setString(1, requestId);
            try (ResultSet rs = ps.executeQuery()) {
                check("database persistence verified directly", rs.next() && "Completed".equals(rs.getString(1)));
            }
        }

        System.out.println();
        System.out.println("RESULT: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    static Response request(String base, String path, String method, String body, String origin, String token)
            throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(base + path).openConnection();
        connection.setRequestMethod(method);
        connection.setRequestProperty("Accept", "application/json");
        if (origin != null) connection.setRequestProperty("Origin", origin);
        if (token != null && !token.isEmpty()) {
            connection.setRequestProperty(path.contains("admin") ? "X-Admin-Token" : "X-User-Token", token);
        }
        if (body != null) {
            connection.setRequestProperty("Content-Type", "application/json");
            connection.setDoOutput(true);
            try (OutputStream out = connection.getOutputStream()) {
                out.write(body.getBytes(StandardCharsets.UTF_8));
            }
        }
        int status = connection.getResponseCode();
        InputStream stream = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        if (stream != null) {
            byte[] chunk = new byte[4096];
            int read;
            while ((read = stream.read(chunk)) != -1) buffer.write(chunk, 0, read);
            stream.close();
        }
        return new Response(status, new String(buffer.toByteArray(), StandardCharsets.UTF_8),
                connection.getHeaderField("Access-Control-Allow-Origin"));
    }

    static String json(String... pairs) {
        StringBuilder sb = new StringBuilder("{");
        for (int i = 0; i < pairs.length; i += 2) {
            if (i > 0) sb.append(',');
            sb.append('"').append(pairs[i]).append("\":");
            String value = pairs[i + 1];
            if ("userId".equals(pairs[i]) && value.matches("-?[0-9]+")) sb.append(value);
            else sb.append('"').append(value.replace("\\", "\\\\").replace("\"", "\\\"")).append('"');
        }
        return sb.append('}').toString();
    }

    static String extract(String json, String key) {
        String needle = "\"" + key + "\":\"";
        int index = json.indexOf(needle);
        if (index >= 0) {
            int start = index + needle.length();
            int end = json.indexOf('"', start);
            return json.substring(start, end);
        }
        needle = "\"" + key + "\":";
        int start = json.indexOf(needle) + needle.length();
        int end = start;
        while (end < json.length() && Character.isDigit(json.charAt(end))) end++;
        return json.substring(start, end);
    }

    static String firstNonEmpty(String first, String fallback) {
        return first == null || first.trim().isEmpty() ? fallback : first.trim();
    }

    static void check(String name, boolean ok) {
        if (ok) {
            passed++;
            System.out.println("PASS  " + name);
        } else {
            failed++;
            System.out.println("FAIL  " + name);
        }
    }
}
