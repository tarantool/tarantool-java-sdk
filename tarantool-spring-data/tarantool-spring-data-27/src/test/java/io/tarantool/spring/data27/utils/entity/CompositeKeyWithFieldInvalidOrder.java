/*
 * Copyright © 2026, Tarantool AUTHORS
 * SPDX-License-Identifier: BSD-2-Clause
 */

package io.tarantool.spring.data27.utils.entity;

import java.util.UUID;

import io.tarantool.spring.data.mapping.model.CompositeKey;

public class CompositeKeyWithFieldInvalidOrder implements CompositeKey {

  private UUID secondId;

  private Integer id;
}
