package io.aimobix.vpn;

import java.net.URI;
import java.net.URLDecoder;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Platform independent policy, also exercised directly by the source-mode tests. */
public final class Policy {
    private Policy() {}

    public static int retrySeconds(int failures, boolean enabled) {
        return enabled && failures >= 1 && failures <= 3 ? 2 << (failures - 1) : -1;
    }

    public static boolean fresh(long ageMillis) {
        return ageMillis >= 0 && ageMillis <= 210_000;
    }

    private static String decode(String raw) throws Exception {
        String s = URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8");
        if (s.isEmpty() || s.contains("#") || s.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException();
        return s;
    }

    // X-VPN custom/model.rs parse_wg and with_cidr. Never expand unknown extensions.
    public static String expand(String raw) throws Exception {
        if (raw.startsWith("[") || raw.startsWith("#")) return raw;
        URI u = new URI(raw);
        if (!("wg".equalsIgnoreCase(u.getScheme()) || "wireguard".equalsIgnoreCase(u.getScheme()))
                || u.getHost() == null || u.getPort() < 1 || u.getPort() > 65535
                || !u.getRawPath().matches("/?") || u.getRawUserInfo() == null
                || u.getRawQuery() == null) throw new IllegalArgumentException();
        Map<String,String> fields = new HashMap<>();
        for (String pair : u.getRawQuery().split("&")) {
            String[] parts = pair.split("=", 2);
            if (parts.length != 2) throw new IllegalArgumentException();
            String key = parts[0].toLowerCase(Locale.ROOT);
            switch (key) {
                case "ip": key = "address"; break;
                case "pbk": key = "publickey"; break;
                case "psk": key = "presharedkey"; break;
                case "address": case "publickey": case "presharedkey":
                case "keepalive": case "mtu": case "dns": break;
                default: throw new IllegalArgumentException();
            }
            if (fields.put(key, decode(parts[1])) != null) throw new IllegalArgumentException();
        }
        if (!fields.containsKey("address") || !fields.containsKey("publickey"))
            throw new IllegalArgumentException();
        String[] addresses = fields.get("address").split(",", -1);
        boolean v4 = false, v6 = false;
        for (int i = 0; i < addresses.length; i++) {
            String a = addresses[i].trim();
            if (a.isEmpty()) throw new IllegalArgumentException();
            boolean ipv6 = a.contains(":");
            v6 |= ipv6;
            v4 |= !ipv6;
            addresses[i] = a.contains("/") ? a : a + (ipv6 ? "/128" : "/32");
        }
        String host = u.getHost();
        if (host.contains(":") && !host.startsWith("[")) host = "[" + host + "]";
        return "[Interface]\nPrivateKey = " + decode(u.getRawUserInfo())
            + "\nAddress = " + String.join(", ", addresses)
            + field(fields, "dns", "DNS") + field(fields, "mtu", "MTU")
            + "\n[Peer]\nPublicKey = " + fields.get("publickey")
            + "\nEndpoint = " + host + ":" + u.getPort()
            + "\nAllowedIPs = " + (v4 && v6 ? "0.0.0.0/0, ::/0" : v4 ? "0.0.0.0/0" : "::/0")
            + field(fields, "presharedkey", "PresharedKey")
            + field(fields, "keepalive", "PersistentKeepalive") + "\n";
    }

    private static String field(Map<String,String> map, String key, String label) {
        return map.containsKey(key) ? "\n" + label + " = " + map.get(key) : "";
    }
}
