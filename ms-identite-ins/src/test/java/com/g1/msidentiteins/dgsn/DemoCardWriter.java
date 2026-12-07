package com.g1.msidentiteins.dgsn;

import java.nio.file.Files;
import java.nio.file.Path;

/** Writes the four demo cards. Run from the ms-identite-ins directory. The server never reads the PIN file. */
public final class DemoCardWriter {

    private DemoCardWriter() {
    }

    public static void main(String[] args) throws Exception {
        Path dir = Path.of("src/main/resources/dgsn-cards");
        Files.createDirectories(dir);
        String[][] citizens = {
                {"AB123456", "246810"},
                {"CD789012", "135790"},
                {"EF345678", "102938"},
                {"ST999999", "564738"}
        };
        StringBuilder pins = new StringBuilder("""
                # PIN de demonstration des cartes virtuelles.
                # Le serveur ne lit pas ce fichier : le PIN dechiffre la cle uniquement dans le navigateur.
                # Quelqu'un qui possede le fichier ET le PIN peut signer, comme avec une CNIE physique et son PIN.
                """);
        for (String[] citizen : citizens) {
            VirtualCard.File card = VirtualCard.issue(citizen[0], citizen[1]);
            Files.writeString(dir.resolve(citizen[0] + ".json"), VirtualCard.toJson(card) + System.lineSeparator());
            pins.append(citizen[0]).append('=').append(citizen[1]).append('\n');
        }
        Files.writeString(dir.resolve("demo-pins.properties"), pins.toString());
    }
}
