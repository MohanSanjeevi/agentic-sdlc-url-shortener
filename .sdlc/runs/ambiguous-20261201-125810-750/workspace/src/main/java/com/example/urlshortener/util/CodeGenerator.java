package com.example.urlshortener.util;

import com.example.urlshortener.config.AppProperties;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;

/**
 * Random Base62 codes. Random (not sequential) so codes are not guessable/enumerable;
 * uniqueness is enforced by the DB unique constraint with retry on collision.
 */
@Component
public class CodeGenerator {

    private static final char[] ALPHABET =
            "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ".toCharArray();

    private final SecureRandom random = new SecureRandom();
    private final int length;

    public CodeGenerator(AppProperties props) {
        this.length = Math.max(4, Math.min(16, props.codeLength()));
    }

    public String generate() {
        char[] out = new char[length];
        for (int i = 0; i < length; i++) {
            out[i] = ALPHABET[random.nextInt(ALPHABET.length)];
        }
        return new String(out);
    }
}
