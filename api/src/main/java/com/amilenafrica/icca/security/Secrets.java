package com.amilenafrica.icca.security;

import com.amilenafrica.icca.config.AppProperties;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

/** AES-GCM encryption of the credentials kept for survey platforms. */
@Component
public class Secrets {

    private static final String PREFIX = "v1:";
    private final SecretKeySpec key;
    private final SecureRandom random = new SecureRandom();

    public Secrets(AppProperties app) {
        String k = app.security() == null ? null : app.security().secretKey();
        try {
            key = k == null || k.length() < 16 ? null
                    : new SecretKeySpec(MessageDigest.getInstance("SHA-256").digest(k.getBytes(StandardCharsets.UTF_8)), "AES");
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    public String encrypt(String plain) {
        if (key == null) throw new IllegalArgumentException("Set APP_SECRET_KEY (16 characters or more) on the server to store credentials");
        byte[] iv = new byte[12];
        random.nextBytes(iv);
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, iv));
            byte[] out = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            byte[] all = Arrays.copyOf(iv, iv.length + out.length);
            System.arraycopy(out, 0, all, iv.length, out.length);
            return PREFIX + Base64.getEncoder().encodeToString(all);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    public String decrypt(String stored) {
        if (stored == null) return null;
        if (key == null || !stored.startsWith(PREFIX)) throw new IllegalStateException("Stored credentials cannot be read without APP_SECRET_KEY");
        byte[] all = Base64.getDecoder().decode(stored.substring(PREFIX.length()));
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, all, 0, 12));
            return new String(c.doFinal(all, 12, all.length - 12), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Stored credentials cannot be decrypted: APP_SECRET_KEY has changed", e);
        }
    }
}
