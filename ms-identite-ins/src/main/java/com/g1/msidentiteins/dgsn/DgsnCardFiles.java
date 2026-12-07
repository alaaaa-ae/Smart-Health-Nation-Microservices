package com.g1.msidentiteins.dgsn;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

/** Reads a demo card shipped on the classpath. Never reads the PIN file. */
public final class DgsnCardFiles {

    private DgsnCardFiles() {
    }

    public static Optional<VirtualCard.File> read(String cnie) {
        if (cnie == null || !cnie.matches("[A-Z0-9]{1,16}")) {
            return Optional.empty();
        }
        String path = "/dgsn-cards/" + cnie + ".json";
        try (InputStream in = DgsnCardFiles.class.getResourceAsStream(path)) {
            if (in == null) {
                return Optional.empty();
            }
            return Optional.of(VirtualCard.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8)));
        } catch (IOException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
