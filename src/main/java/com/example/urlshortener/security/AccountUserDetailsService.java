package com.example.urlshortener.security;

import com.example.urlshortener.persistence.AccountRepository;
import com.example.urlshortener.persistence.AccountRow;
import java.time.Clock;
import java.util.Locale;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

/** Loads ADMIN and CLIENT accounts by email for the sign-in form; guests can never sign in with a password. */
@Service
public class AccountUserDetailsService implements UserDetailsService {

    private final AccountRepository accounts;
    private final Clock clock;

    public AccountUserDetailsService(AccountRepository accounts, Clock clock) {
        this.accounts = accounts;
        this.clock = clock;
    }

    @Override
    public UserDetails loadUserByUsername(String username) {
        String email = username == null ? "" : username.strip().toLowerCase(Locale.ROOT);
        AccountRow row = accounts.findSignInAccount(email).orElseThrow(() -> new UsernameNotFoundException("unknown"));
        boolean locked = row.lockedUntil() != null && row.lockedUntil().isAfter(clock.instant());
        return new PortalUser(row.id(), row.email(), row.role(), row.passwordHash(), row.mustChangePassword(), locked,
                row.disabledAt() == null, null);
    }
}
