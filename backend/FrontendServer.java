import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.net.InetSocketAddress;
import java.nio.file.*;

/**
 * MNP Management System - static frontend server (no dependencies).
 * Serves the project root (index.html, css/, js/, admin/) on port 8000.
 * Usage (run from backend/): java FrontendServer [port] [webroot]
 */
public class FrontendServer {

    public static void main(String[] args) throws Exception {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 8000;
        String rootArg = args.length > 1 ? args[1] : "..";
        final Path webroot = new File(rootArg).getCanonicalFile().toPath();
        System.out.println("FrontendServer serving " + webroot + " on port " + port);

        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
        server.createContext("/", exchange -> {
            try {
                String rawPath = exchange.getRequestURI().getPath();
                if (rawPath.equals("/")) rawPath = "/index.html";
                Path file = webroot.resolve(rawPath.substring(1)).normalize();
                if (!file.startsWith(webroot) || !Files.isRegularFile(file)) {
                    // SPA-friendly 404 page if present, else plain 404
                    Path notFound = webroot.resolve("404.html");
                    byte[] body = Files.isRegularFile(notFound)
                        ? Files.readAllBytes(notFound)
                        : "<h1>404 Not Found</h1>".getBytes("UTF-8");
                    int code = Files.isRegularFile(notFound) ? 404 : 404;
                    exchange.getResponseHeaders().set("Content-Type", "text/html; charset=UTF-8");
                    exchange.sendResponseHeaders(code, body.length);
                    try (OutputStream os = exchange.getResponseBody()) { os.write(body); }
                    return;
                }
                byte[] body = Files.readAllBytes(file);
                exchange.getResponseHeaders().set("Content-Type", contentType(file.toString()));
                exchange.getResponseHeaders().set("Cache-Control", "no-cache");
                exchange.sendResponseHeaders(200, body.length);
                try (OutputStream os = exchange.getResponseBody()) { os.write(body); }
            } catch (Exception e) {
                try {
                    byte[] body = ("Server error: " + e.getMessage()).getBytes("UTF-8");
                    exchange.sendResponseHeaders(500, body.length);
                    try (OutputStream os = exchange.getResponseBody()) { os.write(body); }
                } catch (Exception ignored) {}
            }
        });
        server.setExecutor(null);
        server.start();
        System.out.println("Open http://localhost:" + port + "/index.html");
    }

    static String contentType(String name) {
        if (name.endsWith(".html")) return "text/html; charset=UTF-8";
        if (name.endsWith(".css"))  return "text/css; charset=UTF-8";
        if (name.endsWith(".js"))   return "application/javascript; charset=UTF-8";
        if (name.endsWith(".json")) return "application/json; charset=UTF-8";
        if (name.endsWith(".png"))  return "image/png";
        if (name.endsWith(".svg"))  return "image/svg+xml";
        if (name.endsWith(".ico"))  return "image/x-icon";
        return "application/octet-stream";
    }
}
