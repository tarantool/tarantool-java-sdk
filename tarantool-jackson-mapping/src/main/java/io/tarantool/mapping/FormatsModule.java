/*
 * Copyright © 2026, Tarantool AUTHORS
 * SPDX-License-Identifier: BSD-2-Clause
 */

package io.tarantool.mapping;

import com.fasterxml.jackson.databind.module.SimpleModule;
import org.msgpack.jackson.dataformat.MessagePackKeySerializer;

public class FormatsModule {

  public static final SimpleModule INSTANCE = new SimpleModule("msgpack-formats");

  static {
    INSTANCE.addKeySerializer(Object.class, new MessagePackKeySerializer());
  }

  public FormatsModule() {}
}
