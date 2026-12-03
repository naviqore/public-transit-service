package org.naviqore.app.infrastructure;

import org.jspecify.annotations.Nullable;
import org.naviqore.gtfs.realtime.GtfsRealtimeReader;
import org.naviqore.service.repo.RealtimeRepository;
import org.naviqore.timetable.model.Timetable;
import org.naviqore.timetable.realtime.RealtimeUpdate;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.zip.GZIPInputStream;

/**
 * Reads the GTFS Realtime feed of trip updates from a URL, each time it is asked for the current update.
 */
public class GtfsRealtimeUrl implements RealtimeRepository {

    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    private final URI url;
    private final @Nullable String authorization;
    private final HttpClient httpClient;

    /**
     * @param url           the URL of the feed.
     * @param authorization the value of the Authorization header of the requests, such as a bearer token, or null if
     *                      the feed needs none.
     */
    public GtfsRealtimeUrl(String url, @Nullable String authorization) {
        this.url = URI.create(url);
        this.authorization = authorization;
        this.httpClient = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(TIMEOUT)
                .build();
    }

    @Override
    public RealtimeUpdate get(Timetable timetable) throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(url).timeout(TIMEOUT).header("Accept-Encoding", "gzip");
        if (authorization != null) {
            request.header("Authorization", authorization);
        }

        HttpResponse<InputStream> response = httpClient.send(request.build(),
                HttpResponse.BodyHandlers.ofInputStream());
        try (InputStream body = response.body()) {
            if (response.statusCode() != 200) {
                throw new IOException(
                        "Failed to read the GTFS Realtime feed " + url + ", HTTP status code: " + response.statusCode());
            }
            String encoding = response.headers().firstValue("Content-Encoding").orElse("");
            try (InputStream feed = "gzip".equalsIgnoreCase(encoding) ? new GZIPInputStream(body) : body) {
                return new GtfsRealtimeReader().read(feed, timetable);
            }
        }
    }

}
