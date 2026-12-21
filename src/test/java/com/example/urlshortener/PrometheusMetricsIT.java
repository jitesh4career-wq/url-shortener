package com.example.urlshortener;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.urlshortener.domain.GuestService;
import java.net.http.HttpResponse;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.TestConstructor;

/**
 * Reads the real Prometheus output, so a metric name that the Prometheus client changes (for example by dropping a
 * reserved suffix such as {@code _created}) fails the build instead of leaving a dashboard panel empty.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class PrometheusMetricsIT {

    /** Names the Grafana dashboard, the alerts and the README rely on. */
    private static final List<String> DOCUMENTED = List.of(
            "urls_shortened_total",
            "urls_redirects_total",
            "urls_redirect_seconds_count",
            "urls_cache_requests_total",
            "portal_guest_signups_total");

    @LocalServerPort
    private int port;

    private final GuestService guests;

    PrometheusMetricsIT(GuestService guests) {
        this.guests = guests;
    }

    @Test
    void documentedMetricNamesArePublished() throws Exception {
        ApiCalls api = new ApiCalls(port);
        HttpResponse<String> created = api.create(ApiCalls.KEY, "https://example.com/metrics-check");
        assertThat(created.statusCode()).isEqualTo(201);
        assertThat(api.call("GET", "/" + ApiCalls.code(created.body()), null, null).statusCode()).isEqualTo(302);
        guests.create();

        HttpResponse<String> scrape = api.call("GET", "/actuator/prometheus", null, null);
        assertThat(scrape.statusCode()).isEqualTo(200);
        List<String> names = scrape.body().lines()
                .filter(line -> !line.startsWith("#") && !line.isBlank())
                .map(line -> line.split("[{ ]", 2)[0])
                .distinct()
                .toList();

        assertThat(names).containsAll(DOCUMENTED);
        assertThat(names).as("names the Prometheus client produced from the old *.created counters")
                .doesNotContain("urls_total", "portal_guests_total");
    }
}
