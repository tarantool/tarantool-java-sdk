/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.pool.entry;

import io.micrometer.core.instrument.LongTaskTimer;

/** Metrics callbacks used by a {@link ConnectionSession}. */
// TODO remove a interface when migrating to Java 9+ using Java modules
public interface ConnectionMetrics {

  /** Does nothing. */
  ConnectionMetrics NOOP =
      new ConnectionMetrics() {
        @Override
        public LongTaskTimer.Sample startConnectTimer() {
          return null;
        }

        @Override
        public void stopConnectTimer(LongTaskTimer.Sample sample) {}

        @Override
        public void connectSucceeded() {}

        @Override
        public void connectFailed(Throwable cause) {}
      };

  /** Starts measuring the connect time. May return null. */
  LongTaskTimer.Sample startConnectTimer();

  /** Stops the measurement. The sample may be null. */
  void stopConnectTimer(LongTaskTimer.Sample sample);

  void connectSucceeded();

  void connectFailed(Throwable cause);
}
