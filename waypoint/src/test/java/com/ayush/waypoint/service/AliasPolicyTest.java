package com.ayush.waypoint.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AliasPolicyTest {

    @ParameterizedTest
    @ValueSource(strings = {"abc", "my-link", "Summer_2030", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"})
    void acceptsOrdinaryAliases(String alias) {
        assertThatCode(() -> AliasPolicy.validate(alias)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {"ab", "", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", "has space", "dot.dot", "slash/y", "ünïcode", "semi;colon"})
    void rejectsBadShapes(String alias) {
        assertThatThrownBy(() -> AliasPolicy.validate(alias)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"api", "ADMIN", "Actuator", "static", "not-found", "owners", "swagger-ui"})
    void rejectsReservedWordsInAnyCase(String alias) {
        assertThatThrownBy(() -> AliasPolicy.validate(alias))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("reserved");
    }

    @Test
    void reservedWordsAsPartOfALongerAliasAreFine() {
        assertThatCode(() -> AliasPolicy.validate("api-docs")).doesNotThrowAnyException();
    }
}
