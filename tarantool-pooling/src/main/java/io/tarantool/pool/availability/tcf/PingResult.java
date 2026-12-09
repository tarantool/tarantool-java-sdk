/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.pool.availability.tcf;

import org.msgpack.value.ArrayValue;
import org.msgpack.value.Value;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.tarantool.core.protocol.IProtoResponse;
import io.tarantool.core.protocol.requests.IProtoConstant;

final class PingResult {

  private static final Logger LOGGER = LoggerFactory.getLogger(PingResult.class);

  private PingResult() {
    // Utility class
  }

  static boolean hasActivePing(IProtoResponse result, String identity) {
    return hasPingWithStatus(result, identity, true);
  }

  static boolean hasPassivePing(IProtoResponse result, String identity) {
    return hasPingWithStatus(result, identity, false);
  }

  private static boolean hasPingWithStatus(
      IProtoResponse result, String identity, boolean expectedStatus) {
    if (result == null) {
      LOGGER.trace("{}: ping response is null", identity);
      return false;
    }

    if (result.isError()) {
      LOGGER.trace("{}: ping response is error", identity);
      return false;
    }

    if (result.isBodyEmpty()) {
      LOGGER.trace("{}: ping response has empty body", identity);
      return false;
    }

    final Value data = result.getBodyValue(IProtoConstant.IPROTO_DATA);
    if (data == null || !data.isArrayValue()) {
      LOGGER.trace(
          "{}: ping response has no IPROTO_DATA key or IPROTO_DATA value is not array", identity);
      return false;
    }

    final ArrayValue arr = data.asArrayValue();
    if (arr.size() != 1) {
      LOGGER.trace(
          "{}: ping response has IPROTO_DATA array with {} elements in body", identity, arr.size());
      return false;
    }

    final Value element = arr.get(0);
    return element.isBooleanValue() && element.asBooleanValue().getBoolean() == expectedStatus;
  }
}
