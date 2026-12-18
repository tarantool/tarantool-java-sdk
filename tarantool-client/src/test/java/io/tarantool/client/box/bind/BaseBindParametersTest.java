/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.client.box.bind;

import java.util.LinkedHashMap;
import java.util.stream.Stream;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestInstance.Lifecycle;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.tarantool.mapping.BaseTarantoolJacksonMapping;

@Execution(ExecutionMode.CONCURRENT)
@TestInstance(Lifecycle.PER_CLASS)
class BaseBindParametersTest {

  public static Stream<Arguments> dataForTestSerialization() {
    return Stream.of(
        Arguments.of("check DEFAULT empty", BaseBindParameters.EMPTY, new byte[] {-112}),
        Arguments.of(
            "check with positional parameters(1)",
            BaseBindParameters.builder().bindPositional(42).bindPositional("Bob").build(),
            new byte[] {-110, 42, -93, 66, 111, 98}),
        Arguments.of(
            "check with positional parameters(2)",
            BaseBindParameters.builder().bindPositionalValues(42, "Bob").build(),
            new byte[] {-110, 42, -93, 66, 111, 98}),
        Arguments.of(
            "check with named parameters(1)",
            BaseBindParameters.builder().bindNamed(":id", 42).bindNamed(":act", true).build(),
            new byte[] {-110, -127, -93, 58, 105, 100, 42, -127, -92, 58, 97, 99, 116, -61}),
        Arguments.of(
            "check with named parameters(2)",
            BaseBindParameters.builder()
                .bindNamedValues(
                    new LinkedHashMap<String, Object>() {
                      {
                        put(":id", 42);
                        put(":act", true);
                      }
                    })
                .build(),
            new byte[] {-110, -127, -93, 58, 105, 100, 42, -127, -92, 58, 97, 99, 116, -61}),
        Arguments.of(
            "check with positional and named parameters",
            BaseBindParameters.builder()
                .bindPositional("Alice")
                .bindNamed(":id", 7)
                .bindPositional(null)
                .build(),
            new byte[] {-109, -91, 65, 108, 105, 99, 101, -127, -93, 58, 105, 100, 7, -64}));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("dataForTestSerialization")
  void testSerialization(String label, BindParameters bind, byte[] expected) {
    Assertions.assertArrayEquals(expected, BaseTarantoolJacksonMapping.toValue(bind));
  }
}
