package io.aimobix.vpn;

import org.junit.Test;
import static org.junit.Assert.*;

public class PolicyTest {
    @Test public void boundsRecovery() {
        assertEquals(-1, Policy.retrySeconds(1, false));
        assertEquals(2, Policy.retrySeconds(1, true));
        assertEquals(4, Policy.retrySeconds(2, true));
        assertEquals(8, Policy.retrySeconds(3, true));
        assertEquals(-1, Policy.retrySeconds(4, true));
        assertEquals(-1, Policy.retrySeconds(0, true));
    }

    @Test public void rejectsOldOrFutureHandshakes() {
        assertTrue(Policy.fresh(0));
        assertTrue(Policy.fresh(210000));
        assertFalse(Policy.fresh(210001));
        assertFalse(Policy.fresh(-1));
    }

    @Test public void mapsXvpnAliases() throws Exception {
        String expanded = Policy.expand("wg://a%2Bb@host.invalid:123?ip=192.0.2.2%2Cfd00%3A%3A2&pbk=c+d&mtu=1350&keepalive=20#label");
        assertTrue(expanded.contains("Address = 192.0.2.2/32, fd00::2/128"));
        assertTrue(expanded.contains("AllowedIPs = 0.0.0.0/0, ::/0"));
        assertTrue(expanded.contains("PublicKey = c+d"));
        assertTrue(expanded.contains("PrivateKey = a+b"));
        assertTrue(expanded.contains("PersistentKeepalive = 20"));
        assertFalse(expanded.contains("label"));
    }

    @Test public void preservesNativeConfig() throws Exception {
        String text = "[Interface]\n[Peer]";
        assertEquals(text, Policy.expand(text));
    }

    @Test public void mapsV6() throws Exception {
        String output = Policy.expand("wireguard://a@[2001:db8::1]:42?address=fd00::2&publickey=b&psk=c");
        assertTrue(output.contains("Endpoint = [2001:db8::1]:42"));
        assertTrue(output.contains("PresharedKey = c"));
        assertTrue(output.contains("AllowedIPs = ::/0"));
        assertFalse(output.contains("0.0.0.0/0"));
    }

    @Test public void rejectsMalformedInput() {
        String link = "wg://a@host.invalid:12?ip=192.0.2.1&pbk=x";
        for (String bad : new String[]{link + "&reserved=1",link + "&address=x",link + "%0AEndpoint=x",
            link + "&unknown=x", link.replace(":12",":0"), link.replace("wg:", "http:"), "wg://host"}) {
            assertThrows(Exception.class, () -> Policy.expand(bad));
        }
    }

    @Test public void qrLinkRoundTrip() throws Exception {
        String link = "wg://a@host.invalid:12?ip=192.0.2.1&pbk=x";
        var code = new com.google.zxing.qrcode.QRCodeWriter().encode(
            link, com.google.zxing.BarcodeFormat.QR_CODE, 240, 240);
        int[] pixels = new int[240 * 240];
        for (int i = 0; i < pixels.length; i++)
            pixels[i] = code.get(i % 240, i / 240) ? 0xff000000 : 0xffffffff;
        assertEquals(link, Qr.read(240, 240, pixels));
        assertThrows(IllegalArgumentException.class, () -> Qr.read(10, 10, pixels));
    }
}
