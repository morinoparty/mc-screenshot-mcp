package party.morino.mcscreenshot;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.awt.Image;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.config.IrisConfig;
import net.irisshaders.iris.shaderpack.option.OptionSet;
import net.irisshaders.iris.shaderpack.option.values.OptionValues;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.resources.Identifier;

final class Tools {
    private static final Minecraft MC = Minecraft.getInstance();
    // pack and preset names become file names: no path separators, no "..".
    private static final Pattern SAFE_NAME = Pattern.compile("[^/\\\\]+");

    private static final String TOOLS = """
        [
          {"name": "screenshot",
           "description": "Take a screenshot with the current shader settings. The bot joins the server on demand (in spectator mode) and leaves after a few idle minutes. If server is given, moves there with the proxy's /server first. If x/y/z are given, teleports the bot (/tp) and waits for chunks to render. Returns a downscaled JPEG and the path of the full-resolution PNG on the client host.",
           "inputSchema": {"type": "object", "properties": {
             "server": {"type": "string", "description": "backend server name for the proxy's /server, e.g. main"},
             "x": {"type": "number"}, "y": {"type": "number"}, "z": {"type": "number"},
             "yaw": {"type": "number", "description": "degrees, 0 = south, 90 = west"},
             "pitch": {"type": "number", "description": "degrees, -90 = up, 90 = down"},
             "dimension": {"type": "string", "description": "e.g. minecraft:the_nether; uses /execute in"},
             "settle_ms": {"type": "integer", "description": "extra wait after chunks render, for auto exposure and TAA. Default 3000"},
             "timeout_ms": {"type": "integer", "description": "max wait for chunks to render. Default 20000"},
             "max_width": {"type": "integer", "description": "width of the returned image. Default 1920"}
           }}},
          {"name": "set_shader",
           "description": "Switch the Iris shader pack and/or its options, then reload shaders. With preset, the pack's options are replaced by the preset file and then 'options' is applied on top. Without preset, 'options' is merged into the current options. pack='off' disables shaders.",
           "inputSchema": {"type": "object", "properties": {
             "pack": {"type": "string", "description": "shader pack name from list_shaders, or 'off'"},
             "preset": {"type": "string", "description": "preset name from list_shaders"},
             "options": {"type": "object", "additionalProperties": {"type": ["string", "number", "boolean"]}, "description": "shader option overrides, e.g. {\\"SHADOW_QUALITY\\": \\"3\\"}"}
           }}},
          {"name": "list_shaders",
           "description": "List installed shader packs, option presets and the active pack.",
           "inputSchema": {"type": "object", "properties": {}}},
          {"name": "list_shader_options",
           "description": "List the active pack's options with current value, default and allowed values.",
           "inputSchema": {"type": "object", "properties": {
             "filter": {"type": "string", "description": "case-insensitive substring of the option name"}
           }}},
          {"name": "run_command",
           "description": "Send a command as the bot player (e.g. 'time set noon'), joining the server first if needed. The server's reply is not returned.",
           "inputSchema": {"type": "object", "properties": {"command": {"type": "string"}}, "required": ["command"]}}
        ]
        """;

    private Tools() {}

    static JsonObject list() {
        JsonObject result = new JsonObject();
        result.add("tools", JsonParser.parseString(TOOLS));
        return result;
    }

    static JsonObject call(String name, JsonObject a) throws Exception {
        return switch (name) {
            case "screenshot" -> screenshot(a);
            case "set_shader" -> text(setShader(a));
            case "list_shaders" -> text(listShaders());
            case "list_shader_options" -> text(listShaderOptions(a.has("filter") ? a.get("filter").getAsString() : ""));
            case "run_command" -> text(runCommand(a.get("command").getAsString()));
            default -> throw new IllegalArgumentException("unknown tool: " + name);
        };
    }

    static JsonObject text(String s) {
        JsonObject item = new JsonObject();
        item.addProperty("type", "text");
        item.addProperty("text", s);
        JsonArray content = new JsonArray();
        content.add(item);
        JsonObject result = new JsonObject();
        result.add("content", content);
        return result;
    }

    private static <T> T onMain(Supplier<T> task) throws Exception {
        return MC.submit(task).get(60, TimeUnit.SECONDS);
    }

    private static String runCommand(String command) throws Exception {
        String note = Session.ensure(null);
        String cmd = command.startsWith("/") ? command.substring(1) : command;
        onMain(() -> {
            if (MC.player == null) throw new IllegalStateException("not connected to a world");
            MC.player.connection.sendCommand(cmd);
            return null;
        });
        return note + "sent: /" + cmd;
    }

