/*
 * Copyright © 2026, Tarantool AUTHORS
 * SPDX-License-Identifier: BSD-2-Clause
 */

package io.tarantool.core.state;

public interface Event {

  default boolean isControl() {
    return false;
  }
}
