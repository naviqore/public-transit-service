package org.naviqore.utils.network;

import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Downloading files from a specified URL. Ensures that the directory exists before downloading and provides an option
 * to overwrite existing files. A download has to connect and receive the response headers within a minute and be done
 * within half an hour, so that a connection that stalls does not hold up whoever waits for it, such as an update of a
 * schedule; a large file such as the GTFS feed of a country takes a few minutes even on a slow connection.
 */
@Slf4j
public final class FileDownloader {

    private static final Duration RESPONSE_TIMEOUT = Duration.ofMinutes(1);
    private static final Duration DOWNLOAD_TIMEOUT = Duration.ofMinutes(30);

    private final HttpClient httpClient;
    private final URI url;
    private final Duration responseTimeout;
    private final Duration timeout;

    /**
     * Constructs a new FileDownloader for the specified URL.
     *
     * @param url the URL to download the file from
     */
    public FileDownloader(String url) {
        this(HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.ALWAYS)
                .connectTimeout(RESPONSE_TIMEOUT)
                .build(), URI.create(url));
    }

    /**
     * Constructs a new FileDownloader for the specified URL and HttpClient.
     *
     * @param httpClient the HttpClient to use for the request
     * @param url        the URI to download the file from
     */
    FileDownloader(HttpClient httpClient, URI url) {
        this(httpClient, url, RESPONSE_TIMEOUT, DOWNLOAD_TIMEOUT);
    }

    /**
     * Constructs a new FileDownloader for the specified URL and HttpClient, which downloads within the given times.
     *
     * @param httpClient      the HttpClient to use for the request
     * @param url             the URI to download the file from
     * @param responseTimeout the time to receive the response headers within
     * @param timeout         the time to download the file within
     */
    FileDownloader(HttpClient httpClient, URI url, Duration responseTimeout, Duration timeout) {
        this.httpClient = httpClient;
        this.url = url;
        this.responseTimeout = responseTimeout;
        this.timeout = timeout;
    }

    /**
     * Downloads a file to the specified directory with the given file name. If the file already exists, it will be
     * overwritten if the overwrite parameter is true. Ensures that the directory exists before downloading.
     *
     * @param directory the directory to download the file to
     * @param fileName  the name of the file to be saved
     * @param overwrite whether to overwrite the file if it already exists
     * @throws IOException          if an I/O error occurs, or the download is not done in time
     * @throws InterruptedException if the download is interrupted
     */
    public void downloadTo(Path directory, String fileName,
                           boolean overwrite) throws IOException, InterruptedException {
        ensureDirectory(directory);
        Path filePath = directory.resolve(fileName);

        if (shouldDownload(filePath, overwrite)) {
            downloadFile(filePath, overwrite);
        } else {
            log.debug("Dataset already exists: {}", filePath);
        }
    }

    // checks if the file should be downloaded based on its existence and the overwrite flag
    private boolean shouldDownload(Path filePath, boolean overwrite) {
        return Files.notExists(filePath) || overwrite;
    }

    // downloads the file from the URL to the specified path, within the timeout
    private void downloadFile(Path filePath, boolean overwrite) throws IOException, InterruptedException {
        if (Files.exists(filePath) && overwrite) {
            log.info("Overwriting existing file: {}", filePath);
            Files.delete(filePath);
        }
        log.info("Downloading file: {}", url);
        // the request has no timeout, as from JDK 26 on that holds for the body as well: the headers are awaited apart
        HttpRequest request = HttpRequest.newBuilder().uri(url).build();
        CompletableFuture<Void> headers = new CompletableFuture<>();
        HttpResponse.BodyHandler<Path> toFile = responseInfo -> {
            headers.complete(null);
            return HttpResponse.BodyHandlers.ofFile(filePath).apply(responseInfo);
        };
        long deadline = System.nanoTime() + timeout.toNanos();
        CompletableFuture<HttpResponse<Path>> download = httpClient.sendAsync(request, toFile);
        HttpResponse<Path> response;
        try {
            // the download may fail before the headers arrive
            CompletableFuture.anyOf(headers, download).get(responseTimeout.toNanos(), TimeUnit.NANOSECONDS);
            response = download.get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            download.cancel(true);
            Files.deleteIfExists(filePath);
            String waited = "the headers did not arrive within " + responseTimeout + " or the file within " + timeout;
            throw new IOException("Timed out downloading " + url + ": " + waited + ".", e);
        } catch (InterruptedException e) {
            download.cancel(true);
            Files.deleteIfExists(filePath);
            throw e;
        } catch (ExecutionException e) {
            Files.deleteIfExists(filePath);
            throw new IOException("Failed to download " + url + ".", e.getCause());
        }

        if (response.statusCode() == 200) {
            log.info("Dataset downloaded successfully to: {}", filePath);
        } else {
            log.error("Download failed, HTTP status code: {}", response.statusCode());
            Files.deleteIfExists(filePath);
        }
    }

    // ensures that the specified directory exists
    private void ensureDirectory(Path directory) throws IOException {
        if (Files.notExists(directory)) {
            Files.createDirectories(directory);
            log.info("Directory created: {}", directory);
        }
    }
}
