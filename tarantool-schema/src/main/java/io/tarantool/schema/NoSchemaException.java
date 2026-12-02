/*
 * Copyright © 2026, Tarantool AUTHORS
 * SPDX-License-Identifier: BSD-2-Clause
 */

package io.tarantool.schema;

import io.tarantool.core.exceptions.ClientException;

/**
 * @author Artyom Dubinin
 */
public class NoSchemaException extends ClientException {

  private static final long serialVersionUID = -5566781415655903514L;

  public NoSchemaException(String message) {
    super(message);
  }
}
