package com.astats.budget.transfer.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class UploadNameTest {

    @DisplayName("only the last part of a path, without characters that nobody sees")
    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource({
        "march.csv, march.csv",
        "Pārskats 2026.csv, Pārskats 2026.csv",
        "../../etc/passwd, passwd",
        "C:\\Users\\me\\march.csv, march.csv",
        "a\u0000b\u202Evsc.csv, abvsc.csv",
        "/, import.csv",
        "'  ', import.csv"
    })
    void clean(String sent, String expected) {
        assertThat(UploadName.clean(sent)).isEqualTo(expected);
    }

    @Test
    @DisplayName("at most 100 characters, and no half ones")
    void length() {
        assertThat(UploadName.clean("x".repeat(101))).hasSize(100);
        assertThat(UploadName.clean("x".repeat(99) + "\uD83C\uDF55")).isEqualTo("x".repeat(99));
        assertThat(UploadName.clean(null)).isEqualTo("import.csv");
    }
}
