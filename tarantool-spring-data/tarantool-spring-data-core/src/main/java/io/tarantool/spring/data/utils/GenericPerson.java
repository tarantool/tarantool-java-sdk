/*
 * Copyright © 2026, Tarantool AUTHORS
 * SPDX-License-Identifier: BSD-2-Clause
 */

package io.tarantool.spring.data.utils;

public interface GenericPerson<ID> {

  Integer getId();

  Boolean getIsMarried();

  String getName();

  void setId(Integer id);

  void setName(String name);

  void setIsMarried(Boolean isMarried);

  ID generateFullKey();
}
