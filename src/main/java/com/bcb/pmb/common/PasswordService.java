package com.bcb.pmb.common;

import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

/** Password hashing: BCrypt (salted, tunable work factor). */
@Service
public class PasswordService {

    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(10);

    public String hash(String raw) {
        return encoder.encode(raw);
    }

    public boolean matches(String raw, String stored) {
        if (raw == null || stored == null || !stored.startsWith("$2")) {
            return false;
        }
        try {
            return encoder.matches(raw, stored);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
