package com.example.urlshortener.domain;

import com.example.urlshortener.config.AppProperties;
import com.example.urlshortener.config.PortalProperties;
import com.example.urlshortener.persistence.AccountRepository;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/** Client accounts: created by the admin with a temporary password, which the client must replace. */
@Service
public class AccountService {

    private static final Logger LOG = LoggerFactory.getLogger(AccountService.class);
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]{1,64}@[^@\\s]+\\.[^@\\s]+$");

    /** Result of creating a client. */
    public enum Created { MAIL_SENT, MAIL_FAILED }

    private final AccountRepository accounts;
    private final PasswordEncoder encoder;
    private final ObjectProvider<JavaMailSender> mail;
    private final PortalProperties portal;
    private final AppProperties app;

    public AccountService(AccountRepository accounts, PasswordEncoder encoder, ObjectProvider<JavaMailSender> mail,
                          PortalProperties portal, AppProperties app) {
        this.accounts = accounts;
        this.encoder = encoder;
        this.mail = mail;
        this.portal = portal;
        this.app = app;
    }

    /** Creates the admin from configuration if no account has that email. Does nothing when no admin is configured. */
    public void ensureAdmin() {
        String email = normalize(portal.admin().email());
        if (email.isEmpty() || portal.admin().initialPassword().isEmpty()) {
            LOG.warn("No portal admin configured (app.admin.email / app.admin.initial-password)");
            return;
        }
        if (!accounts.emailExists(email)) {
            insertWithFreeName("admin", email, encoder.encode(portal.admin().initialPassword()), Role.ADMIN);
            LOG.info("Portal admin account created; it must choose a new password at the first sign-in");
        }
    }

    /** Validates and creates a client; returns the reasons it was refused, or empty and the mail outcome. */
    public Result createClient(String name, String email) {
        String cleanName = name == null ? "" : name.strip();
        String cleanEmail = normalize(email);
        if (cleanName.isEmpty() || cleanName.length() > 80) {
            return Result.refused("Enter a team name of 1 to 80 characters.");
        }
        if (!EMAIL.matcher(cleanEmail).matches() || cleanEmail.length() > 254) {
            return Result.refused("Enter a valid email address.");
        }
        if (accounts.emailExists(cleanEmail)) {
            return Result.refused("An account with this email exists already.");
        }
        insertWithFreeName(cleanName, cleanEmail, encoder.encode(portal.accounts().tempPassword()), Role.CLIENT);
        return Result.created(sendWelcome(cleanEmail) ? Created.MAIL_SENT : Created.MAIL_FAILED);
    }

    public boolean disable(UUID clientId) {
        return accounts.disableClient(clientId);
    }

    /** Checks the password rules; on success stores the new password and clears the must-change flag. */
    public List<String> changePassword(UUID clientId, String password, String confirmation) {
        List<String> problems = PasswordPolicy.check(password, confirmation, portal.accounts().tempPassword());
        if (problems.isEmpty()) {
            accounts.updatePassword(clientId, encoder.encode(password));
        }
        return problems;
    }

    private void insertWithFreeName(String name, String email, String hash, Role role) {
        Optional<UUID> id = accounts.insertAccount(name, email, hash, role, true);
        for (int i = 2; id.isEmpty() && i < 100; i++) {
            id = accounts.insertAccount(name + " (" + i + ")", email, hash, role, true);
        }
        if (id.isEmpty()) {
            throw new IllegalStateException("No free client name");
        }
    }

    private boolean sendWelcome(String email) {
        JavaMailSender sender = mail.getIfAvailable();
        if (sender == null) {
            LOG.warn("No mail server configured; the temporary password email was not sent");
            return false;
        }
        SimpleMailMessage message = new SimpleMailMessage();
        message.setTo(email);
        message.setFrom("no-reply@" + app.baseHost());
        message.setSubject("Your TrimMe portal account");
        message.setText("A TrimMe portal account was created for you.\n\nSign in at " + app.publicBaseUrl()
                + "/admin/login with this email and the temporary password: " + portal.accounts().tempPassword()
                + "\n\nYou will choose your own password at the first sign-in.\n");
        try {
            sender.send(message);
            return true;
        } catch (MailException e) {
            LOG.warn("The temporary password email could not be sent: {}", e.getClass().getSimpleName());
            return false;
        }
    }

    static String normalize(String email) {
        return email == null ? "" : email.strip().toLowerCase(Locale.ROOT);
    }

    /**
     * Outcome of a create request.
     *
     * @param problem why it was refused, or null
     * @param created the mail outcome when it was created, or null
     */
    public record Result(String problem, Created created) {

        static Result refused(String problem) {
            return new Result(problem, null);
        }

        static Result created(Created created) {
            return new Result(null, created);
        }

        public boolean ok() {
            return problem == null;
        }
    }
}
