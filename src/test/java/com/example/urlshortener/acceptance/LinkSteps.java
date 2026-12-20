package com.example.urlshortener.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import io.cucumber.java.Before;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;
import java.io.IOException;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * Step definitions for the link API scenarios. HUMAN-OWNED CONTRACT (policy CC-004): black-box HTTP only,
 * through {@link AcceptanceClient}. Cucumber creates a new instance for every scenario.
 */
public class LinkSteps {

    private static final String URLS = "/api/v1/urls";

    @LocalServerPort
    private int port;

    private AcceptanceClient client;
    private HttpResponse<String> response;
    private final List<String> codes = new ArrayList<>();
    private final List<String> shortUrls = new ArrayList<>();

    @Before
    public void newClient() {
        client = new AcceptanceClient(port);
    }

    // ---- who is calling ----

    @Given("a client with a valid sandbox API key")
    public void clientWithValidKey() {
        client = new AcceptanceClient(port);
    }

    @Given("a caller without an API key")
    public void callerWithoutKey() {
        client = new AcceptanceClient(port).anonymous();
    }

    @Given("a caller with the API key {string}")
    public void callerWithKey(String key) {
        client = new AcceptanceClient(port).withKey(key);
    }

    // ---- create ----

    @When("the client shortens {string}")
    public void shorten(String url) throws IOException, InterruptedException {
        remember(client.post(URLS, AcceptanceClient.shortenJson(url)));
    }

    @When("the client shortens {string} with alias {string}")
    public void shortenWithAlias(String url, String alias) throws IOException, InterruptedException {
        remember(client.post(URLS, "{\"url\":\"" + url + "\",\"alias\":\"" + alias + "\"}"));
    }

    @When("the client shortens {string} with an alias of {int} characters")
    public void shortenWithLongAlias(String url, int length) throws IOException, InterruptedException {
        shortenWithAlias(url, "x".repeat(length));
    }

    @When("the client shortens a URL of {int} characters")
    public void shortenLongUrl(int length) throws IOException, InterruptedException {
        String prefix = "https://example.com/";
        shorten(prefix + "x".repeat(Math.max(0, length - prefix.length())));
    }

    @When("the client shortens {string} with an expiry of {int} second(s)")
    public void shortenWithExpiry(String url, int seconds) throws IOException, InterruptedException {
        remember(client.post(URLS, "{\"url\":\"" + url + "\",\"expiresInSeconds\":" + seconds + "}"));
    }

    @Given("the client has shortened {string}")
    public void hasShortened(String url) throws IOException, InterruptedException {
        shorten(url);
        assertThat(response.statusCode()).as("create %s", url).isEqualTo(201);
    }

    @When("the client shortens that short link")
    public void shortenTheShortLink() throws IOException, InterruptedException {
        assertThat(shortUrls).as("a short link created earlier in this scenario").isNotEmpty();
        remember(client.post(URLS, AcceptanceClient.shortenJson(shortUrls.get(shortUrls.size() - 1))));
    }

    @Given("the client has shortened {string} with alias {string}")
    public void hasShortenedWithAlias(String url, String alias) throws IOException, InterruptedException {
        shortenWithAlias(url, alias);
        assertThat(response.statusCode()).as("create %s with alias %s", url, alias).isEqualTo(201);
    }

    @Given("the client has shortened {string} with an expiry of {int} second(s)")
    public void hasShortenedWithExpiry(String url, int seconds) throws IOException, InterruptedException {
        shortenWithExpiry(url, seconds);
        assertThat(response.statusCode()).as("create %s with expiry", url).isEqualTo(201);
    }

    // ---- use and manage ----

    @When("someone opens the short link")
    public void openShortLink() throws IOException, InterruptedException {
        response = client.anonymous().get("/" + lastCode());
    }

    @When("someone opens the short link {int} times")
    public void openShortLinkTimes(int times) throws IOException, InterruptedException {
        for (int i = 0; i < times; i++) {
            openShortLink();
            assertThat(response.statusCode()).as("open %d", i + 1).isEqualTo(302);
        }
    }

    @Given("the short link has been opened")
    public void shortLinkHasBeenOpened() throws IOException, InterruptedException {
        openShortLinkTimes(1);
    }

