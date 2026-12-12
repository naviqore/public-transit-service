package org.naviqore.utils.network;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class FileDownloaderTest {

    private static final String TEST_FILE_URL = "https://example.com/file.zip";
    private static final String TEST_FILE_NAME = "test.zip";

    @TempDir
    private Path tempDirectory;

    @Mock
    private HttpClient httpClientMock;

    @InjectMocks
    private FileDownloader fileDownloader;

    @BeforeEach
    void setUp() {
        fileDownloader = new FileDownloader(httpClientMock, URI.create(TEST_FILE_URL));
    }

    @SuppressWarnings("unchecked")
    @Test
    void shouldDownloadFileSuccessfully() throws IOException, InterruptedException {
        HttpResponse<?> responseMock = mock(HttpResponse.class);
        when(responseMock.statusCode()).thenReturn(200);
        doReturn(CompletableFuture.completedFuture(responseMock)).when(httpClientMock)
                .sendAsync(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));

        fileDownloader.downloadTo(tempDirectory, TEST_FILE_NAME, false);

        ArgumentCaptor<HttpRequest> requestCaptor = ArgumentCaptor.forClass(HttpRequest.class);
        verify(httpClientMock).sendAsync(requestCaptor.capture(), any(HttpResponse.BodyHandler.class));

        HttpRequest capturedRequest = requestCaptor.getValue();
        assertEquals(URI.create(TEST_FILE_URL), capturedRequest.uri());
    }

    @SuppressWarnings("unchecked")
    @Test
    void shouldOverwriteExistingFile() throws IOException, InterruptedException {
        HttpResponse<?> responseMock = mock(HttpResponse.class);
        when(responseMock.statusCode()).thenReturn(200);
        doReturn(CompletableFuture.completedFuture(responseMock)).when(httpClientMock)
                .sendAsync(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));

        Files.createFile(tempDirectory.resolve(TEST_FILE_NAME));

        fileDownloader.downloadTo(tempDirectory, TEST_FILE_NAME, true);

        verify(httpClientMock).sendAsync(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));
    }

    @SuppressWarnings("unchecked")
    @Test
    void shouldNotDownloadIfFileExistsAndNoOverwrite() throws IOException, InterruptedException {
        Files.createFile(tempDirectory.resolve(TEST_FILE_NAME));

        fileDownloader.downloadTo(tempDirectory, TEST_FILE_NAME, false);

        verify(httpClientMock, never()).sendAsync(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));
    }

    @SuppressWarnings("unchecked")
    @Test
    void shouldHandleDownloadFailure() throws IOException, InterruptedException {
        HttpResponse<?> responseMock = mock(HttpResponse.class);
        when(responseMock.statusCode()).thenReturn(500);
        doReturn(CompletableFuture.completedFuture(responseMock)).when(httpClientMock)
                .sendAsync(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));

        fileDownloader.downloadTo(tempDirectory, TEST_FILE_NAME, false);

        verify(httpClientMock).sendAsync(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));
        assertFalse(Files.exists(tempDirectory.resolve(TEST_FILE_NAME)));
    }

    @Test
    void shouldTimeOutAndDeleteTheFileIfTheDownloadStalls() throws IOException {
        // the server sends the headers and the first bytes of the file, then nothing until the test ends
        CountDownLatch released = new CountDownLatch(1);
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/file.zip", exchange -> {
            exchange.sendResponseHeaders(200, 1000);
            OutputStream body = exchange.getResponseBody();
            body.write(new byte[]{1, 2});
            body.flush();
            try {
                released.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });
        server.start();
        try {
            InetSocketAddress address = server.getAddress();
            URI url = URI.create("http://" + address.getHostString() + ":" + address.getPort() + "/file.zip");
            FileDownloader downloader = new FileDownloader(HttpClient.newHttpClient(), url, Duration.ofSeconds(5),
                    Duration.ofMillis(500));

            IOException exception = assertThrows(IOException.class,
                    () -> downloader.downloadTo(tempDirectory, TEST_FILE_NAME, false));

            assertTrue(exception.getMessage().startsWith("Timed out downloading"), exception.getMessage());
            assertFalse(Files.exists(tempDirectory.resolve(TEST_FILE_NAME)));
        } finally {
            released.countDown();
            server.stop(0);
        }
    }

    /**
     * The headers arrive at once, the body takes longer than the headers may: the download is done, as on a slow
     * connection, also on a JDK whose timeout of a request holds for the body.
     */
    @Test
    void shouldDownloadABodyTakingLongerThanTheHeadersMay() throws IOException, InterruptedException {
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/file.zip", exchange -> {
            exchange.sendResponseHeaders(200, 4);
            OutputStream body = exchange.getResponseBody();
            try {
                for (int i = 0; i < 4; i++) {
                    body.write(i);
                    body.flush();
                    Thread.sleep(150);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });
        server.start();
        try {
            InetSocketAddress address = server.getAddress();
            URI url = URI.create("http://" + address.getHostString() + ":" + address.getPort() + "/file.zip");
            FileDownloader downloader = new FileDownloader(HttpClient.newHttpClient(), url, Duration.ofMillis(300),
                    Duration.ofSeconds(5));

            downloader.downloadTo(tempDirectory, TEST_FILE_NAME, false);

            assertEquals(4, Files.size(tempDirectory.resolve(TEST_FILE_NAME)));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void shouldTimeOutIfTheHeadersDoNotArrive() throws IOException {
        CountDownLatch released = new CountDownLatch(1);
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/file.zip", exchange -> {
            try {
                released.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });
        server.start();
        try {
            InetSocketAddress address = server.getAddress();
            URI url = URI.create("http://" + address.getHostString() + ":" + address.getPort() + "/file.zip");
            FileDownloader downloader = new FileDownloader(HttpClient.newHttpClient(), url, Duration.ofMillis(300),
                    Duration.ofSeconds(30));

            long start = System.nanoTime();
            IOException exception = assertThrows(IOException.class,
                    () -> downloader.downloadTo(tempDirectory, TEST_FILE_NAME, false));

            assertTrue(exception.getMessage().startsWith("Timed out downloading"), exception.getMessage());
            assertTrue(Duration.ofNanos(System.nanoTime() - start).compareTo(Duration.ofSeconds(10)) < 0);
        } finally {
            released.countDown();
            server.stop(0);
        }
    }
}
