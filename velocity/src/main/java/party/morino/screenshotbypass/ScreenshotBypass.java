package party.morino.screenshotbypass;

import com.google.inject.Inject;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.PreLoginEvent;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import java.io.IOException;
import java.io.Reader;
import java.net.InetAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Properties;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;

/** Lets configured bot accounts skip Mojang authentication, but only from configured IP addresses. */
public final class ScreenshotBypass {
    private final Logger logger;
    private final Path dataDirectory;

    @Inject
    public ScreenshotBypass(Logger logger, @DataDirectory Path dataDirectory) {
        this.logger = logger;
        this.dataDirectory = dataDirectory;
    }

    @Subscribe
    public void onProxyInitialize(ProxyInitializeEvent event) throws IOException {
        Path file = configFile();
        if (Files.notExists(file)) {
            Files.createDirectories(dataDirectory);
            Files.writeString(file, """
                # Offline login is allowed only when BOTH the username and the remote IP match.
                # Comma separated. Read on every login, so edits apply without a restart. Example:
                # usernames=ScreenshotBot
                # addresses=203.0.113.10
                usernames=
                addresses=
                """);
        }
    }

    @Subscribe
    public void onPreLogin(PreLoginEvent event) {
        if (!event.getResult().isAllowed()) return;
        String username = event.getUsername();
        InetAddress remote = event.getConnection().getRemoteAddress().getAddress();
        Properties props = new Properties();
        // re-read every login: the file is tiny, and this also works when the plugin was loaded after startup
        try (Reader r = Files.newBufferedReader(configFile())) {
            props.load(r);
        } catch (IOException e) {
            logger.warn("cannot read {}: {}", configFile(), e.toString());
            return;
        }
        Set<String> usernames = split(props.getProperty("usernames", ""));
        if (!usernames.contains(username)) return;
        Set<InetAddress> addresses;
        try {
            // literal IPs only: getByName on a hostname would trust DNS
            addresses = split(props.getProperty("addresses", "")).stream()
                .map(ScreenshotBypass::parseIpLiteral).collect(Collectors.toUnmodifiableSet());
        } catch (IllegalArgumentException e) {
            logger.warn("bad addresses in {}: {}", configFile(), e.getMessage());
            return;
        }
        if (shouldBypass(usernames, addresses, username, remote)) {
            logger.info("offline bypass: {} from {}", username, remote.getHostAddress());
            event.setResult(PreLoginEvent.PreLoginComponentResult.forceOfflineMode());
        } else {
            logger.warn("no offline bypass for {}: remote {} is not in addresses {}", username, remote.getHostAddress(), addresses);
        }
    }

    private Path configFile() {
        return dataDirectory.resolve("config.properties");
    }

    static boolean shouldBypass(Set<String> usernames, Set<InetAddress> addresses, String username, InetAddress remote) {
        return usernames.contains(username) && addresses.contains(remote);
    }

    static InetAddress parseIpLiteral(String ip) {
        if (!ip.matches("[0-9.]+|[0-9a-fA-F:]+")) throw new IllegalArgumentException("not an IP literal: " + ip);
        try {
            return InetAddress.getByName(ip);
        } catch (IOException e) {
            throw new IllegalArgumentException("not an IP literal: " + ip, e);
        }
    }

    private static Set<String> split(String csv) {
        return Arrays.stream(csv.split(",")).map(String::trim).filter(s -> !s.isEmpty()).collect(Collectors.toUnmodifiableSet());
    }
}
