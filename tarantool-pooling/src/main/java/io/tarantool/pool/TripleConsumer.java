/*
 * Copyright © 2026, Tarantool AUTHORS
 * SPDX-License-Identifier: BSD-2-Clause
 */

package io.tarantool.pool;

/**
 * A general functional interface for Consumer-like callbacks with three arguments.
 *
 * @author <a href="https://github.com/bitgorbovsky">Ivan Bannikov</a>
 */
@FunctionalInterface
public interface TripleConsumer<A, B, C> {

  void accept(A a, B b, C c);
}
