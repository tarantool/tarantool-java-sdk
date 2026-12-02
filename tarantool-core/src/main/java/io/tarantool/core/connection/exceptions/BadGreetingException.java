/*
 * Copyright © 2026, Tarantool AUTHORS
 * SPDX-License-Identifier: BSD-2-Clause
 */

package io.tarantool.core.connection.exceptions;

public class BadGreetingException extends ConnectionException {

  private static final long serialVersionUID = 2519225642360141488L;

  public BadGreetingException(String message) {
    super(message);
  }
}
