package com.example.urlshortener.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.urlshortener.config.AppProperties;
import com.example.urlshortener.config.PortalProperties;
import com.example.urlshortener.persistence.AccountRepository;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.crypto.password.PasswordEncoder;

class AccountServiceTest {

    private final AccountRepository accounts = mock(AccountRepository.class);
    private final PasswordEncoder encoder = mock(PasswordEncoder.class);
    private final JavaMailSender sender = mock(JavaMailSender.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<JavaMailSender> mail = mock(ObjectProvider.class);
    private final PortalProperties portal = new PortalProperties(new PortalProperties.Admin("Admin@Trimme.test", "initial-pass-1"),
            new PortalProperties.Accounts("admin123"), new PortalProperties.Keys(Duration.ofDays(7)),
            new PortalProperties.Guest(true, Duration.ofHours(2), 1, 20, 10, ""));
    private final AccountService service = new AccountService(accounts, encoder, mail, portal,
            new AppProperties("sandbox", "https://trimme.test"));

    AccountServiceTest() {
        when(mail.getIfAvailable()).thenReturn(sender);
        when(encoder.encode(anyString())).thenReturn("hash");
        when(accounts.insertAccount(anyString(), anyString(), anyString(), any(), anyBoolean()))
                .thenReturn(Optional.of(UUID.randomUUID()));
    }

    @Test
    void createsAClientAndSendsTheTemporaryPassword() {
        AccountService.Result result = service.createClient(" Team A ", "Team@Example.com");
        assertThat(result.ok()).isTrue();
        assertThat(result.created()).isEqualTo(AccountService.Created.MAIL_SENT);
        verify(accounts).insertAccount("Team A", "team@example.com", "hash", Role.CLIENT, true);
        verify(sender).send(any(SimpleMailMessage.class));
    }

    @Test
    void anUnreachableMailServerDoesNotBlockTheClient() {
        doThrow(new MailSendException("down")).when(sender).send(any(SimpleMailMessage.class));
        AccountService.Result result = service.createClient("Team B", "b@example.com");
        assertThat(result.ok()).isTrue();
        assertThat(result.created()).isEqualTo(AccountService.Created.MAIL_FAILED);
    }

    @Test
    void refusesBadInputAndDuplicateEmails() {
        assertThat(service.createClient("", "x@example.com").ok()).isFalse();
        assertThat(service.createClient("Team", "not-an-email").ok()).isFalse();
        when(accounts.emailExists("dup@example.com")).thenReturn(true);
        assertThat(service.createClient("Team", "dup@example.com").problem()).contains("exists");
    }

    @Test
    void takesTheNextFreeTeamName() {
        when(accounts.insertAccount(eq("Team"), anyString(), anyString(), any(), anyBoolean())).thenReturn(Optional.empty());
        assertThat(service.createClient("Team", "t@example.com").ok()).isTrue();
        verify(accounts).insertAccount("Team (2)", "t@example.com", "hash", Role.CLIENT, true);
    }

    @Test
    void ensureAdminCreatesTheConfiguredAdminOnce() {
        service.ensureAdmin();
        verify(accounts).insertAccount("admin", "admin@trimme.test", "hash", Role.ADMIN, true);
        when(accounts.emailExists("admin@trimme.test")).thenReturn(true);
        service.ensureAdmin();
        verify(accounts).insertAccount(anyString(), anyString(), anyString(), eq(Role.ADMIN), anyBoolean());
    }

    @Test
    void changePasswordStoresOnlyAcceptedPasswords() {
        UUID id = UUID.randomUUID();
        assertThat(service.changePassword(id, "short", "short")).isNotEmpty();
        verify(accounts, never()).updatePassword(any(), anyString());
        assertThat(service.changePassword(id, "a-long-enough-pass", "a-long-enough-pass")).isEmpty();
        verify(accounts).updatePassword(id, "hash");
    }
}
