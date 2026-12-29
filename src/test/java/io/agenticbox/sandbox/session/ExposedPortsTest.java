package io.agenticbox.sandbox.session;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.error.UserError;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Exposed port normalization, recording and URL building, mirroring sandbox/session.ts. */
class ExposedPortsTest {

    @Test
    void portsOutsideTheRangeAreRejected() {
        UserError low = assertThrows(UserError.class, () -> ExposedPorts.normalize(0));
        assertEquals("Exposed ports must be integers between 1 and 65535.", low.getMessage());
        assertThrows(UserError.class, () -> ExposedPorts.normalize(65_536));
        assertEquals(80, ExposedPorts.normalize(80));
    }

    @Test
    void stateKeysAreThePlainPortNumber() {
        assertEquals("8080", ExposedPorts.stateKey(8080));
        assertThrows(UserError.class, () -> ExposedPorts.stateKey(-1));
    }

    @Test
    void recordingDefaultsTlsAndQuery() {
        Map<String, ExposedPortEndpoint> ports = new LinkedHashMap<>();

        ExposedPortEndpoint normalized =
            ExposedPorts.recordEndpoint(ports, new ExposedPortEndpoint("127.0.0.1", 3000));

        assertEquals(Boolean.FALSE, normalized.tls());
        assertEquals("", normalized.query());
        assertEquals(normalized, ports.get("3000"));
        assertEquals(normalized, ExposedPorts.get(ports, 3000));
    }

    @Test
    void recordingUnderAnotherKeyKeepsTheEndpointPort() {
        Map<String, ExposedPortEndpoint> ports = new LinkedHashMap<>();

        ExposedPortEndpoint normalized = ExposedPorts.recordEndpoint(
            ports, new ExposedPortEndpoint("localhost", 8080, true, "a=1"), 9000);

        assertEquals(8080, normalized.port());
        assertEquals(normalized, ports.get("9000"));
        assertNull(ports.get("8080"));
        assertNull(ExposedPorts.get(ports, 8080));
    }

    @Test
    void recordingRejectsPortsThatOnlyLookValid() {
        Map<String, ExposedPortEndpoint> ports = new LinkedHashMap<>();
        assertThrows(UserError.class,
            () -> ExposedPorts.recordEndpoint(ports, new ExposedPortEndpoint("h", 1), 70_000));
        assertTrue(ports.isEmpty());
    }

    @Test
    void urlsUseTheSchemeDefaults() {
        ExposedPortEndpoint plain = new ExposedPortEndpoint("localhost", 3000);
        assertEquals("http://localhost:3000/", ExposedPorts.urlFor(plain, ExposedPorts.HTTP));
        assertEquals("ws://localhost:3000/", ExposedPorts.urlFor(plain, ExposedPorts.WS));

        ExposedPortEndpoint tls = new ExposedPortEndpoint("localhost", 3000, true, null);
        assertEquals("https://localhost:3000/", ExposedPorts.urlFor(tls, ExposedPorts.HTTP));
        assertEquals("wss://localhost:3000/", ExposedPorts.urlFor(tls, ExposedPorts.WS));
    }

    @Test
    void defaultPortsAreOmittedFromTheUrl() {
        ExposedPortEndpoint http = new ExposedPortEndpoint("example.test", 80, false, null);
        assertEquals("http://example.test/", ExposedPorts.urlFor(http, ExposedPorts.HTTP));

        ExposedPortEndpoint https = new ExposedPortEndpoint("example.test", 443, true, null);
        assertEquals("https://example.test/", ExposedPorts.urlFor(https, ExposedPorts.HTTP));
        assertEquals("wss://example.test/", ExposedPorts.urlFor(https, ExposedPorts.WS));

        // tls=false with port 443 is not the default port for that scheme.
        ExposedPortEndpoint odd = new ExposedPortEndpoint("example.test", 443, false, null);
        assertEquals("http://example.test:443/", ExposedPorts.urlFor(odd, ExposedPorts.HTTP));
    }

    @Test
    void ipv6HostsAreBracketedOnce() {
        ExposedPortEndpoint bare = new ExposedPortEndpoint("::1", 8080);
        assertEquals("http://[::1]:8080/", ExposedPorts.urlFor(bare, ExposedPorts.HTTP));

        ExposedPortEndpoint bracketed = new ExposedPortEndpoint("[::1]", 8080);
        assertEquals("http://[::1]:8080/", ExposedPorts.urlFor(bracketed, ExposedPorts.HTTP));
    }

    @Test
    void queriesAreAppendedVerbatim() {
        ExposedPortEndpoint endpoint = new ExposedPortEndpoint("localhost", 3000, false, "token=abc");
        assertEquals("http://localhost:3000/?token=abc",
            ExposedPorts.urlFor(endpoint, ExposedPorts.HTTP));

        ExposedPortEndpoint empty = new ExposedPortEndpoint("localhost", 3000, false, "");
        assertEquals("http://localhost:3000/", ExposedPorts.urlFor(empty, ExposedPorts.HTTP));
    }

    @Test
    void onlyHttpAndWsSchemesAreAccepted() {
        ExposedPortEndpoint endpoint = new ExposedPortEndpoint("localhost", 3000);
        UserError error = assertThrows(UserError.class,
            () -> ExposedPorts.urlFor(endpoint, "ftp"));
        assertEquals("Exposed port URL schemes must be \"http\" or \"ws\".", error.getMessage());
        assertFalse(error.getMessage().contains("ftp"));
    }
}
