package com.example.urlshortener.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;
import java.io.IOException;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * Step definitions for the client portal scenarios (v1b). HUMAN-OWNED CONTRACT (policy CC-004): black-box HTTP
 * only, through {@link PortalClient} and {@link AcceptanceClient}. Cucumber creates a new instance per scenario.
 *
 * <p>The product's test configuration must set {@code app.admin.email} to {@link #ADMIN_EMAIL} and
 * {@code app.admin.initial-password} to {@link #ADMIN_INITIAL_PASSWORD}, keep the temporary client password at its
 * default {@code admin123}, and run with {@code app.environment=sandbox}. Mail delivery is not checked here, and an
 * unreachable mail server must not stop the admin from creating a client.
 */
public class PortalSteps {

    static final String ADMIN_EMAIL = "admin@trimme.test";
    static final String ADMIN_INITIAL_PASSWORD = "Acceptance-Admin-Initial-1";
    static final String TEMP_PASSWORD = "admin123";
    private static final String ADMIN_PASSWORD = "Acceptance-Admin-Changed-1";
    private static final Pattern FULL_KEY = Pattern.compile("tm_(test|live)_[A-Za-z0-9]{20,}");
    private static final AtomicInteger SEQ = new AtomicInteger();

    @LocalServerPort
    private int port;

    /** The user the scenario is about. */
    private PortalClient user;
    private String userEmail;
    private String userPassword;
    private PortalClient other;
    private PortalClient admin;
    private PortalClient.Page page;
    private PortalClient.Page firstError;
    private String key;
    private String oldKey;
    private String keyName;

    // ---------------------------------------------------------------- accounts

    @Given("the admin is signed in")
    public void adminSignedIn() throws IOException, InterruptedException {
        admin = signedInAdmin();
    }

    @When("the admin creates a client {string} with email {string}")
    public void adminCreatesClient(String name, String email) throws IOException, InterruptedException {
        page = admin.submit("/admin/clients", "/admin/clients", Map.of("name", name, "email", unique(email)));
        userEmail = unique(email);
    }

    @Then("the page lists the client {string}")
    public void pageListsClient(String email) throws IOException, InterruptedException {
        page = admin.get("/admin/clients");
        assertThat(page.body()).contains("data-email=\"" + unique(email) + "\"");
    }

    @When("{string} signs in with the temporary password")
    public void signsInWithTemporaryPassword(String email) throws IOException, InterruptedException {
        user = new PortalClient(port);
        page = signIn(user, unique(email), TEMP_PASSWORD);
    }

    @Given("a client account")
    public void clientAccount() throws IOException, InterruptedException {
        userEmail = createClient("account");
        user = new PortalClient(port);
        page = signIn(user, userEmail, TEMP_PASSWORD);
        userPassword = "Client-Password-" + SEQ.incrementAndGet();
        changePassword(user, userPassword);
        user.submit("/admin/keys", "/admin/logout", Map.of());
        user = new PortalClient(port);
    }

    @Given("a new client signed in with the temporary password")
    public void newClientWithTemporaryPassword() throws IOException, InterruptedException {
        userEmail = createClient("new");
        user = new PortalClient(port);
        page = signIn(user, userEmail, TEMP_PASSWORD);
    }

    @Given("a signed-in client")
    public void signedInClient() throws IOException, InterruptedException {
        user = signedInClientSession();
    }

    @Given("another signed-in client")
    public void anotherSignedInClient() throws IOException, InterruptedException {
        other = signedInClientSession();
    }

    @Given("a signed-in client with an API key")
    public void signedInClientWithKey() throws IOException, InterruptedException {
        signedInClientWithNamedKey("main");
    }

    @Given("a signed-in client with an API key named {string}")
    public void signedInClientWithNamedKey(String name) throws IOException, InterruptedException {
        user = signedInClientSession();
        generateKey(name);
        key = shownKey(page);
    }

    @When("the admin disables that client")
    public void adminDisablesClient() throws IOException, InterruptedException {
        admin = signedInAdmin();
        PortalClient.Page list = admin.get("/admin/clients");
        String action = only(PortalClient.actionsInRow(list.body(), "data-email=\"" + userEmail + "\""), "/disable");
        page = admin.submit("/admin/clients", action, Map.of());
    }

    // ---------------------------------------------------------------- sign in and out

    @When("a visitor opens {string}")
    public void visitorOpens(String path) throws IOException, InterruptedException {
        page = new PortalClient(port).get(path);
    }

    @When("they open {string}")
    public void theyOpen(String path) throws IOException, InterruptedException {
        page = user.get(path);
    }

    @When("the other client opens {string}")
    public void otherOpens(String path) throws IOException, InterruptedException {
        page = other.get(path);
    }

    @When("they set the new password {string}")
    public void setNewPassword(String password) throws IOException, InterruptedException {
        page = changePassword(user, password);
    }

    @When("they sign in with the password {string}")
    public void signInWithPassword(String password) throws IOException, InterruptedException {
        page = signIn(new PortalClient(port), userEmail, password);
        firstError = page;
    }

    @When("{string} signs in with the password {string}")
    public void someoneSignsIn(String email, String password) throws IOException, InterruptedException {
        page = signIn(new PortalClient(port), email, password);
    }

    @When("they sign in with a wrong password {int} times")
    public void wrongPasswordTimes(int times) throws IOException, InterruptedException {
        for (int i = 0; i < times; i++) {
            signIn(new PortalClient(port), userEmail, "wrong-password-" + i);
        }
    }

    @When("they sign in with their correct password")
    public void signInCorrectly() throws IOException, InterruptedException {
        user = new PortalClient(port);
        page = signIn(user, userEmail, userPassword);
    }

    @When("they sign out")
    public void signOut() throws IOException, InterruptedException {
        page = user.submit("/admin/keys", "/admin/logout", Map.of());
    }

    @When("they generate a key named {string} without a CSRF token")
    public void generateWithoutCsrf(String name) throws IOException, InterruptedException {
        page = user.post("/admin/keys", Map.of("name", name));
    }

    @Then("they are sent to the sign-in page")
    public void atSignIn() {
        assertThat(page.path()).as("final page").startsWith("/admin/login");
    }

    @Then("they are sent to the sign-in page with an error")
    public void atSignInWithError() {
        assertThat(page.path()).as("final page").startsWith("/admin/login").contains("error");
    }

    @Then("both sign-in errors look the same")
    public void errorsLookTheSame() {
        assertThat(withoutTokens(page.body())).isEqualTo(withoutTokens(firstError.body()));
    }

    @Then("they are sent to the change-password page")
    public void atChangePassword() {
        assertThat(page.path()).as("final page").startsWith("/admin/password");
    }

    @Then("the new password is refused")
    public void passwordRefused() throws IOException, InterruptedException {
        assertThat(user.get("/admin/keys").path()).as("keys page still needs a new password")
                .startsWith("/admin/password");
    }

    @Then("the page status is {int}")
    public void pageStatus(int status) {
        assertThat(page.firstStatus()).as("status of " + page.path()).isEqualTo(status);
    }

    @Then("the page status is {int} after redirects")
    public void pageStatusAfterRedirects(int status) {
        assertThat(page.status()).as("status of " + page.path()).isEqualTo(status);
    }

    @Then("the session cookie is HttpOnly")
    public void cookieHttpOnly() {
        assertThat(sessionCookie().toLowerCase(java.util.Locale.ROOT)).contains("httponly");
    }

    @Then("the session cookie has SameSite=Lax")
    public void cookieSameSite() {
        assertThat(sessionCookie().toLowerCase(java.util.Locale.ROOT)).contains("samesite=lax");
    }

    // ---------------------------------------------------------------- keys

    @When("they generate a key named {string}")
    public void generateKey(String name) throws IOException, InterruptedException {
        keyName = name;
        page = user.submit("/admin/keys", "/admin/keys", Map.of("name", name));
        key = FULL_KEY.matcher(page.body()).find() ? shownKey(page) : null;
    }

    @When("they renew the key {string}")
    public void renewKey(String name) throws IOException, InterruptedException {
        oldKey = key;
        String action = only(PortalClient.actionsInRow(user.get("/admin/keys").body(), keyRow(name)), "/renew");
        page = user.submit("/admin/keys", action, Map.of());
        key = shownKey(page);
    }

    @When("they revoke the key {string}")
    public void revokeKey(String name) throws IOException, InterruptedException {
        String action = only(PortalClient.actionsInRow(user.get("/admin/keys").body(), keyRow(name)), "/revoke");
        page = user.submit("/admin/keys", action, Map.of());
    }

    @When("the other client tries to revoke the key {string}")
    public void otherRevokes(String name) throws IOException, InterruptedException {
        String action = only(PortalClient.actionsInRow(user.get("/admin/keys").body(), keyRow(name)), "/revoke");
        page = other.submit("/admin/keys", action, Map.of());
    }

    @Then("the page shows the new key once")
    public void showsNewKey() {
        assertThat(key).as("full key on the page").isNotNull().matches(FULL_KEY);
    }

    @Then("the page offers Copy and Download for {string}")
    public void offersCopyAndDownload(String fileName) {
        assertThat(page.body()).contains("id=\"copy-key\"", "id=\"download-key\"", fileName);
    }

    @Then("the page does not show the full key")
    public void doesNotShowKey() {
        assertThat(page.body()).doesNotContain(key);
    }

    @Then("the page lists the key {string} as {string}")
    public void listsKeyAs(String name, String status) {
        assertThat(PortalClient.rowTag(page.body(), keyRow(name))).contains("data-status=\"" + status + "\"");
    }

    @Then("the page does not list the key {string}")
    public void doesNotListKey(String name) {
        assertThat(page.body()).doesNotContain(keyRow(name));
    }

    @Then("the key can create a short link")
    public void keyWorks() throws IOException, InterruptedException {
        assertThat(shorten(key).statusCode()).as("create with the key").isEqualTo(201);
    }

    @Then("the new key can create a short link")
    public void newKeyWorks() throws IOException, InterruptedException {
        keyWorks();
    }

    @Then("the old key can still create a short link")
    public void oldKeyWorks() throws IOException, InterruptedException {
        assertThat(shorten(oldKey).statusCode()).as("create with the old key").isEqualTo(201);
    }

    @Then("the key is refused with {int}")
    public void keyRefused(int status) throws IOException, InterruptedException {
        assertThat(shorten(key).statusCode()).isEqualTo(status);
    }

    // ---------------------------------------------------------------- sandbox

    @Then("the page mentions {string}")
    public void pageMentions(String text) {
        assertThat(page.body().toLowerCase(java.util.Locale.ROOT)).contains(text.toLowerCase(java.util.Locale.ROOT));
    }

    @Then("the page links to {string}")
    public void pageLinksTo(String href) {
        assertThat(page.body()).contains("href=\"" + href + "\"");
    }

    // ---------------------------------------------------------------- helpers

    private PortalClient.Page signIn(PortalClient browser, String email, String password)
            throws IOException, InterruptedException {
        return browser.submit("/admin/login", "/admin/login", Map.of("username", email, "password", password));
    }

    private PortalClient.Page changePassword(PortalClient browser, String password)
            throws IOException, InterruptedException {
        return browser.submit("/admin/password", "/admin/password",
                Map.of("newPassword", password, "confirmPassword", password));
    }

    /** The admin's first sign-in changes the initial password; later scenarios use the changed one. */
    private PortalClient signedInAdmin() throws IOException, InterruptedException {
        synchronized (PortalSteps.class) {
            PortalClient browser = new PortalClient(port);
            PortalClient.Page signedIn = signIn(browser, ADMIN_EMAIL, ADMIN_PASSWORD);
            if (signedIn.isAt("/admin/login")) {
                browser = new PortalClient(port);
                signedIn = signIn(browser, ADMIN_EMAIL, ADMIN_INITIAL_PASSWORD);
                assertThat(signedIn.path()).as("admin first sign-in").startsWith("/admin/password");
                changePassword(browser, ADMIN_PASSWORD);
            }
            return browser;
        }
    }

    /** Creates a client through the admin pages and returns its email. */
    private String createClient(String label) throws IOException, InterruptedException {
        String email = label + "-" + SEQ.incrementAndGet() + "-" + System.nanoTime() + "@example.test";
        PortalClient adminBrowser = admin != null ? admin : signedInAdmin();
        adminBrowser.submit("/admin/clients", "/admin/clients", Map.of("name", "Team " + label, "email", email));
        return email;
    }

    private PortalClient signedInClientSession() throws IOException, InterruptedException {
        String email = createClient("client");
        PortalClient browser = new PortalClient(port);
        signIn(browser, email, TEMP_PASSWORD);
        String password = "Client-Password-" + SEQ.incrementAndGet();
        changePassword(browser, password);
        if (user == null) {
            userEmail = email;
            userPassword = password;
        }
        return browser;
    }

    private HttpResponse<String> shorten(String apiKey) throws IOException, InterruptedException {
        return new AcceptanceClient(port).withKey(apiKey)
                .post("/api/v1/urls", AcceptanceClient.shortenJson("https://example.com/portal-" + SEQ.incrementAndGet()));
    }

    private String sessionCookie() {
        List<String> set = page.setCookies().stream()
                .filter(c -> !c.toLowerCase(java.util.Locale.ROOT).contains("max-age=0")).toList();
        return set.stream().filter(c -> c.toLowerCase(java.util.Locale.ROOT).contains("session")).findFirst()
                .or(() -> set.stream().findFirst()).orElseThrow(() -> new AssertionError("sign-in set no cookie"));
    }

    private static String shownKey(PortalClient.Page shown) {
        Matcher m = FULL_KEY.matcher(shown.body());
        if (!m.find()) {
            throw new AssertionError("No full key on the page: " + PortalClient.snippet(shown.body()));
        }
        return m.group();
    }

    private static String keyRow(String name) {
        return "data-key-name=\"" + name + "\"";
    }

    private static String only(List<String> actions, String part) {
        return actions.stream().filter(a -> a.contains(part)).findFirst()
                .orElseThrow(() -> new AssertionError("No form action with " + part + " in " + actions));
    }

    private static String withoutTokens(String html) {
        return html.replaceAll("value=\"[^\"]*\"", "value=\"\"").replaceAll("content=\"[^\"]*\"", "content=\"\"");
    }

    /** Emails in the feature files are made unique per run, so scenarios can be repeated on one database. */
    private static String unique(String email) {
        return email.replace("@", "+" + RUN + "@");
    }

    private static final String RUN = Long.toString(System.currentTimeMillis(), 36);
}
