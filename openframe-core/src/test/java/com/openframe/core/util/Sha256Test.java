package com.openframe.core.util;

import org.junit.jupiter.api.Test;

import java.util.HexFormat;

import static org.assertj.core.api.Assertions.assertThat;

class Sha256Test {

    @Test
    void hex_text_returnsTheLowerCaseHexDigest() {
        assertThat(Sha256.hex("abc")).isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }

    @Test
    void bytes_text_returnsTheThirtyTwoByteDigestThatHexSpells() {
        // setup
        String hex = Sha256.hex("abc");

        // execution
        byte[] digest = Sha256.bytes("abc");

        // verifications
        assertThat(digest).hasSize(32);
        assertThat(HexFormat.of().formatHex(digest)).isEqualTo(hex);
    }
}
