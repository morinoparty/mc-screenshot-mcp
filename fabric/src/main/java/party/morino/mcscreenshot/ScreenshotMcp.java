package party.morino.mcscreenshot;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;
import net.fabricmc.api.ClientModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Minimal MCP server (Streamable HTTP transport, JSON responses only) on 127.0.0.1.
 * Reach it from another host through an SSH tunnel.
 */
public final class ScreenshotMcp implements ClientModInitializer {
    static final Logger LOG = LoggerFactory.getLogger("mc-screenshot-mcp");
    private static final String VERSION = readVersion();

    private static String readVersion() {
        try (var in = ScreenshotMcp.class.getResourceAsStream("/fabric.mod.json")) {
            return JsonParser.parseReader(new java.io.InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject().get("version").getAsString();
        } catch (IOException | RuntimeException e) {
            return "unknown";
        }
    }

    @Override
    public void onInitializeClient() {
        int port = Integer.getInteger("mcscreenshot.port", 25580);
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0);
            server.createContext("/mcp", ScreenshotMcp::handle);
            // one camera: tool calls run one at a time
            server.setExecutor(Executors.newSingleThreadExecutor(r -> new Thread(r, "mc-screenshot-mcp")));
            server.start();
            LOG.info("MCP endpoint: http://127.0.0.1:{}/mcp", port);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void handle(HttpExchange ex) throws IOException {
        try (ex) {
            // browsers always send Origin; MCP clients don't. Blocks DNS-rebinding / drive-by requests.
            if (ex.getRequestHeaders().containsKey("Origin")) {
                ex.sendResponseHeaders(403, -1);
                return;
            }
            if (!"POST".equals(ex.getRequestMethod())) {
                ex.sendResponseHeaders(405, -1);
                return;
            }
            JsonObject req;
            try {
                req = JsonParser.parseString(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
            } catch (RuntimeException e) {
                reply(ex, rpcError(null, -32700, "parse error"));
                return;
            }
            if (!req.has("id")) { // notification
                ex.sendResponseHeaders(202, -1);
                return;
            }
            JsonElement id = req.get("id");
            String method = req.has("method") ? req.get("method").getAsString() : "";
            JsonObject params = req.has("params") ? req.getAsJsonObject("params") : new JsonObject();
            JsonObject res = new JsonObject();
            res.addProperty("jsonrpc", "2.0");
            res.add("id", id);
            try {
                switch (method) {
                    case "initialize" -> res.add("result", initialize(params));
                    case "ping" -> res.add("result", new JsonObject());
                    case "tools/list" -> res.add("result", Tools.list());
                    case "tools/call" -> res.add("result", callTool(params));
                    default -> res = rpcError(id, -32601, "method not found: " + method);
                }
            } catch (RuntimeException e) {
                LOG.warn("{} failed", method, e);
                res = rpcError(id, -32603, e.toString());
            }
            reply(ex, res);
        }
    }

    private static JsonObject initialize(JsonObject params) {
        JsonObject result = new JsonObject();
        // shortcut: echoes the client's protocol version; we only use features common to all versions so far.
        result.addProperty("protocolVersion", params.has("protocolVersion") ? params.get("protocolVersion").getAsString() : "2025-06-18");
        JsonObject caps = new JsonObject();
        caps.add("tools", new JsonObject());
        result.add("capabilities", caps);
        JsonObject info = new JsonObject();
        info.addProperty("name", "mc-screenshot-mcp");
        info.addProperty("version", VERSION);
        result.add("serverInfo", info);
        return result;
    }

    private static JsonObject callTool(JsonObject params) {
        String name = params.get("name").getAsString();
        JsonObject args = params.has("arguments") ? params.getAsJsonObject("arguments") : new JsonObject();
        try {
            return Tools.call(name, args);
        } catch (Exception e) {
            LOG.warn("tool {} failed", name, e);
            JsonObject result = Tools.text(e.getClass().getSimpleName() + ": " + e.getMessage());
            result.addProperty("isError", true);
            return result;
        }
    }

    private static JsonObject rpcError(JsonElement id, int code, String message) {
        JsonObject err = new JsonObject();
        err.addProperty("code", code);
        err.addProperty("message", message);
        JsonObject res = new JsonObject();
        res.addProperty("jsonrpc", "2.0");
        res.add("id", id);
        res.add("error", err);
        return res;
    }

    private static void reply(HttpExchange ex, JsonObject body) throws IOException {
        byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json");
        ex.sendResponseHeaders(200, bytes.length);
        ex.getResponseBody().write(bytes);
    }
}
