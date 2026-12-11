package org.naviqore.app.infrastructure;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.naviqore.timetable.model.Timetable;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

class GtfsRealtimeUrlTest {

    private final CountDownLatch released = new CountDownLatch(1);
    private HttpServer server;

    @BeforeEach
    void setUp() throws IOException {
        // the server sends the headers and the first bytes of the feed, then nothing until the test ends
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/feed", exchange -> {
            exchange.sendResponseHeaders(200, 1000);
            OutputStream body = exchange.getResponseBody();
            body.write(new byte[]{10, 0});
            body.flush();
            try {
                released.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void tearDown() {
        released.countDown();
        server.stop(0);
    }

    @Test
    void feedThatStallsAfterItsHeaders_timesOut() {
        String url = "http://" + server.getAddress().getHostString() + ":" + server.getAddress().getPort() + "/feed";
        GtfsRealtimeUrl repository = new GtfsRealtimeUrl(url, null, Duration.ofMillis(500));

        IOException exception = assertThrows(IOException.class, () -> repository.get(mock(Timetable.class)));

        assertTrue(exception.getMessage().startsWith("Timed out reading the GTFS Realtime feed"),
                exception.getMessage());
    }
}
