package io.aimobix.vpn;

import com.wireguard.config.Config;
import org.junit.Test;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import static org.junit.Assert.*;

public class ConfigTest {
    private Config parse(String raw) throws Exception {
        return Config.parse(new ByteArrayInputStream(Policy.expand(raw).getBytes(StandardCharsets.UTF_8)));
    }

    @Test public void wireGuardRoundTrip() throws Exception {
        String placeholder = Base64.getEncoder().encodeToString(new byte[32]);
        Config source = parse("wg://" + placeholder + "@example.invalid:51820?address=192.0.2.5,2001:db8::2&pbk="
            + placeholder + "&mtu=1350&dns=1.1.1.1");
        Config active = parse("# imported\n" + source.toWgQuickString() + "\nPersistentKeepalive = 25\n");
        assertEquals(2, active.getInterface().getAddresses().size());
        assertEquals(1, active.getInterface().getDnsServers().size());
        assertEquals(1350, active.getInterface().getMtu().get().intValue());
        assertEquals(25, active.getPeers().get(0).getPersistentKeepalive().get().intValue());
        assertEquals(2, active.getPeers().get(0).getAllowedIps().size());
    }

    @Test public void refusesBadKeysAndScripts() {
        assertThrows(Exception.class, () -> parse("[Interface]\nPrivateKey = invalid"));
        assertThrows(Exception.class, () -> parse("[Interface]\nPostUp = invalid"));
    }
}
