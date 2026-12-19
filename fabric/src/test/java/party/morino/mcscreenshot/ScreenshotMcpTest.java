package party.morino.mcscreenshot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class ScreenshotMcpTest {
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static int port;
    private static int securedPort;

    @BeforeAll
    static void start() throws Exception {
        port = ScreenshotMcp.start(InetAddress.getLoopbackAddress(), 0, null).getAddress().getPort();
        securedPort = ScreenshotMcp.start(InetAddress.getLoopbackAddress(), 0, "s3cret").getAddress().getPort();
    }

    private static HttpResponse<String> post(String body, String origin) throws Exception {
        return send(port, body, origin, null);
    }

    private static HttpResponse<String> send(int target, String body, String origin, String auth) throws Exception {
        var req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + target + "/mcp"))
            .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body));
        if (origin != null) req.header("Origin", origin);
        if (auth != null) req.header("Authorization", auth);
        return HTTP.send(req.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static final String PING = "{\"jsonrpc\":\"2.0\",\"id\":9,\"method\":\"ping\"}";

    @Test
    void tokenIsRequiredWhenConfigured() throws Exception {
        var res = send(securedPort, PING, null, null);
        assertEquals(401, res.statusCode());
        assertEquals("Bearer", res.headers().firstValue("WWW-Authenticate").orElse(""));
    }

    @Test
    void wrongTokenIsRejected() throws Exception {
        assertEquals(401, send(securedPort, PING, null, "Bearer nope").statusCode());
    }

    @Test
    void rightTokenIsAccepted() throws Exception {
        assertEquals(200, send(securedPort, PING, null, "Bearer s3cret").statusCode());
    }

    @Test
    void nonLoopbackBindNeedsToken() {
        assertThrows(IllegalStateException.class, () -> ScreenshotMcp.start(InetAddress.getByName("0.0.0.0"), 0, null));
    }

    @Test
    void initializeEchoesProtocolVersion() throws Exception {
        var res = post("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2025-06-18\"}}", null);
        JsonObject result = JsonParser.parseString(res.body()).getAsJsonObject().getAsJsonObject("result");
        assertEquals("2025-06-18", result.get("protocolVersion").getAsString());
        assertTrue(result.getAsJsonObject("capabilities").has("tools"));
    }

    @Test
    void toolsListIsValidJson() throws Exception {
        var res = post("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}", null);
        var tools = JsonParser.parseString(res.body()).getAsJsonObject().getAsJsonObject("result").getAsJsonArray("tools");
        assertEquals(5, tools.size());
    }

    @Test
    void notificationGets202() throws Exception {
        assertEquals(202, post("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}", null).statusCode());
    }

    @Test
    void browserOriginIsRejected() throws Exception {
        assertEquals(403, post("{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"ping\"}", "http://evil.example").statusCode());
    }

    @Test
    void unknownMethodIsRpcError() throws Exception {
        var res = post("{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"nope\"}", null);
        assertEquals(-32601, JsonParser.parseString(res.body()).getAsJsonObject().getAsJsonObject("error").get("code").getAsInt());
    }

    @Test
    void tpCommandUsesPlainDecimals() {
        assertEquals("minecraft:tp @s 12000000.000000 64.500000 -3.000000", Tools.tpCommand(1.2e7, 64.5, -3, null));
        assertEquals("execute in minecraft:the_nether run minecraft:tp @s 0.000000 64.000000 0.000000",
            Tools.tpCommand(0, 64, 0, Identifier.parse("the_nether")));
    }
}
