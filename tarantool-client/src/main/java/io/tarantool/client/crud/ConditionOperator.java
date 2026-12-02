/*
 * Copyright © 2026, Tarantool AUTHORS
 * SPDX-License-Identifier: BSD-2-Clause
 */

package io.tarantool.client.crud;

public enum ConditionOperator {
  EQ("=="),

  LESS("<"),

  LESS_EQ("<="),

  GREATER(">"),

  GREATER_EQ(">=");

  private final String operator;

  ConditionOperator(String operator) {
    this.operator = operator;
  }

  @Override
  public String toString() {
    return this.operator;
  }
}
