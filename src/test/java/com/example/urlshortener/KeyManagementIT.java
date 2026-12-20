package com.example.urlshortener;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.urlshortener.domain.KeyService;
import com.example.urlshortener.domain.KeyView;
import com.example.urlshortener.domain.Role;
import com.example.urlshortener.persistence.AccountRepository;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.TestConstructor;

/** Key generate, renew (old key keeps working) and revoke, always scoped to the owning client. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class KeyManagementIT {

    @LocalServerPort
    private int port;

    private final KeyService keys;
    private final AccountRepository accounts;

    KeyManagementIT(KeyService keys, AccountRepository accounts) {
        this.keys = keys;
        this.accounts = accounts;
    }

    @Test
    void renewKeepsTheOldKeyUntilTheOverlapEndsAndRevokeIsImmediate() throws Exception {
        UUID client = newClient("renew");
        ApiCalls api = new ApiCalls(port);
        KeyService.Outcome first = keys.generate(client, "checkout");
        assertThat(first.ok()).isTrue();
        assertThat(keys.generate(client, "checkout").problem()).contains("already");
        assertThat(api.create(first.key().plainKey(), "https://example.com/r").statusCode()).isEqualTo(201);

        UUID firstId = keys.list(client).get(0).id();
        KeyService.Outcome renewed = keys.renew(client, firstId).orElseThrow();
        assertThat(renewed.name()).isEqualTo("checkout");
        assertThat(api.create(first.key().plainKey(), "https://example.com/r2").statusCode()).isEqualTo(201);
        assertThat(api.create(renewed.key().plainKey(), "https://example.com/r3").statusCode()).isEqualTo(201);

        List<KeyView> list = keys.list(client);
        assertThat(list).hasSize(2).allMatch(KeyView::active);
        assertThat(list).filteredOn(k -> k.name().equals("checkout")).hasSize(1);
        assertThat(list).filteredOn(k -> k.endsAt() != null).hasSize(1);

        assertThat(keys.revoke(client, firstId)).isTrue();
        assertThat(api.create(first.key().plainKey(), "https://example.com/r4").statusCode()).isEqualTo(401);
    }

    @Test
    void aClientCannotTouchAnotherClientsKeys() {
        UUID owner = newClient("owner");
        UUID other = newClient("other");
        keys.generate(owner, "main");
        UUID keyId = keys.list(owner).get(0).id();
        assertThat(keys.revoke(other, keyId)).isFalse();
        assertThat(keys.renew(other, keyId)).isEmpty();
        assertThat(keys.list(owner).get(0).active()).isTrue();
        assertThat(keys.generate(owner, " ").ok()).isFalse();
    }

    @Test
    void disabledClientsKeysStopWorking() throws Exception {
        UUID client = newClient("disabled");
        KeyService.Outcome key = keys.generate(client, "main");
        assertThat(accounts.disableClient(client)).isTrue();
        assertThat(new ApiCalls(port).create(key.key().plainKey(), "https://example.com/d").statusCode()).isEqualTo(401);
    }

    private UUID newClient(String label) {
        String unique = label + "-" + UUID.randomUUID();
        return accounts.insertAccount(unique, unique + "@example.test", "x", Role.CLIENT, false).orElseThrow();
    }

}