    @When("someone opens {string}")
    public void openPath(String path) throws IOException, InterruptedException {
        response = client.anonymous().get(path);
    }

    @When("the client reads the link details")
    public void readDetails() throws IOException, InterruptedException {
        response = client.get(URLS + "/" + lastCode());
    }

    @When("the client reads the details of code {string}")
    public void readDetailsOf(String code) throws IOException, InterruptedException {
        response = client.get(URLS + "/" + code);
    }

    @When("the client deletes the short link")
    public void deleteShortLink() throws IOException, InterruptedException {
        response = client.delete(URLS + "/" + lastCode());
    }

    @When("the client deletes code {string}")
    public void deleteCode(String code) throws IOException, InterruptedException {
        response = client.delete(URLS + "/" + code);
    }

    @When("the client changes the target to {string}")
    public void changeTarget(String url) throws IOException, InterruptedException {
        response = client.patch(URLS + "/" + lastCode(), AcceptanceClient.shortenJson(url));
    }

    @When("the client changes the target of code {string} to {string}")
    public void changeTargetOf(String code, String url) throws IOException, InterruptedException {
        response = client.patch(URLS + "/" + code, AcceptanceClient.shortenJson(url));
    }

    @When("{int} second(s) pass(es)")
    public void secondsPass(int seconds) throws InterruptedException {
        Thread.sleep(seconds * 1000L + 500L);
    }

    // ---- checks ----

    @Then("the response status is {int}")
    public void statusIs(int status) {
        assertThat(response.statusCode()).as("status; body: %s", response.body()).isEqualTo(status);
    }

    @Then("the response is a problem detail")
    public void isProblemDetail() {
        assertThat(response.headers().firstValue("Content-Type"))
                .hasValueSatisfying(ct -> assertThat(ct).startsWith("application/problem+json"));
    }

    @Then("the response shows no internal details")
    public void noInternalDetails() {
        assertThat(response.body()).doesNotContain("Exception").doesNotContain("at com.");
    }

    @Then("the code has 7 letters or digits")
    public void codeIsGenerated() {
        assertThat(lastCode()).matches("[A-Za-z0-9]{7}");
    }

    @Then("the code is {string}")
    public void codeIs(String expected) {
        assertThat(AcceptanceClient.field(response.body(), "code")).isEqualTo(expected);
    }

    @Then("the code is unchanged")
    public void codeUnchanged() {
        assertThat(AcceptanceClient.field(response.body(), "code")).isEqualTo(lastCode());
    }

    @Then("the short URL ends with the code")
    public void shortUrlEndsWithCode() {
        assertThat(AcceptanceClient.field(response.body(), "shortUrl")).endsWith("/" + lastCode());
    }

    @Then("the Location header ends with the code")
    public void locationEndsWithCode() {
        assertThat(response.headers().firstValue("Location"))
                .hasValueSatisfying(location -> assertThat(location).endsWith(lastCode()));
    }

    @Then("the Location header is {string}")
    public void locationIs(String expected) {
        assertThat(response.headers().firstValue("Location")).hasValue(expected);
    }

    @Then("the response field {string} is {string}")
    public void fieldIs(String name, String expected) {
        assertThat(AcceptanceClient.field(response.body(), name)).isEqualTo(expected);
    }

    @Then("the response contains the field {string}")
    public void containsField(String name) {
        assertThat(response.body()).contains("\"" + name + "\"");
    }

    @Then("the two short links have different codes")
    public void twoCodesDiffer() {
        assertThat(codes).hasSizeGreaterThanOrEqualTo(2);
        assertThat(codes.get(codes.size() - 1)).isNotEqualTo(codes.get(codes.size() - 2));
    }

    // ---- helpers ----

    private void remember(HttpResponse<String> r) {
        response = r;
        if (r.statusCode() == 201) {
            codes.add(AcceptanceClient.field(r.body(), "code"));
            shortUrls.add(AcceptanceClient.field(r.body(), "shortUrl"));
        }
    }

    private String lastCode() {
        assertThat(codes).as("a short link created earlier in this scenario").isNotEmpty();
        return codes.get(codes.size() - 1);
    }
}
