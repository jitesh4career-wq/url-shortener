package com.example.urlshortener;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/** Production: no Swagger, no guests, whatever the guest setting says. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "app.environment=prod", "app.base-url=https://trimme.test", "app.security.bootstrap-client-key=", "app.guest.enabled=true"})
class ProdPortalIT {

    @LocalServerPort
    private int port;

    @Test
    void swaggerAndGuestsAreOffInProduction() throws Exception {
        ApiCalls api = new ApiCalls(port);
        assertThat(api.call("GET", "/swagger-ui.html", null, null).statusCode()).isEqualTo(404);
        assertThat(api.call("GET", "/v3/api-docs", null, null).statusCode()).isEqualTo(404);
        HttpResponse<String> login = api.call("GET", "/admin/login", null, null);
        assertThat(login.statusCode()).isEqualTo(200);
        assertThat(login.body()).contains("Sign in").doesNotContain("Try as guest");
    }

    @Test
    void portalPagesNeedASignIn() throws Exception {
        HttpResponse<String> keys = new ApiCalls(port).call("GET", "/admin/keys", null, null);
        assertThat(keys.statusCode()).isEqualTo(302);
        assertThat(keys.headers().firstValue("Location")).hasValueSatisfying(l -> assertThat(l).endsWith("/admin/login"));
    }
}
