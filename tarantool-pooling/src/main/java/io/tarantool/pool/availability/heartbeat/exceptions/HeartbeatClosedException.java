/*
 * Copyright © 2026, Tarantool AUTHORS
 * SPDX-License-Identifier: BSD-2-Clause
 */

package io.tarantool.pool.availability.heartbeat.exceptions;

public class HeartbeatClosedException extends HeartbeatException {

  public HeartbeatClosedException() {
    super();
  }

  public HeartbeatClosedException(String message) {
    super(message);
  }

  public HeartbeatClosedException(String message, Throwable cause) {
    super(message, cause);
  }

  public HeartbeatClosedException(Throwable cause) {
    super(cause);
  }

  protected HeartbeatClosedException(
      String message, Throwable cause, boolean enableSuppression, boolean writableStackTrace) {
    super(message, cause, enableSuppression, writableStackTrace);
  }
}
