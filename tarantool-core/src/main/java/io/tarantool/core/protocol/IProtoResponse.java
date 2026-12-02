/*
 * Copyright © 2026, Tarantool AUTHORS
 * SPDX-License-Identifier: BSD-2-Clause
 */

package io.tarantool.core.protocol;

import java.util.Map;

public interface IProtoResponse extends IProtoMessage {

  ByteBodyValueWrapper getByteBodyValue(int key);

  boolean isBodyEmpty();

  Map<Integer, ByteBodyValueWrapper> getByteBodyValues();

  long getSchemaVersion();
}
