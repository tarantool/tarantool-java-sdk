/*
 * Copyright © 2026, Tarantool AUTHORS
 * SPDX-License-Identifier: BSD-2-Clause
 */

package io.tarantool.spring.data.utils;

public interface Constants {

  String DEFAULT_PROPERTY_FILE_NAME = "application-test.yaml";
  String DEFAULT_PROPERTY_FILE_LOCATION_CLASSPATH =
      "spring.config.location=classpath:" + DEFAULT_PROPERTY_FILE_NAME;
}
