/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.mapping.sql;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

import org.msgpack.core.MessagePackException;
import org.msgpack.value.MapValue;
import org.msgpack.value.Value;

import io.tarantool.core.protocol.requests.IProtoConstant;

public class BaseSqlInfo implements SqlInfo {

  private final long rowCount;
  private final List<Long> autoIncrementIds;

  public BaseSqlInfo(long rowCount, List<Long> autoIncrementIds) {
    this.rowCount = rowCount;
    this.autoIncrementIds = autoIncrementIds;
  }

  public static BaseSqlInfo of(MapValue rawInfo) {
    final Map<Value, Value> rawAsMap =
        Objects.requireNonNull(rawInfo, "SqlInfo must not be null!").map();

    final long rowCount =
        parseRequiredLong(
            rawAsMap.get(IProtoConstant.MP_IPROTO_SQL_SQL_INFO_ROW_COUNT),
            IProtoConstant.MP_IPROTO_SQL_SQL_INFO_ROW_COUNT.toString());
    final List<Long> autoIncrementIds =
        parseCollection(
            rawAsMap.get(IProtoConstant.MP_IPROTO_SQL_SQL_INFO_AUTO_INCREMENT_IDS),
            IProtoConstant.MP_IPROTO_SQL_SQL_INFO_AUTO_INCREMENT_IDS.toString());

    return new BaseSqlInfo(rowCount, autoIncrementIds);
  }

  @Override
  public long rowCount() {
    return this.rowCount;
  }

  @Override
  public List<Long> autoIncrementIds() {
    return this.autoIncrementIds;
  }

  @Override
  public boolean equals(Object o) {
    if (o == null || getClass() != o.getClass()) {
      return false;
    }
    BaseSqlInfo that = (BaseSqlInfo) o;
    return rowCount == that.rowCount && Objects.equals(autoIncrementIds, that.autoIncrementIds);
  }

  @Override
  public int hashCode() {
    return Objects.hash(rowCount, autoIncrementIds);
  }

  @Override
  public String toString() {
    return "BaseSqlInfo{" + "rowCount=" + rowCount + ", autoIncrementIds=" + autoIncrementIds + '}';
  }

  private static Long parseRequiredLong(Value value, String name) {
    if (value == null || value.isNilValue()) {
      throw new MessagePackException(
          String.format("'%s' parameter is required in sql info parameter!", name));
    }
    return sneakyThrows(() -> value.asIntegerValue().asLong(), name);
  }

  private static List<Long> parseCollection(Value value, String name) {
    if (value == null || value.isNilValue()) {
      return Collections.emptyList();
    }

    final List<Value> entries = sneakyThrows(value::asArrayValue, name).list();
    if (entries.isEmpty()) {
      return Collections.emptyList();
    }

    final List<Long> result = new ArrayList<>(entries.size());
    for (Value entry : entries) {
      result.add(sneakyThrows(() -> entry.asIntegerValue().asLong(), name));
    }
    return result;
  }

  private static <T> T sneakyThrows(Supplier<T> supplier, String name) {
    try {
      return supplier.get();
    } catch (Exception e) {
      throw new MessagePackException(String.format("'%s' parameter have wrong type!", name), e);
    }
  }
}
