/*
 * Copyright © 2026, Tarantool AUTHORS
 * SPDX-License-Identifier: BSD-2-Clause
 */

package io.tarantool.spring.data.query;

/** Tarantool {@code QueryMethod} Implementation */
public interface TarantoolQueryMethod {

  boolean hasAnnotatedQuery();

  String getQueryValue(Query query);

  Query getQuery();
}
