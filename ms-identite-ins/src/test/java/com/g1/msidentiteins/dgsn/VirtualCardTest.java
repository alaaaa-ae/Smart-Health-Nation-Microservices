package com.g1.msidentiteins.dgsn;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;

import static org.assertj.core.api.Assertions.assertThat;

class VirtualCardTest {

    @Test
    void pbkdf2MatchesTheStandardSha256Vector() throws Exception {
        byte[] derived = VirtualCard.pbkdf2("password".getBytes(StandardCharsets.UTF_8),
                "salt".getBytes(StandardCharsets.UTF_8), 1, 32);
        assertThat(HexFormat.of().formatHex(derived))
                .isEqualTo("120fb6cffcf8b32c43e7225256c4f837a86548c92ccc35480805987cb70be17b");
    }

    @Test
    void pinOpensTheCardAndAWrongPinDoesNot() throws Exception {
        VirtualCard.File card = VirtualCard.issue("AB123456", "246810");
        assertThat(VirtualCard.open(card, "246810")).isPresent();
        assertThat(VirtualCard.open(card, "000000")).isEmpty();
        assertThat(card.publicKeySpki()).doesNotContain("246810");
        assertThat(card.ciphertext()).doesNotContain("246810");
        assertThat(card.subDgsn()).isEqualTo(VirtualCard.subjectId("AB123456")).doesNotContain("AB123456");
    }

    @Test
    void serverChecksTheSignatureWithoutThePrivateKey() throws Exception {
        VirtualCard.File card = VirtualCard.issue("CD789012", "135790");
        byte[] message = "v1.challenge.nonce.CD789012".getBytes(StandardCharsets.UTF_8);
        byte[] signature = VirtualCard.sign(VirtualCard.open(card, "135790").orElseThrow(), message);

        assertThat(VirtualCard.verify(card.publicKeySpki(), message, signature)).isTrue();
        message[0] = 'x';
        assertThat(VirtualCard.verify(card.publicKeySpki(), message, signature)).isFalse();
    }

    @Test
    void demoCardsOpenWithThePublishedPins() throws Exception {
        java.util.Properties pins = new java.util.Properties();
        try (java.io.InputStream in = VirtualCardTest.class.getResourceAsStream("/dgsn-cards/demo-pins.properties")) {
            assertThat(in).as("demo pin file").isNotNull();
            pins.load(in);
        }
        for (String cnie : java.util.List.of("AB123456", "CD789012", "EF345678", "ST999999")) {
            VirtualCard.File card = DgsnCardFiles.read(cnie).orElseThrow();
            assertThat(VirtualCard.open(card, pins.getProperty(cnie))).isPresent();
            assertThat(card.subDgsn()).isEqualTo(VirtualCard.subjectId(cnie));
        }
    }
}
