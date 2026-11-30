package com.example.khel_club_master_BE.service;

import com.example.khel_club_master_BE.exception.AppException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class OtpService {

    private static final Logger log = LoggerFactory.getLogger(OtpService.class);
    private static final String DEV_OTP = "482619";
    private static final long OTP_EXPIRY_MS = 5 * 60 * 1000L;
    private static final long RATE_WINDOW_MS = 10 * 60 * 1000L;
    private static final int MAX_REQUESTS = 5;

    @Value("${app.otp.dev-mode:false}")
    private boolean devMode;

    private final SecureRandom random = new SecureRandom();
    private record OtpEntry(String code, Instant expiresAt) {}
    private final Map<String, OtpEntry> store = new ConcurrentHashMap<>();
    private final Map<String, Deque<Instant>> rateTracker = new ConcurrentHashMap<>();

    public void generateAndStore(String phone) {
        checkRateLimit(phone);

        String code;
        if (devMode) {
            code = DEV_OTP;
            log.info("[DEV] OTP for {}: {}", phone, code);
        } else {
            code = String.format("%06d", random.nextInt(1_000_000));
            log.warn("TODO: SMS provider not configured. OTP generated but NOT sent. Code: {}", code);
        }

        store.put(phone, new OtpEntry(code, Instant.now().plusMillis(OTP_EXPIRY_MS)));
    }

    public boolean verify(String phone, String code) {
        OtpEntry entry = store.get(phone);
        if (entry == null) return false;
        if (Instant.now().isAfter(entry.expiresAt())) {
            store.remove(phone);
            return false;
        }
        if (entry.code().equals(code)) {
            store.remove(phone);
            return true;
        }
        return false;
    }

    private void checkRateLimit(String phone) {
        Instant now = Instant.now();
        Instant windowStart = now.minusMillis(RATE_WINDOW_MS);
        rateTracker.computeIfAbsent(phone, k -> new ArrayDeque<>());
        Deque<Instant> timestamps = rateTracker.get(phone);
        while (!timestamps.isEmpty() && timestamps.peekFirst().isBefore(windowStart)) {
            timestamps.pollFirst();
        }
        if (timestamps.size() >= MAX_REQUESTS) {
            throw AppException.tooManyRequests("Too many OTP requests. Try again in 10 minutes.");
        }
        timestamps.addLast(now);
    }
}
