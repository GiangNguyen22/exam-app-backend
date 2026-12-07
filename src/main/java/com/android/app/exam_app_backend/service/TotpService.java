package com.android.app.exam_app_backend.service;

import com.android.app.exam_app_backend.security.SecurityStateStore;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Locale;

/**
 * RFC 6238 TOTP (HMAC-SHA1, 6 digits, 30-second time step) with ±1 step drift tolerance
 * and per-step anti-replay protection backed by SecurityStateStore.
 */
@Service
public class TotpService {

    private static final String BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
    private static final String ISSUER = "InternalExam";
    private static final int SECRET_BYTES = 20;
    private static final int OTP_DIGITS = 6;
    private static final int OTP_MODULO = 1_000_000;
    private static final long TIME_STEP_SECONDS = 30L;
    private static final long REPLAY_TTL_MS = 90_000L;
    private static final String REPLAY_KEY_PREFIX = "mfa:otp:";

    private final SecureRandom secureRandom = new SecureRandom();
    private final SecurityStateStore securityStateStore;

    public TotpService(SecurityStateStore securityStateStore) {
        this.securityStateStore = securityStateStore;
    }

    public String generateBase32Secret() {
        byte[] bytes = new byte[SECRET_BYTES];
        secureRandom.nextBytes(bytes);
        return encodeBase32(bytes);
    }

    public String buildOtpAuthUri(String username, String base32Secret) {
        String encodedIssuer = URLEncoder.encode(ISSUER, StandardCharsets.UTF_8);
        String encodedLabel = URLEncoder.encode(ISSUER + ":" + username, StandardCharsets.UTF_8);
        return "otpauth://totp/" + encodedLabel
                + "?secret=" + base32Secret
                + "&issuer=" + encodedIssuer
                + "&algorithm=SHA1&digits=" + OTP_DIGITS + "&period=" + TIME_STEP_SECONDS;
    }

    public String generateCurrentCode(String base32Secret) {
        long currentStep = System.currentTimeMillis() / 1000L / TIME_STEP_SECONDS;
        return generateCodeForStep(base32Secret, currentStep);
    }

    public String generateCodeForStep(String base32Secret, long timeStep) {
        byte[] key = decodeBase32(base32Secret);
        byte[] data = ByteBuffer.allocate(8).putLong(timeStep).array();
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(key, "HmacSHA1"));
            byte[] hash = mac.doFinal(data);
            int offset = hash[hash.length - 1] & 0x0F;
            int binary = ((hash[offset] & 0x7F) << 24)
                    | ((hash[offset + 1] & 0xFF) << 16)
                    | ((hash[offset + 2] & 0xFF) << 8)
                    | (hash[offset + 3] & 0xFF);
            int otp = binary % OTP_MODULO;
            return String.format(Locale.ROOT, "%0" + OTP_DIGITS + "d", otp);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Failed to compute TOTP code", e);
        }
    }

    public boolean verifyCode(String username, String base32Secret, String rawOtpCode) {
        return verifyCode(username, base32Secret, rawOtpCode, true);
    }

    public boolean verifyCode(String username, String base32Secret, String rawOtpCode, boolean enforceAntiReplay) {
        if (base32Secret == null || base32Secret.trim().isEmpty() || rawOtpCode == null) {
            return false;
        }
        String normalizedCode = rawOtpCode.trim();
        if (!normalizedCode.matches("^\\d{" + OTP_DIGITS + "}$")) {
            return false;
        }

        long currentStep = System.currentTimeMillis() / 1000L / TIME_STEP_SECONDS;
        byte[] providedBytes = normalizedCode.getBytes(StandardCharsets.UTF_8);

        for (long delta = -1L; delta <= 1L; delta++) {
            long candidateStep = currentStep + delta;
            String expected = generateCodeForStep(base32Secret, candidateStep);
            if (MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), providedBytes)) {
                if (enforceAntiReplay && username != null && !username.trim().isEmpty()) {
                    String replayKey = REPLAY_KEY_PREFIX + username.trim() + ":" + candidateStep;
                    if (securityStateStore.isTokenDenied(replayKey)) {
                        return false;
                    }
                    securityStateStore.denyToken(replayKey, REPLAY_TTL_MS);
                }
                return true;
            }
        }
        return false;
    }

    private String encodeBase32(byte[] data) {
        StringBuilder sb = new StringBuilder((data.length * 8 + 4) / 5);
        int buffer = 0;
        int bitsLeft = 0;
        for (byte b : data) {
            buffer = (buffer << 8) | (b & 0xFF);
            bitsLeft += 8;
            while (bitsLeft >= 5) {
                int index = (buffer >> (bitsLeft - 5)) & 0x1F;
                bitsLeft -= 5;
                sb.append(BASE32_ALPHABET.charAt(index));
            }
        }
        if (bitsLeft > 0) {
            int index = (buffer << (5 - bitsLeft)) & 0x1F;
            sb.append(BASE32_ALPHABET.charAt(index));
        }
        return sb.toString();
    }

    private byte[] decodeBase32(String base32) {
        String clean = base32.trim().replace("=", "").replace(" ", "").toUpperCase(Locale.ROOT);
        byte[] out = new byte[(clean.length() * 5) / 8];
        int buffer = 0;
        int bitsLeft = 0;
        int outIndex = 0;
        for (int i = 0; i < clean.length(); i++) {
            int val = BASE32_ALPHABET.indexOf(clean.charAt(i));
            if (val < 0) {
                throw new IllegalArgumentException("Invalid Base32 character in TOTP secret");
            }
            buffer = (buffer << 5) | val;
            bitsLeft += 5;
            if (bitsLeft >= 8) {
                out[outIndex++] = (byte) ((buffer >> (bitsLeft - 8)) & 0xFF);
                bitsLeft -= 8;
            }
        }
        return out;
    }
}
