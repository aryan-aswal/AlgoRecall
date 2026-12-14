package com.algorecall.profiles;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** Trimmed real payloads captured with curl (Dec 2026), see src/test/resources/profiles. */
final class Fixtures {

    private Fixtures() {
    }

    static String load(String name) {
        try (InputStream in = Fixtures.class.getResourceAsStream("/profiles/" + name)) {
            if (in == null) throw new IllegalStateException("Missing fixture " + name);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