    /**
     * Namespaced so plugins that override /tp (EssentialsX) and their permissions are bypassed.
     * No rotation argument: some backends reject it ("Incorrect argument"); the view is set client-side instead.
     */
    static String tpCommand(double x, double y, double z, Identifier dimension) {
        // %f, not %s: doubles from 1e7 print as 1.0E7, which the command parser rejects
        String tp = String.format(Locale.ROOT, "minecraft:tp @s %f %f %f", x, y, z);
        return dimension == null ? tp : "execute in " + dimension + " run " + tp;
    }

    private static JsonObject screenshot(JsonObject a) throws Exception {
        String note = Session.ensure(a.has("server") ? a.get("server").getAsString() : null);
        if (a.has("x") || a.has("y") || a.has("z")) {
            if (!(a.has("x") && a.has("y") && a.has("z"))) throw new IllegalArgumentException("x, y and z go together");
            double x = a.get("x").getAsDouble(), y = a.get("y").getAsDouble(), z = a.get("z").getAsDouble();
            Identifier dimension = a.has("dimension") ? Identifier.parse(a.get("dimension").getAsString()) : null;
            runCommand(tpCommand(x, y, z, dimension));
            // a denied or rejected /tp leaves the bot where it was, so wait for the server's position packet
            long until = System.currentTimeMillis() + 5_000;
            // the dimension counts too: the bot may already stand at the same coordinates in another one
            while (!onMain(() -> MC.player != null && MC.level != null && MC.player.distanceToSqr(x, y, z) < 1
                && (dimension == null || MC.level.dimension().identifier().equals(dimension)))) {
                if (System.currentTimeMillis() > until)
                    throw new IllegalStateException("teleport failed; the bot needs minecraft.command.teleport on this backend (see the client log for the server's reply)");
                // short, so a bot without spectator mode is seen before it falls out of range
                Thread.sleep(50);
            }
            float yaw = a.has("yaw") ? a.get("yaw").getAsFloat() : 0f, pitch = a.has("pitch") ? a.get("pitch").getAsFloat() : 0f;
            onMain(() -> {
                if (MC.player == null) throw new IllegalStateException("not connected to a world");
                MC.player.setYRot(yaw);
                MC.player.setXRot(pitch);
                return null;
            });
            // hasRenderedAllSections only checks for an empty build queue, which is also empty before the new chunks arrive
            Thread.sleep(1000);
        }
        long deadline = System.currentTimeMillis() + (a.has("timeout_ms") ? a.get("timeout_ms").getAsLong() : 20_000);
        boolean rendered;
        while (!(rendered = onMain(() -> MC.level != null && MC.levelRenderer.hasRenderedAllSections()))
            && System.currentTimeMillis() < deadline) {
            Thread.sleep(250);
        }
        onMain(() -> {
            if (MC.player == null) throw new IllegalStateException("not connected to a world");
            if (!MC.gui.hud.isHidden()) MC.gui.hud.toggle();
            return null;
        });
        Thread.sleep(Math.max(200, a.has("settle_ms") ? a.get("settle_ms").getAsLong() : 3000));

        Path dir = MC.gameDirectory.toPath().resolve(Screenshot.SCREENSHOT_DIR);
        Files.createDirectories(dir);
        Path file = dir.resolve("mcp-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS")) + ".png");
        CompletableFuture<Void> saved = new CompletableFuture<>();
        MC.execute(() -> Screenshot.takeScreenshot(MC.gameRenderer.mainRenderTarget(), image -> {
            try (image) {
                image.writeToFile(file);
                saved.complete(null);
            } catch (Exception e) {
                saved.completeExceptionally(e);
            }
        }));
        saved.get(60, TimeUnit.SECONDS);

        BufferedImage full = ImageIO.read(file.toFile());
        int width = Math.min(full.getWidth(), a.has("max_width") ? a.get("max_width").getAsInt() : 1920);
        int height = full.getHeight() * width / full.getWidth();
        BufferedImage small = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        small.getGraphics().drawImage(full.getScaledInstance(width, height, Image.SCALE_SMOOTH), 0, 0, null);
        ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
        ImageIO.write(small, "jpg", jpeg);

        JsonObject result = text(note + "full resolution (" + full.getWidth() + "x" + full.getHeight() + "): " + file
            + "\nshader: " + currentShader() + (rendered ? "" : "\nwarning: chunks were still loading at timeout"));
        JsonObject image = new JsonObject();
        image.addProperty("type", "image");
        image.addProperty("data", Base64.getEncoder().encodeToString(jpeg.toByteArray()));
        image.addProperty("mimeType", "image/jpeg");
        result.getAsJsonArray("content").add(image);
        return result;
    }

    private static String setShader(JsonObject a) throws Exception {
        IrisConfig cfg = Iris.getIrisConfig();
        String pack = a.has("pack") ? safeName(a.get("pack").getAsString()) : null;
        if ("off".equals(pack)) {
            cfg.setShadersEnabled(false);
        } else {
            String name = pack != null ? pack : cfg.getShaderPackName()
                .orElseThrow(() -> new IllegalArgumentException("no shader pack selected; pass pack"));
            Path dir = Iris.getShaderpacksDirectory();
            if (!Files.exists(dir.resolve(name))) throw new IllegalArgumentException("no such pack: " + name + " (see list_shaders)");
            if (a.has("preset") || a.has("options")) {
                Path optionsFile = dir.resolve(name + ".txt"); // Iris keeps per-pack options here
                Properties props = new Properties();
                Path base = a.has("preset") ? presetDir().resolve(safeName(a.get("preset").getAsString()) + ".txt") : optionsFile;
                if (a.has("preset") && !Files.exists(base)) throw new IllegalArgumentException("no such preset: " + base.getFileName());
                if (Files.exists(base)) {
                    try (Reader r = Files.newBufferedReader(base)) {
                        props.load(r);
                    }
                }
                if (a.has("options")) {
                    a.getAsJsonObject("options").entrySet().forEach(e -> props.setProperty(e.getKey(), e.getValue().getAsString()));
                }
                try (Writer w = Files.newBufferedWriter(optionsFile)) {
                    props.store(w, "written by mc-screenshot-mcp");
                }
            }
            cfg.setShaderPackName(name);
            cfg.setShadersEnabled(true);
        }
        cfg.save();
        onMain(() -> {
            try {
                Iris.reload();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return null;
        });
        return Iris.getStoredError().map(e -> "shader reload failed: " + e).orElse("applied: " + currentShader());
    }

    private static String listShaders() throws IOException {
        Path packs = Iris.getShaderpacksDirectory();
        Files.createDirectories(presetDir());
        try (Stream<Path> p = Files.list(packs); Stream<Path> s = Files.list(presetDir())) {
            JsonObject out = new JsonObject();
            out.addProperty("active", currentShader());
            JsonArray packList = new JsonArray();
            p.filter(Iris::isValidToShowPack).map(x -> x.getFileName().toString()).sorted().forEach(packList::add);
            out.add("packs", packList);
            JsonArray presetList = new JsonArray();
            s.map(x -> x.getFileName().toString()).filter(x -> x.endsWith(".txt"))
                .map(x -> x.substring(0, x.length() - 4)).sorted().forEach(presetList::add);
            out.add("presets", presetList);
            return out.toString();
        }
    }

    private static String listShaderOptions(String filter) throws Exception {
        return onMain(() -> {
            var pack = Iris.getCurrentPack().orElseThrow(() -> new IllegalStateException("no shader pack loaded"));
            OptionValues values = pack.getShaderPackOptions().getOptionValues();
            OptionSet set = values.getOptionSet();
            String f = filter.toLowerCase(Locale.ROOT);
            Map<String, String> lines = new TreeMap<>();
            set.getBooleanOptions().forEach((k, v) -> {
                if (k.toLowerCase(Locale.ROOT).contains(f)) {
                    lines.put(k, values.getBooleanValueOrDefault(k) + " (default " + v.getOption().getDefaultValue() + ") [true|false]");
                }
            });
            set.getStringOptions().forEach((k, v) -> {
                if (k.toLowerCase(Locale.ROOT).contains(f)) {
                    lines.put(k, values.getStringValueOrDefault(k) + " (default " + v.getOption().getDefaultValue() + ") "
                        + v.getOption().getAllowedValues());
                }
            });
            StringBuilder sb = new StringBuilder();
            lines.forEach((k, v) -> sb.append(k).append(" = ").append(v).append('\n'));
            return sb.isEmpty() ? "no options match" : sb.toString();
        });
    }

    private static String currentShader() {
        IrisConfig cfg = Iris.getIrisConfig();
        return cfg.areShadersEnabled() ? cfg.getShaderPackName().orElse("(none)") : "off";
    }

    private static Path presetDir() {
        return MC.gameDirectory.toPath().resolve("mcp-presets");
    }

    private static String safeName(String name) {
        if (!SAFE_NAME.matcher(name).matches() || name.equals("..") || name.equals(".")) {
            throw new IllegalArgumentException("invalid name: " + name);
        }
        return name;
    }
}
