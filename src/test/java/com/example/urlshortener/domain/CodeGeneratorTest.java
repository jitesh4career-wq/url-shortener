package com.example.urlshortener.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

class CodeGeneratorTest {

    @Test
    void generatesSevenAlphanumericCodesThatDiffer() {
        CodeGenerator generator = new CodeGenerator();
        Set<String> codes = new HashSet<>();
        for (int i = 0; i < 10_000; i++) {
            String code = generator.next();
            assertThat(code).matches("[A-Za-z0-9]{7}");
            codes.add(code);
        }
        assertThat(codes.size()).isGreaterThan(9_990);
    }

    @Test
    void keyHashIsSha256Hex() {
        assertThat(KeyHasher.sha256Hex("abc"))
                .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }
}
