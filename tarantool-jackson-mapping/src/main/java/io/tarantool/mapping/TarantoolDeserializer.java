/*
 * Copyright © 2026, Tarantool AUTHORS
 * SPDX-License-Identifier: BSD-2-Clause
 */

package io.tarantool.mapping;

import java.io.IOException;

import org.msgpack.jackson.dataformat.MessagePackExtensionType;

/**
 * @author Artyom Dubinin
 */
public interface TarantoolDeserializer<T> {

  T deserialize(MessagePackExtensionType ext) throws IOException;
}
