/*
 * Copyright © 2026, Tarantool AUTHORS
 * SPDX-License-Identifier: BSD-2-Clause
 */

package io.tarantool.mapping.integration;

import io.netty.util.Timer;

public final class TimerShutdownHook {
  private TimerShutdownHook() {}

  public static void register(Timer timer, String name) {
    Runtime.getRuntime().addShutdownHook(new Thread(timer::stop, name));
  }
}
