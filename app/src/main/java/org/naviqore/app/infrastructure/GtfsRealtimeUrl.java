package org.naviqore.app.infrastructure;

import org.jspecify.annotations.Nullable;
import org.naviqore.gtfs.realtime.GtfsRealtimeReader;
import org.naviqore.service.repo.RealtimeRepository;
import org.naviqore.timetable.model.Timetable;
import org.naviqore.timetable.realtime.RealtimeUpdate;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.zip.GZIPInputStream;

/**
 * Reads the GTFS Realtime feed of trip updates from a URL, each time it is asked for the current update. The download
 * has to be done within a timeout, so that a connection that stalls does not hold up the updates.
 */
public class GtfsRealtimeUrl implements RealtimeRepository {

    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    private final URI url;
    private final @Nullable String authorization;
    private final Duration timeout;
    private final HttpClient httpClient;

    /**
     * @param url           the URL of the feed.
     * @param authorization the value of the Authorization header of the requests, such as a bearer token, or null if
     *                      the feed needs none.
     */
    public GtfsRealtimeUrl(String url, @Nullable String authorization) {
        this(url, authorization, TIMEOUT);
    }

    /**
     * @param timeout the time to connect and the time to download the feed within.
     */
    GtfsRealtimeUrl(String url, @Nullable String authorization, Duration timeout) {
        this.url = URI.create(url);
        this.authorization = authorization;
        this.timeout = timeout;
        this.httpClient = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(timeout)
                .build();
    }

    @Override
    public RealtimeUpdate get(Timetable timetable) throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(url).timeout(timeout).header("Accept-Encoding", "gzip");
        if (authorization != null) {
            request.header("Authorization", authorization);
        }

        // the timeout of the request holds until the headers arrive, that of the future for the whole body too
        CompletableFuture<HttpResponse<byte[]>> download = httpClient.sendAsync(request.build(),
                HttpResponse.BodyHandlers.ofByteArray());
        HttpResponse<byte[]> response;
        try {
            response = download.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            download.cancel(true);
            throw new IOException("Timed out reading the GTFS Realtime feed " + url + " after " + timeout + ".", e);
        } catch (InterruptedException e) {
            download.cancel(true);
            throw e;
        } catch (ExecutionException e) {
            throw new IOException("Failed to read the GTFS Realtime feed " + url + ".", e.getCause());
        }

        if (response.statusCode() != 200) {
            throw new IOException(
                    "Failed to read the GTFS Realtime feed " + url + ", HTTP status code: " + response.statusCode());
        }
        String encoding = response.headers().firstValue("Content-Encoding").orElse("");
        InputStream body = new ByteArrayInputStream(response.body());
        try (InputStream feed = "gzip".equalsIgnoreCase(encoding) ? new GZIPInputStream(body) : body) {
            return new GtfsRealtimeReader().read(feed, timetable);
        }
    }

}
