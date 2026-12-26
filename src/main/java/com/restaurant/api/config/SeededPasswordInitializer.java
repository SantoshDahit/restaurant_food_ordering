package com.restaurant.api.config;

import com.restaurant.api.constant.UserRole;
import com.restaurant.api.entity.User;
import com.restaurant.api.repository.user.UserJpaRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import java.util.List;
import java.util.UUID;

/**
 * The V6/V7 migrations seed accounts whose password is public in this repo.
 * Outside local development, replace it before anyone can use it: the platform
 * admin gets {@code SEED_ADMIN_PASSWORD}, demo accounts get
 * {@code SEED_DEMO_PASSWORD}. When a variable is unset, those accounts are locked
 * with a random password rather than left open.
 *
 * <p>Only accounts still on the seeded password are touched, so later password
 * changes are never overwritten.
 */
@Slf4j
@Component
@Profile("!loc")
@RequiredArgsConstructor
public class SeededPasswordInitializer {

    /** The exact hash inserted by V6/V7. Salted, so only seeded rows can ever match it. */
    private static final String SEEDED_HASH = "$2a$10$wEDsyK40EAAp7z8Au6DXouR2LQp4rPK1Qg9uIxlk9krb8YfnnADdO";
    private static final int MIN_LENGTH = 12;

    private final UserJpaRepository userJpaRepository;
    private final PasswordEncoder passwordEncoder;

    @Value("${security.seed.admin-password:}")
    private String adminPassword;

    @Value("${security.seed.demo-password:}")
    private String demoPassword;

    // Runs before the web server opens its port, and failures abort startup on
    // purpose: never serve traffic with the public password active.
    @PostConstruct
    void replaceSeededPasswords() {
        List<User> seeded = userJpaRepository.findByPasswordHash(SEEDED_HASH);
        if (seeded.isEmpty()) return;
        String adminHash = passwordEncoder.encode(resolve("SEED_ADMIN_PASSWORD", adminPassword));
        String demoHash = passwordEncoder.encode(resolve("SEED_DEMO_PASSWORD", demoPassword));
        seeded.forEach(user -> user.updatePassword(user.getRole() == UserRole.ADMIN ? adminHash : demoHash));
        userJpaRepository.saveAll(seeded);
        log.info("Replaced the public seeded password on {} account(s).", seeded.size());
    }

    private String resolve(String variable, String configured) {
        if (configured == null || configured.isBlank()) {
            log.warn("{} is not set; accounts still on the seeded password will be locked.", variable);
            return UUID.randomUUID().toString();
        }
        if (configured.length() < MIN_LENGTH) {
            throw new IllegalStateException(variable + " must be at least " + MIN_LENGTH + " characters");
        }
        return configured;
    }
}
