/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.client;

/** Interface for parameters specific to the {@code eval} operation. */
public interface EvalOptions extends Options {

  /**
   * Returns the target application thread id, or {@code null} if not set.
   *
   * @return target thread id, or {@code null}
   * @since Tarantool 3.8.0
   */
  Long threadId();
}
