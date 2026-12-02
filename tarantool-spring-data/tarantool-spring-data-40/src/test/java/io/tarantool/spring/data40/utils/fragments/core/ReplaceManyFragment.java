/*
 * Copyright © 2026, Tarantool AUTHORS
 * SPDX-License-Identifier: BSD-2-Clause
 */

package io.tarantool.spring.data40.utils.fragments.core;

import java.util.List;

public interface ReplaceManyFragment<T> {

  List<T> replaceMany(List<T> tuples);
}
