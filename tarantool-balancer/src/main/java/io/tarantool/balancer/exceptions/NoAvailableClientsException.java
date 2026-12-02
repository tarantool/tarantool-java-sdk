/*
 * Copyright © 2026, Tarantool AUTHORS
 * SPDX-License-Identifier: BSD-2-Clause
 */

package io.tarantool.balancer.exceptions;

public final class NoAvailableClientsException extends BalancerException {

  private static final long serialVersionUID = -1374811630160506979L;

  public NoAvailableClientsException() {
    super();
  }
}
