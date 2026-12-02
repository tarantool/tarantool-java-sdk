/*
 * Copyright © 2026, Tarantool AUTHORS
 * SPDX-License-Identifier: BSD-2-Clause
 */

package io.tarantool.core.state;

public interface State<E extends Event> {

  void handle(E event);
}
